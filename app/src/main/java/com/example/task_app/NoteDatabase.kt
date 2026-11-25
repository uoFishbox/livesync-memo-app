package com.example.task_app

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    primaryKeys = ["scope", "path"],
    indices = [
        Index(value = ["scope", "remoteDocumentId"], unique = true),
        Index(value = ["scope", "snsLatestActivity"]),
    ],
)
data class Note(
    val scope: String,
    val path: String,
    val remoteBody: String? = null,
    val remoteRevision: String? = null,
    val baseBody: String? = null,
    val baseRevision: String? = null,
    val draft: String? = null,
    val draftId: String? = null,
    val sourceDraft: String? = null,
    val issue: String? = null,
    val remoteDocumentId: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "''") val taskTitles: String = "",
    @androidx.room.ColumnInfo(defaultValue = "0") val hasEvents: Boolean = false,
    val snsLatestActivity: Long? = null,
) {
    val body: String get() = draft ?: remoteBody.orEmpty()
}

data class NoteSummary(
    val path: String,
    val hasDraft: Boolean = false,
    val isPendingUpload: Boolean = false,
    val issue: String? = null,
    val taskTitles: String = "",
    val draftId: String? = null,
    val remoteRevision: String? = null,
    val hasEvents: Boolean = false,
)

data class DailyNoteBody(
    val path: String,
    val body: String,
    val draftId: String? = null,
    val remoteRevision: String? = null,
)

data class WidgetNoteEntries(
    val path: String,
    val taskTitles: String,
    val eventBody: String?,
    val draftId: String? = null,
    val remoteRevision: String? = null,
)

@Entity(primaryKeys = ["scope"])
data class SyncCursor(val scope: String, val value: String, val lastSyncedAt: Long? = null)

@Dao
interface NoteDao {
    @Query("""
        SELECT path,
            draft IS NOT NULL AS hasDraft,
            (draftId IS NOT NULL AND issue IS NULL) AS isPendingUpload,
            issue, taskTitles, draftId, remoteRevision, hasEvents
        FROM Note
        WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix
        ORDER BY path
    """)
    fun observeSummaries(scope: String, prefix: String): Flow<List<NoteSummary>>

    @Query("SELECT * FROM Note WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix")
    suspend fun list(scope: String, prefix: String): List<Note>

    @Query("SELECT * FROM Note WHERE scope = :scope AND path = :path")
    suspend fun find(scope: String, path: String): Note?

    @Query("SELECT * FROM Note WHERE scope = :scope AND path = :path")
    fun observeNote(scope: String, path: String): Flow<Note?>

    // Each indexed note has at least one thread, and its latest activity bounds every thread in it.
    // Include the next note, all ties at the cutoff second, and the selected day's priority candidates.
    @Query("""
        WITH cutoff AS (
            SELECT snsLatestActivity FROM Note
            WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix
                AND snsLatestActivity IS NOT NULL
            ORDER BY snsLatestActivity DESC
            LIMIT 1 OFFSET :limit
        )
        SELECT path, COALESCE(draft, remoteBody, '') AS body, draftId, remoteRevision FROM Note
        WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix
            AND snsLatestActivity IS NOT NULL
            AND (
                snsLatestActivity >= COALESCE((SELECT snsLatestActivity FROM cutoff), -9223372036854775808)
                OR path = :selectedName OR substr(path, -14) = '/' || :selectedName
            )
        ORDER BY substr(path, -13) DESC, path
    """)
    fun observeSnsCandidates(scope: String, prefix: String, selectedName: String, limit: Int): Flow<List<DailyNoteBody>>

    @Query("""
        SELECT path, COALESCE(draft, remoteBody, '') AS body, draftId, remoteRevision FROM Note
        WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix
            AND (path = :name OR substr(path, -14) = '/' || :name)
        ORDER BY path
    """)
    fun observeDailyNoteBodiesForDay(scope: String, prefix: String, name: String): Flow<List<DailyNoteBody>>

    @Query("""
        SELECT path, taskTitles, draftId, remoteRevision,
            CASE WHEN hasEvents AND substr(path, -13) >= :firstDayName
                THEN COALESCE(draft, remoteBody, '') END AS eventBody
        FROM Note
        WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix
            AND (taskTitles != '' OR (hasEvents AND substr(path, -13) >= :firstDayName))
        ORDER BY path
    """)
    suspend fun widgetEntries(scope: String, prefix: String, firstDayName: String): List<WidgetNoteEntries>

    @Query("SELECT * FROM Note WHERE scope = :scope AND remoteDocumentId = :id")
    suspend fun findByDocumentId(scope: String, id: String): Note?

    @Query("""
        SELECT * FROM Note WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix
            AND draftId IS NOT NULL AND issue IS NULL ORDER BY path
    """)
    suspend fun pending(scope: String, prefix: String): List<Note>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIndexed(note: Note): Long

    @Upsert suspend fun upsertIndexed(note: Note)

    suspend fun insertIfAbsent(note: Note): Long = insertIndexed(note.withContentIndex())

    suspend fun save(note: Note) = upsertIndexed(note.withContentIndex())

    @Query("DELETE FROM Note WHERE scope = :scope AND path = :path")
    suspend fun remove(scope: String, path: String)

