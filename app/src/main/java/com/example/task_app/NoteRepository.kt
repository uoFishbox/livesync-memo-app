package com.example.task_app

import androidx.room.withTransaction
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val CONFLICT = "conflict"
internal const val COUCH_CONFLICT = "couch_conflict"
internal const val REJECTED = "rejected"

// These are the non-file namespaces excluded by Commonlib's normal-document listing.
private val nonNoteIdPrefixes = listOf("_", "h:", "i:", "ix:", "ps:")

private val datedNoteName = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}\\.md")

internal class VaultOverviewData(
    val dates: Map<LocalDate, List<NoteSummary>>,
    val hasNotes: Boolean,
    val pending: Int,
    val conflicts: Int,
    val rejected: Int,
)

internal fun List<NoteSummary>.toVaultOverviewData(): VaultOverviewData {
    val dates = mutableMapOf<LocalDate, MutableList<NoteSummary>>()
    var pending = 0
    var conflicts = 0
    var rejected = 0
    for (note in this) {
        if (note.isPendingUpload) pending++
        when (note.issue) {
            CONFLICT, COUCH_CONFLICT -> conflicts++
            REJECTED -> rejected++
        }

        val name = note.path.substringAfterLast('/')
        if (!datedNoteName.matches(name)) continue
        val date = try {
            LocalDate.parse(name.removeSuffix(".md"))
        } catch (_: DateTimeParseException) {
            continue
        }
        dates.getOrPut(date) { mutableListOf() }.add(note)
    }
    return VaultOverviewData(dates, isNotEmpty(), pending, conflicts, rejected)
}

internal fun VaultConnection.dailyNotePath(date: LocalDate): String = "$directoryPrefix$date.md"

internal suspend fun startRemoteSync(
    localCursor: String?,
    probe: suspend () -> String,
    reconcile: suspend (String) -> Unit,
    status: (RemoteSyncStatus) -> Unit,
): String {
    if (localCursor != null) return localCursor
    val remoteCursor = probe()
    status(RemoteSyncStatus.Listing)
    reconcile(remoteCursor)
    return remoteCursor
}

internal class NoteRepository(private val database: NoteDatabase, private val client: VaultClient) {
    private val dao = database.notes()
    private val network = Mutex()

    fun observeOverview(connection: VaultConnection) =
        dao.observeSummaries(connection.scope, connection.directoryPrefix)
            .distinctUntilChanged()
            .map { it.toVaultOverviewData() }
            .flowOn(Dispatchers.Default)

    fun note(connection: VaultConnection, path: String) = dao.observeNote(connection.scope, path)

    suspend fun createDailyNote(connection: VaultConnection, path: String): Boolean {
        require(connection.includes(path))
        val note = Note(scope = connection.scope, path = path, draft = "", draftId = UUID.randomUUID().toString())
        return dao.insertIfAbsent(note) != -1L
    }

    suspend fun save(
        connection: VaultConnection,
        path: String,
        body: String,
        baseBody: String?,
        baseRevision: String?,
        sourceDraft: String?,
    ) {
        require(connection.includes(path))
        val scope = connection.scope
        database.withTransaction {
            val current = dao.find(scope, path) ?: Note(scope, path)
            val sourceAccepted = sourceDraft != null && sourceDraft == current.remoteBody
            dao.save(
                current.copy(
                    baseBody = if (sourceAccepted) current.remoteBody else baseBody,
                    baseRevision = if (sourceAccepted) current.remoteRevision else baseRevision,
                    draft = body,
                    sourceDraft = sourceDraft,
                    draftId = UUID.randomUUID().toString(),
                    issue = null,
                ),
            )
        }
    }

    suspend fun resolve(note: Note, keepDraft: Boolean): Boolean = database.withTransaction {
        val current = dao.find(note.scope, note.path) ?: return@withTransaction false
        if (current.draftId != note.draftId || current.remoteRevision != note.remoteRevision) {
            return@withTransaction false
        }
        when {
            keepDraft -> dao.save(
                current.copy(
                    baseBody = current.remoteBody,
                    baseRevision = current.remoteRevision,
                    sourceDraft = null,
                    draftId = UUID.randomUUID().toString(),
                    issue = null,
                ),
            )
            current.remoteRevision == null -> dao.remove(current.scope, current.path)
            else -> dao.save(current.withoutDraft())
        }
        true
    }

