package com.example.task_app

import androidx.room.withTransaction
import java.io.IOException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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

internal data class NoteTaskList(
    val items: List<NoteTask>,
    val draftId: String?,
    val remoteRevision: String?,
)

internal class VaultOverviewData(
    val dates: Map<LocalDate, List<NoteSummary>>,
    val hasNotes: Boolean,
    val pending: Int,
    val conflicts: Int,
    val rejected: Int,
    val tasks: Map<String, NoteTaskList> = emptyMap(),
) {
    /** Days whose daily note lists at least one unchecked task, used by the calendar markers. */
    val taskDates: Set<LocalDate> = tasks.keys.mapNotNullTo(mutableSetOf()) { it.dailyNoteDate() }
    val eventDates: Set<LocalDate> = buildSet {
        for ((date, notes) in dates) {
            if (notes.any { it.hasEvents }) add(date)
        }
    }
}

internal fun List<NoteSummary>.toVaultOverviewData(): VaultOverviewData {
    val dates = mutableMapOf<LocalDate, MutableList<NoteSummary>>()
    val tasks = mutableMapOf<String, NoteTaskList>()
    var pending = 0
    var conflicts = 0
    var rejected = 0
    for (note in this) {
        val date = note.path.dailyNoteDate()
        if (note.taskTitles.isNotEmpty()) {
            tasks[note.path] = NoteTaskList(
                note.taskTitles.lines().map { it.toNoteTask(date) },
                note.draftId,
                note.remoteRevision,
            )
        }
        if (note.isPendingUpload) pending++
        when (note.issue) {
            CONFLICT, COUCH_CONFLICT -> conflicts++
            REJECTED -> rejected++
        }

        if (date != null) dates.getOrPut(date) { mutableListOf() }.add(note)
    }
    return VaultOverviewData(dates, isNotEmpty(), pending, conflicts, rejected, tasks)
}

