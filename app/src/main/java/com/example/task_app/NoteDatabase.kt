package com.example.task_app

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(primaryKeys = ["scope", "path"], indices = [Index(value = ["scope", "remoteDocumentId"], unique = true)])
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
) {
    val body: String get() = draft ?: remoteBody.orEmpty()
}

@Entity(primaryKeys = ["scope"])
data class SyncCursor(val scope: String, val value: String)

@Dao
interface NoteDao {
    @Query("SELECT * FROM Note WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix ORDER BY path")
    fun observe(scope: String, prefix: String): Flow<List<Note>>

    @Query("SELECT * FROM Note WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix")
    suspend fun list(scope: String, prefix: String): List<Note>

    @Query("SELECT * FROM Note WHERE scope = :scope AND path = :path")
    suspend fun find(scope: String, path: String): Note?

    @Query("SELECT * FROM Note WHERE scope = :scope AND remoteDocumentId = :id")
    suspend fun findByDocumentId(scope: String, id: String): Note?

    @Query("""
        SELECT * FROM Note WHERE scope = :scope AND substr(path, 1, length(:prefix)) = :prefix
            AND draftId IS NOT NULL AND issue IS NULL ORDER BY path
    """)
    suspend fun pending(scope: String, prefix: String): List<Note>

    @Upsert suspend fun save(note: Note)

    @Query("DELETE FROM Note WHERE scope = :scope AND path = :path")
    suspend fun remove(scope: String, path: String)

    @Query("SELECT value FROM SyncCursor WHERE scope = :scope")
    suspend fun cursor(scope: String): String?

    @Upsert suspend fun saveCursor(cursor: SyncCursor)

    @Query("DELETE FROM SyncCursor WHERE scope = :scope")
    suspend fun clearCursor(scope: String)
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

@Database(entities = [Note::class, SyncCursor::class], version = 3, exportSchema = false)
abstract class NoteDatabase : RoomDatabase() {
    abstract fun notes(): NoteDao
}