    suspend fun retry(note: Note): Boolean = database.withTransaction {
        val current = dao.find(note.scope, note.path) ?: return@withTransaction false
        if (current.issue !in setOf(REJECTED, COUCH_CONFLICT) || current.draftId != note.draftId) {
            return@withTransaction false
        }
        dao.save(current.copy(issue = null))
        true
    }

    suspend fun observeRemote(connection: VaultConnection, status: (RemoteSyncStatus) -> Unit) {
        var backoff = 1000L
        while (currentCoroutineContext().isActive) {
            try {
                status(RemoteSyncStatus.Checking)
                var cursor = startRemoteSync(
                    localCursor = dao.cursor(connection.cursorScope),
                    probe = { client.currentCursor(connection) },
                    reconcile = { reconcile(connection, it, status) },
                    status = status,
                )
                var wait = false
                while (currentCoroutineContext().isActive) {
                    val changes = try {
                        client.changes(connection, cursor, wait)
                    } catch (error: VaultHttpException) {
                        if (error.status != 400) throw error
                        // Only a rejected feed request invalidates its checkpoint.
                        network.withLock {
                            if (dao.cursor(connection.cursorScope) == cursor) dao.clearCursor(connection.cursorScope)
                        }
                        throw error
                    }
                    if (!applyChanges(connection, cursor, changes, status)) break
                    cursor = changes.lastSeq
                    backoff = 1000
                    wait = changes.pending == 0L
                    if (wait) status(RemoteSyncStatus.Current)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                status(RemoteSyncStatus.Retrying(SyncFailure.from(error), (backoff / 1000).toInt()))
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        }
    }

    suspend fun flush(connection: VaultConnection, onSending: () -> Unit) = network.withLock {
        val pending = dao.pending(connection.scope, connection.directoryPrefix)
        if (pending.isNotEmpty()) onSending()
        for (queued in pending) upload(connection, queued)
    }

    private suspend fun applyChanges(
        connection: VaultConnection,
        cursor: String,
        changes: RemoteChanges,
        status: (RemoteSyncStatus) -> Unit,
    ): Boolean = network.withLock {
        if (dao.cursor(connection.cursorScope) != cursor) return@withLock false
        if (changes.entries.isEmpty() && changes.lastSeq == cursor) return@withLock true

        val updates = changes.entries.mapNotNull { change ->
            if (nonNoteIdPrefixes.any { change.id.startsWith(it) }) return@mapNotNull null
            val cached = dao.findByDocumentId(connection.scope, change.id)
            if (change.deleted && cached == null) return@mapNotNull null
            if (!change.deleted && cached?.remoteRevision == change.revision) return@mapNotNull null
            change.id to client.readChanged(connection, change.id)
        }
        if (updates.isNotEmpty()) status(RemoteSyncStatus.Applying(0, updates.size))
        database.withTransaction {
            for ((id, note) in updates) applyChangedNote(connection, id, note)
            dao.saveCursor(SyncCursor(connection.cursorScope, changes.lastSeq))
        }
        true
    }

    private suspend fun reconcile(
        connection: VaultConnection,
        cursor: String,
        status: (RemoteSyncStatus) -> Unit,
    ) = network.withLock {
        if (dao.cursor(connection.cursorScope) != null) return@withLock
        // The cursor precedes the snapshot so concurrent changes remain in the feed.
        val revisions = client.revisions(connection)
        val cached = dao.list(connection.scope, connection.directoryPrefix).associateBy { it.path }
        val updates = revisions.entries.filter { (path, version) ->
            val note = cached[path]
            note == null || note.remoteRevision != version.revision || note.remoteDocumentId != version.documentId
        }
        val removals = cached.values.filter { it.remoteRevision != null && it.path !in revisions }
        val total = updates.size + removals.size
        if (total > 0) status(RemoteSyncStatus.Applying(0, total))
        // Cache completed reads as we go without holding the whole Vault's bodies in memory.
        // A failed scan leaves the checkpoint unset and can reuse those reads on retry.
        for ((index, update) in updates.withIndex()) {
            val (path, version) = update
            val previous = cached[path]
            val existingBody = previous?.remoteBody?.takeIf {
                previous.remoteRevision == version.revision &&
                    (previous.remoteDocumentId == null || previous.remoteDocumentId == version.documentId)
            }
            val remote = if (existingBody != null) {
                path to RemoteNote(existingBody, version)
            } else {
                client.readChanged(connection, version.documentId)
            }
            database.withTransaction {
                applyChangedNote(connection, version.documentId, remote)
                if (remote == null && previous?.remoteDocumentId == null) {
                    applyRemote(connection.scope, path, null)
                }
            }
            status(RemoteSyncStatus.Applying(index + 1, total))
        }
        database.withTransaction {
            for (previous in removals) {
                val current = dao.find(connection.scope, previous.path)
                if (current?.remoteRevision == previous.remoteRevision &&
                    current?.remoteDocumentId == previous.remoteDocumentId
                ) {
                    applyRemote(connection.scope, previous.path, null)
                }
            }
            dao.saveCursor(SyncCursor(connection.cursorScope, cursor))
        }
    }

    private suspend fun applyChangedNote(
        connection: VaultConnection,
        id: String,
        remote: Pair<String, RemoteNote>?,
    ) {
        val previous = dao.findByDocumentId(connection.scope, id)
        if (previous != null && previous.path != remote?.first &&
            (remote != null || connection.includes(previous.path))
        ) {
            applyRemote(connection.scope, previous.path, null)
        }
        if (remote != null) applyRemote(connection.scope, remote.first, remote.second)
    }

    private suspend fun upload(connection: VaultConnection, queued: Note) {
        var pending = dao.find(queued.scope, queued.path) ?: return
        if (pending.draftId != queued.draftId || pending.issue != null) return
        repeat(2) {
            val body = pending.draft ?: return
            val version = try {
                client.write(connection, pending.path, body, pending.baseRevision)
            } catch (error: VaultHttpException) {
                if (error.status == 409) {
                    updatePending(pending) { it.copy(issue = COUCH_CONFLICT) }
                    return
                }
                if (error.status != 412) {
                    if (error.status in setOf(400, 413, 415, 428)) {
                        updatePending(pending) { it.copy(issue = REJECTED) }
                        return
                    }
                    if (error.status != 404) throw error
                }
                val latest = client.read(connection, pending.path)
                if (latest != null && pending.baseRevision == null && body.isEmpty()) {
                    // An empty creation can reuse a note that appeared before the upload.
                    accept(pending, latest.body, latest.version)
                    return
                }
                val base = pending.baseBody
                val merged = if (latest != null && base != null) {
                    withContext(Dispatchers.Default) {
                        mergeMarkdown(base, body, latest.body)?.takeIf { it.fitsVaultLimit() }
                    }
                } else {
                    null
                }
                val updated = updatePending(pending) { current ->
                    current.copy(
                        remoteBody = latest?.body,
                        remoteRevision = latest?.revision,
                        remoteDocumentId = latest?.version?.documentId,
                        issue = if (merged == null) CONFLICT else null,
                        draft = merged ?: current.draft,
                        baseBody = if (merged == null) current.baseBody else latest?.body,
                        baseRevision = if (merged == null) current.baseRevision else latest?.revision,
                    )
                }
                pending = updated ?: return
                if (merged == null) return
                return@repeat
            }
            accept(pending, body, version)
            return
        }
        throw IOException("Vault changed during merge")
    }

    private suspend fun accept(pending: Note, body: String, version: RemoteRevision) {
        database.withTransaction {
            val current = dao.find(pending.scope, pending.path) ?: return@withTransaction
            var updated = current.copy(
                remoteBody = body,
                remoteRevision = version.revision,
                remoteDocumentId = version.documentId,
            )
            if (current.draftId == pending.draftId) {
                updated = updated.withoutDraft()
            } else if (
                current.draftId != null && current.issue == null &&
                current.sourceDraft == body
            ) {
                updated = updated.copy(baseBody = body, baseRevision = version.revision)
            }
            dao.save(updated)
        }
    }

    private suspend fun updatePending(pending: Note, change: (Note) -> Note): Note? =
        database.withTransaction {
            val current = dao.find(pending.scope, pending.path) ?: return@withTransaction null
            if (current.draftId != pending.draftId) return@withTransaction null
            change(current).also { dao.save(it) }
        }

    private suspend fun applyRemote(scope: String, path: String, remote: RemoteNote?) {
        val current = dao.find(scope, path) ?: Note(scope, path)
        if (remote == null && current.draft == null) {
            dao.remove(scope, path)
        } else {
            dao.save(current.copy(
                remoteBody = remote?.body,
                remoteRevision = remote?.revision,
                remoteDocumentId = remote?.version?.documentId,
            ))
        }
    }

    private fun Note.withoutDraft() = copy(
        baseBody = null, baseRevision = null, draft = null, draftId = null, sourceDraft = null, issue = null,
    )
}