internal fun String.dailyNoteDate(): LocalDate? {
    val name = substringAfterLast('/')
    if (!datedNoteName.matches(name)) return null
    return try {
        LocalDate.parse(name.removeSuffix(".md"))
    } catch (_: DateTimeParseException) {
        null
    }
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

internal enum class SnsPostSaveResult { Saved, Changed, TooLarge }

internal class NoteRepository(private val database: NoteDatabase, private val client: VaultClient) {
    private val dao = database.notes()
    private val network = Mutex()
    private var uploading: Note? = null // Accessed inside Room transactions.

    fun observeOverview(connection: VaultConnection) =
        dao.observeSummaries(connection.scope, connection.directoryPrefix)
            .distinctUntilChanged()
            .map { it.toVaultOverviewData() }
            .flowOn(Dispatchers.Default)

    fun observeSnsCandidates(connection: VaultConnection, selectedDate: LocalDate, limit: Int) =
        dao.observeSnsCandidates(connection.scope, connection.directoryPrefix, "$selectedDate.md", limit)
            .distinctUntilChanged()

    fun observeDayTimeline(connection: VaultConnection, date: LocalDate) =
        dao.observeDailyNoteBodiesForDay(connection.scope, connection.directoryPrefix, "$date.md")
            .distinctUntilChanged()
            .map { notes -> notes.flatMap { it.toDayTimelineEntries(date) } }
            .flowOn(Dispatchers.Default)

    suspend fun widgetEntries(connection: VaultConnection, today: LocalDate) =
        dao.widgetEntries(connection.scope, connection.directoryPrefix, "$today.md")

    fun note(connection: VaultConnection, path: String) = dao.observeNote(connection.scope, path)

    suspend fun createDailyNote(connection: VaultConnection, path: String, body: String = ""): Boolean {
        require(connection.includes(path))
        val note = Note(scope = connection.scope, path = path, draft = body, draftId = UUID.randomUUID().toString())
        return dao.insertIfAbsent(note) != -1L
    }

    suspend fun save(
        connection: VaultConnection,
        path: String,
        body: String,
        source: Note?,
    ): Note? {
        require(connection.includes(path))
        if (body == source?.body) return null
        val scope = connection.scope
        return database.withTransaction {
            val current = dao.find(scope, path) ?: Note(scope, path)
            saveDraft(current, body, issue = null, source = source)
        }
    }

    suspend fun publishSnsPost(connection: VaultConnection, path: String, markdown: String): Boolean =
        database.withTransaction {
            require(connection.includes(path) && path.dailyNoteDate() != null)
            if (!markdown.fitsVaultLimit()) return@withTransaction false
            val current = dao.find(connection.scope, path) ?: Note(connection.scope, path)
            val body = checkNotNull(appendSnsPost(current.body, markdown, OffsetDateTime.now()))
            if (!body.fitsVaultLimit()) return@withTransaction false
            saveDraft(current, body, issue = current.issue)
            true
        }

    suspend fun editSnsPost(
        connection: VaultConnection,
        post: SnsPost,
        markdown: String,
    ): SnsPostSaveResult = changeSnsPost(connection, post, markdown) { body ->
        post.applyEdit(body, markdown)
    }

    suspend fun replyToSnsPost(
        connection: VaultConnection,
        post: SnsPost,
        markdown: String,
    ): SnsPostSaveResult = changeSnsPost(connection, post, markdown) { body ->
        post.appendReply(body, markdown, OffsetDateTime.now())
    }

    suspend fun deleteSnsPost(connection: VaultConnection, post: SnsPost): SnsPostSaveResult =
        changeSnsPost(connection, post, change = post::applyDeletion)

    private suspend fun changeSnsPost(
        connection: VaultConnection,
        post: SnsPost,
        markdown: String? = null,
        change: (String) -> String?,
    ): SnsPostSaveResult = database.withTransaction {
        val path = post.source.note.path
        require(connection.includes(path) && path.dailyNoteDate() != null)
        if (markdown != null && !markdown.fitsVaultLimit()) return@withTransaction SnsPostSaveResult.TooLarge
        val current = dao.find(connection.scope, path) ?: return@withTransaction SnsPostSaveResult.Changed
        val body = change(current.body) ?: return@withTransaction SnsPostSaveResult.Changed
        if (body == current.body) return@withTransaction SnsPostSaveResult.Saved
        if (!body.fitsVaultLimit()) return@withTransaction SnsPostSaveResult.TooLarge
        saveDraft(current, body, issue = current.issue)
        SnsPostSaveResult.Saved
    }

    suspend fun completeTask(
        connection: VaultConnection,
        task: TaskLocation,
        draftId: String?,
        remoteRevision: String?,
    ): Boolean = stageTaskChange(connection, task.path) { current ->
        if (current.draftId != draftId || current.remoteRevision != remoteRevision) {
            return@stageTaskChange null
        }
        completeMarkdownTask(current.body, task.index, task.sourceText)
    }

    suspend fun toggleSnsTask(connection: VaultConnection, task: SnsTaskEdit): Boolean =
        stageTaskChange(connection, task.path) { current ->
            if (current.draftId != task.draftId || current.remoteRevision != task.remoteRevision) {
                return@stageTaskChange null
            }
            task.applyTo(current.body)
        }

    private suspend fun stageTaskChange(
        connection: VaultConnection,
        path: String,
        change: (Note) -> String?,
    ): Boolean = database.withTransaction {
        require(connection.includes(path))
        val current = dao.find(connection.scope, path) ?: return@withTransaction false
        val body = change(current) ?: return@withTransaction false
        saveDraft(current, body, issue = current.issue)
        true
    }

    // Call within the transaction that read the current note.
    private suspend fun saveDraft(
        current: Note,
        body: String,
        issue: String?,
        source: Note? = current,
    ): Note {
        val inFlight = uploading?.takeIf { it.scope == current.scope && it.path == current.path }
        val draft = current.stageDraft(body, source, inFlight, issue)
        dao.save(draft)
        return draft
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
                var cursor = initializeRemote(connection, status)
                var wait = false
                while (currentCoroutineContext().isActive) {
                    val changes = pullChanges(connection, cursor, wait, status) ?: break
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

    suspend fun refreshRemote(connection: VaultConnection) {
        val ignoreStatus: (RemoteSyncStatus) -> Unit = {}
        var cursor = initializeRemote(connection, ignoreStatus)
        while (true) {
            val changes = pullChanges(connection, cursor, wait = false, status = ignoreStatus)
            if (changes == null) {
                // The foreground observer advanced or cleared the checkpoint.
                cursor = initializeRemote(connection, ignoreStatus)
            } else {
                if (changes.pending == 0L) return
                cursor = changes.lastSeq
            }
        }
    }

    private suspend fun initializeRemote(
        connection: VaultConnection,
        status: (RemoteSyncStatus) -> Unit,
    ): String = startRemoteSync(
        localCursor = dao.cursor(connection.cursorScope),
        probe = { client.currentCursor(connection) },
        reconcile = { reconcile(connection, it, status) },
        status = status,
    )

    private suspend fun pullChanges(
        connection: VaultConnection,
        cursor: String,
        wait: Boolean,
        status: (RemoteSyncStatus) -> Unit,
    ): RemoteChanges? {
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
        return changes.takeIf { applyChanges(connection, cursor, it, status) }
    }

    /**
     * Drops every local note and the checkpoints of this database. The checkpoints must go so the
     * next observation re-lists the Vault, while the network lock keeps a running sync from saving
     * one back after the wipe.
     */
    suspend fun clearLocal(connection: VaultConnection) = network.withLock {
        database.withTransaction {
            dao.clear(connection.scope)
            dao.clearCursors(connection.scope)
        }
    }

    suspend fun flush(connection: VaultConnection, onSending: () -> Unit) = network.withLock {
        val pending = dao.pending(connection.scope, connection.directoryPrefix)
        if (pending.isNotEmpty()) onSending()
        for (queued in pending) upload(connection, queued)
    }

    suspend fun lastSyncedAt(connection: VaultConnection): Long? = dao.lastSyncedAt(connection.cursorScope)

    private suspend fun applyChanges(
        connection: VaultConnection,
        cursor: String,
        changes: RemoteChanges,
        status: (RemoteSyncStatus) -> Unit,
    ): Boolean = network.withLock {
        if (dao.cursor(connection.cursorScope) != cursor) return@withLock false
        if (changes.entries.isEmpty() && changes.lastSeq == cursor) {
            if (changes.pending == 0L) dao.advanceCursor(connection.cursorScope, cursor, System.currentTimeMillis())
            return@withLock true
        }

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
            val lastSyncedAt = if (changes.pending == 0L) System.currentTimeMillis() else null
            dao.advanceCursor(connection.cursorScope, changes.lastSeq, lastSyncedAt)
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
        try {
            val pending = database.withTransaction {
                dao.find(queued.scope, queued.path)
                    ?.takeIf { it.draftId == queued.draftId && it.issue == null }
                    ?.also { uploading = it }
            } ?: return
            uploadDraft(connection, pending)
        } finally {
            withContext(NonCancellable) {
                database.withTransaction { uploading = null }
            }
        }
    }

    private suspend fun uploadDraft(connection: VaultConnection, first: Note) {
        var pending = first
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
                    ).also { if (merged != null) uploading = it }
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
            dao.save(current.acceptUpload(pending, body, version))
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

}

internal fun Note.stageDraft(
    body: String,
    source: Note?,
    uploading: Note?,
    issue: String? = null,
): Note {
    val sourceDraft = source?.draft
    val followsCurrent = source?.draftId != null && source.draftId == draftId && sourceDraft == draft
    val sourceAccepted = sourceDraft != null && sourceDraft == remoteBody
    // Several local saves can supersede the same in-flight upload.
    val ancestor = if (followsCurrent && uploading != null && draftId != uploading.draftId &&
        this.sourceDraft == uploading.draft
    ) this.sourceDraft else sourceDraft
    return copy(
        baseBody = when {
            followsCurrent -> baseBody
            sourceAccepted -> remoteBody
            sourceDraft == null -> source?.remoteBody
            else -> source.baseBody
        },
        baseRevision = when {
            followsCurrent -> baseRevision
            sourceAccepted -> remoteRevision
            sourceDraft == null -> source?.remoteRevision
            else -> source.baseRevision
        },
        draft = body,
        sourceDraft = ancestor,
        draftId = UUID.randomUUID().toString(),
        issue = issue,
    )
}

internal fun Note.acceptUpload(pending: Note, body: String, version: RemoteRevision): Note {
    val accepted = copy(remoteBody = body, remoteRevision = version.revision, remoteDocumentId = version.documentId)
    if (draftId == pending.draftId) return accepted.withoutDraft()
    val ancestor = sourceDraft ?: return accepted
    if (draft == null || issue != null || ancestor != pending.draft) return accepted

    val merged = mergeMarkdown(ancestor, draft, body)?.takeIf { it.fitsVaultLimit() }
    return when (merged) {
        body -> accepted.withoutDraft()
        null -> accepted.copy(baseBody = ancestor, issue = CONFLICT)
        else -> accepted.copy(baseBody = body, baseRevision = version.revision, draft = merged)
    }
}

private fun Note.withoutDraft() = copy(
    baseBody = null, baseRevision = null, draft = null, draftId = null, sourceDraft = null, issue = null,
)