    @Query("DELETE FROM Note WHERE scope = :scope")
    suspend fun clear(scope: String)

    @Query("SELECT value FROM SyncCursor WHERE scope = :scope")
    suspend fun cursor(scope: String): String?

    @Query("SELECT lastSyncedAt FROM SyncCursor WHERE scope = :scope")
    suspend fun lastSyncedAt(scope: String): Long?

    @Upsert suspend fun saveCursor(cursor: SyncCursor)

    @Query("""
        UPDATE SyncCursor SET value = :value, lastSyncedAt = COALESCE(:lastSyncedAt, lastSyncedAt)
        WHERE scope = :scope
    """)
    suspend fun advanceCursor(scope: String, value: String, lastSyncedAt: Long?)

    @Query("DELETE FROM SyncCursor WHERE scope = :scope")
    suspend fun clearCursor(scope: String)

    // Checkpoints are stored per folder, so a reset must also drop their folded scopes.
    @Query("DELETE FROM SyncCursor WHERE scope = :scope OR substr(scope, 1, length(:scope) + 1) = :scope || '#'")
    suspend fun clearCursors(scope: String)
}

internal val noteDatabaseMigration1To3 = object : Migration(1, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Note ADD COLUMN remoteDocumentId TEXT")
        db.execSQL("CREATE UNIQUE INDEX index_Note_scope_remoteDocumentId ON Note (scope, remoteDocumentId)")
        db.execSQL("DELETE FROM SyncCursor")
    }
}

// An installed build with Paging may have already upgraded the local database.
internal val noteDatabaseMigration2To3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE Note_previous (
                scope TEXT NOT NULL, path TEXT NOT NULL, remoteBody TEXT, remoteRevision TEXT,
                baseBody TEXT, baseRevision TEXT, draft TEXT, draftId TEXT, sourceDraft TEXT, issue TEXT,
                PRIMARY KEY (scope, path)
            )
        """.trimIndent())
        db.execSQL("""
            INSERT INTO Note_previous (
                scope, path, remoteBody, remoteRevision, baseBody, baseRevision, draft, draftId, sourceDraft, issue
            )
            SELECT scope, path, remoteBody, remoteRevision, baseBody, baseRevision, draft, draftId, sourceDraft, issue
            FROM Note
        """.trimIndent())
        db.execSQL("DROP TABLE Note")
        db.execSQL("ALTER TABLE Note_previous RENAME TO Note")
        noteDatabaseMigration1To3.migrate(db)
    }
}

internal val noteDatabaseMigration3To4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Note ADD COLUMN taskTitles TEXT NOT NULL DEFAULT ''")
    }
}

internal val noteDatabaseMigration4To5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.query("SELECT rowid, COALESCE(draft, remoteBody, '') FROM Note ORDER BY rowid").use { rows ->
            while (rows.moveToNext()) {
                val titles = extractTaskTitles(rows.getString(1))
                if (titles.isNotEmpty()) {
                    db.execSQL("UPDATE Note SET taskTitles = ? WHERE rowid = ?", arrayOf(titles, rows.getLong(0)))
                }
            }
        }
    }
}

private fun Note.withContentIndex(): Note {
    val body = body
    val isDailyNote = path.dailyNoteDate() != null
    return copy(
        taskTitles = extractTaskTitles(body),
        hasEvents = isDailyNote && hasTimelineEvents(body),
        snsLatestActivity = if (isDailyNote) DailyNoteBody(path, body).latestSnsActivity() else null,
    )
}

internal val noteDatabaseMigration5To6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Note ADD COLUMN hasEvents INTEGER NOT NULL DEFAULT 0")
        db.query("SELECT rowid, path, COALESCE(draft, remoteBody, '') FROM Note ORDER BY rowid").use { rows ->
            while (rows.moveToNext()) {
                if (rows.getString(1).dailyNoteDate() != null && hasTimelineEvents(rows.getString(2))) {
                    db.execSQL("UPDATE Note SET hasEvents = 1 WHERE rowid = ?", arrayOf(rows.getLong(0)))
                }
            }
        }
    }
}

internal val noteDatabaseMigration6To7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE SyncCursor ADD COLUMN lastSyncedAt INTEGER")
    }
}

internal val noteDatabaseMigration7To8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Note ADD COLUMN snsLatestActivity INTEGER")
        db.query("""
            SELECT rowid, path, COALESCE(draft, remoteBody, '') FROM Note
            WHERE substr(path, -13) GLOB '[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9].md'
                AND (length(path) = 13 OR substr(path, -14, 1) = '/')
            ORDER BY rowid
        """.trimIndent()).use { rows ->
            while (rows.moveToNext()) {
                val path = rows.getString(1)
                if (path.dailyNoteDate() == null) continue
                val latest = DailyNoteBody(path, rows.getString(2)).latestSnsActivity() ?: continue
                db.execSQL("UPDATE Note SET snsLatestActivity = ? WHERE rowid = ?", arrayOf(latest, rows.getLong(0)))
            }
        }
        db.execSQL("CREATE INDEX index_Note_scope_snsLatestActivity ON Note (scope, snsLatestActivity)")
    }
}

@Database(entities = [Note::class, SyncCursor::class], version = 8, exportSchema = false)
abstract class NoteDatabase : RoomDatabase() {
    abstract fun notes(): NoteDao
}
