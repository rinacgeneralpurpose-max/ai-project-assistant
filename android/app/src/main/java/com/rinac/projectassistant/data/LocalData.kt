package com.rinac.projectassistant.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "projects")
data class ProjectRow(
    @PrimaryKey val id: String,
    val client: String,
    val name: String,
    val stage: String = "",
    val source: String = "local",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "tasks", indices = [Index("projectId")])
data class TaskRow(
    @PrimaryKey val id: String,
    val projectId: String,
    val title: String,
    val stage: String = "",
    val dueDate: String? = null,
    val status: String = "pending",
    val fromServer: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "updates", indices = [Index("projectId")])
data class UpdateRow(
    @PrimaryKey val id: String,
    val projectId: String,
    val transcript: String,
    val proposedDue: String?,
    val proposedAction: String?,
    val createdAt: Long = System.currentTimeMillis(),
    val syncState: String = "local_only",
    val serverSubmissionId: String? = null,
    val rawSpeech: String = "",
    val factsJson: String = "{}"
)

@Entity(tableName = "outbox", indices = [Index(value = ["updateId"], unique = true)])
data class OutboxRow(
    @PrimaryKey val id: String,
    val updateId: String,
    val status: String = "waiting_for_sync",
    val attempts: Int = 0,
    val lastError: String? = null
)

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY client COLLATE NOCASE, name COLLATE NOCASE")
    fun watchProjects(): Flow<List<ProjectRow>>

    @Query("SELECT * FROM tasks ORDER BY projectId, stage, title")
    fun watchAllTasks(): Flow<List<TaskRow>>

    @Query("SELECT * FROM tasks WHERE status = 'pending' ORDER BY dueDate, title")
    fun watchPendingTasks(): Flow<List<TaskRow>>

    @Query("SELECT * FROM tasks WHERE status = 'pending' ORDER BY dueDate, title")
    suspend fun getPendingTaskSnapshot(): List<TaskRow>

    @Query("SELECT * FROM tasks WHERE projectId = :projectId ORDER BY stage, title")
    fun watchProjectTasks(projectId: String): Flow<List<TaskRow>>

    @Query("SELECT * FROM tasks WHERE projectId = :projectId ORDER BY stage, title")
    suspend fun getProjectTasks(projectId: String): List<TaskRow>

    @Query("SELECT * FROM updates ORDER BY createdAt DESC")
    fun watchUpdates(): Flow<List<UpdateRow>>

    @Query("SELECT * FROM projects ORDER BY client COLLATE NOCASE")
    suspend fun getProjectsSnapshot(): List<ProjectRow>

    @Query("SELECT * FROM tasks ORDER BY projectId, stage, title")
    suspend fun getTasksSnapshot(): List<TaskRow>

    @Query("SELECT * FROM updates ORDER BY createdAt")
    suspend fun getUpdatesSnapshot(): List<UpdateRow>

    @Query("SELECT * FROM projects WHERE client = :name COLLATE NOCASE OR name = :name COLLATE NOCASE LIMIT 1")
    suspend fun findByName(name: String): ProjectRow?

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getProject(id: String): ProjectRow?

    @Query("SELECT * FROM tasks WHERE projectId = :projectId AND title = :title COLLATE NOCASE AND status = 'pending' LIMIT 1")
    suspend fun findPendingTask(projectId: String, title: String): TaskRow?

    @Query("SELECT * FROM tasks WHERE id = :id LIMIT 1")
    suspend fun getTask(id: String): TaskRow?

    @Query("SELECT * FROM updates WHERE id = :id LIMIT 1")
    suspend fun getUpdate(id: String): UpdateRow?

    @Query("SELECT * FROM outbox WHERE status = 'waiting_for_sync' ORDER BY rowid LIMIT 20")
    suspend fun waitingOutbox(): List<OutboxRow>

    @Query("SELECT * FROM updates WHERE serverSubmissionId IS NOT NULL")
    suspend fun submittedUpdates(): List<UpdateRow>

    @Query("SELECT COUNT(*) FROM outbox WHERE status = 'waiting_for_sync'")
    fun watchWaitingCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putProject(row: ProjectRow)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putServerTaskIfAbsent(row: TaskRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTask(row: TaskRow)

    @Insert
    suspend fun putUpdate(row: UpdateRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putOutbox(row: OutboxRow)

    @Update
    suspend fun updateDraft(row: UpdateRow)

    @Update
    suspend fun updateOutbox(row: OutboxRow)
}

@Database(
    entities = [ProjectRow::class, TaskRow::class, UpdateRow::class, OutboxRow::class],
    version = 2,
    exportSchema = true
)
abstract class LocalDb : RoomDatabase() {
    abstract fun dao(): ProjectDao
    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE updates ADD COLUMN rawSpeech TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE updates ADD COLUMN factsJson TEXT NOT NULL DEFAULT '{}'")
            }
        }
        @Volatile private var instance: LocalDb? = null
        fun get(context: Context): LocalDb = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext, LocalDb::class.java,
                "project-assistant-offline.db"
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}
