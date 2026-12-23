package de.felix.zeitfluss

import android.app.Application
import android.content.Context
import androidx.room.*
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

@Entity(tableName = "projects")
data class Project(@PrimaryKey val id: String = "default", val name: String = "Arbeitszeit")
@Entity(tableName = "entries", foreignKeys = [ForeignKey(entity = Project::class, parentColumns = ["id"], childColumns = ["projectId"])], indices = [Index("projectId"), Index("startAt")])
data class TimeEntry(@PrimaryKey val id: String = UUID.randomUUID().toString(), val projectId: String = "default", val startAt: Long, val endAt: Long? = null) {
    fun interval() = Interval(id, projectId, Instant.ofEpochMilli(startAt), endAt?.let(Instant::ofEpochMilli))
}
@Dao
interface TimeDao {
    @Query("SELECT * FROM entries ORDER BY startAt DESC") fun observe(): kotlinx.coroutines.flow.Flow<List<TimeEntry>>
    @Query("SELECT * FROM entries ORDER BY startAt DESC") suspend fun all(): List<TimeEntry>
    @Query("SELECT * FROM projects ORDER BY id") suspend fun projects(): List<Project>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun project(project: Project)
    @Upsert suspend fun put(entry: TimeEntry)
    @Query("DELETE FROM entries WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM entries") suspend fun clearEntries()
    @Query("DELETE FROM projects") suspend fun clearProjects()
}
@Database(entities = [Project::class, TimeEntry::class], version = 1, exportSchema = true)
abstract class TimeDatabase : RoomDatabase() { abstract fun dao(): TimeDao }

data class TimeData(val projects: List<Project>, val entries: List<TimeEntry>)

class TimeRepository(private val db: TimeDatabase) {
    val entries = db.dao().observe().map { rows -> rows.map { it.interval() } }
    suspend fun snapshot() = db.dao().all().map { it.interval() }
    suspend fun setRunning(running: Boolean) = db.withTransaction {
        val now = Instant.now()
        val rows = db.dao().all()
        val active = rows.firstOrNull { it.endAt == null }
        if (running && active == null) {
            db.dao().project(Project())
            db.dao().put(TimeEntry(startAt = now.toEpochMilli()))
        } else if (!running && active != null) {
            db.dao().put(active.copy(endAt = maxOf(now.toEpochMilli(), active.startAt + 1)))
        }
    }
    suspend fun save(entry: Interval) = db.withTransaction {
        TimeMath.validate(entry, snapshot(), Instant.now())
        db.dao().project(Project())
        db.dao().put(TimeEntry(entry.id, entry.projectId, entry.start.toEpochMilli(), entry.end?.toEpochMilli()))
    }
    suspend fun stopEntry(id: String) = db.withTransaction {
        val entry = db.dao().all().firstOrNull { it.id == id && it.endAt == null }
        if (entry != null) db.dao().put(entry.copy(endAt = maxOf(Instant.now().toEpochMilli(), entry.startAt + 1)))
    }
    suspend fun delete(id: String) = db.dao().delete(id)

    private suspend fun readData() = TimeData(db.dao().projects(), db.dao().all())
    suspend fun dataSnapshot(): TimeData = db.withTransaction { readData() }

    suspend fun createBackup(): BackupDocument = db.withTransaction {
        val data = readData()
        BackupDocument(
            BackupCodec.FORMAT, BackupCodec.VERSION, Instant.now().toEpochMilli(),
            data.projects.map { BackupProject(it.id, it.name) },
            data.entries.map { BackupEntry(it.id, it.projectId, it.startAt, it.endAt) },
        )
    }

    suspend fun restoreBackup(document: BackupDocument, expected: TimeData) = db.withTransaction {
        BackupCodec.validate(document)
        val current = readData()
        require(current.entries.none { it.endAt == null }) { "Bitte die laufende Erfassung vor dem Wiederherstellen stoppen." }
        require(current == expected) { "Die lokalen Zeiten haben sich geändert. Bitte das Backup erneut öffnen." }
        // Validate and compare before deleting anything. Room rolls back all writes on failure.
        db.dao().clearEntries()
        db.dao().clearProjects()
        document.projects.forEach { db.dao().project(Project(it.id, it.name)) }
        document.completedEntries().forEach { db.dao().put(TimeEntry(it.id, it.projectId, it.startAt, it.endAt)) }
    }
}
val Context.preferences by preferencesDataStore("appearance")
class ZeitflussApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override fun onCreate() {
        super.onCreate()
        appScope.launch { runCatching { DailyBackup.ensureScheduled(this@ZeitflussApp) } }
        appScope.launch { runCatching { TimeWidget.refresh(this@ZeitflussApp) } }
    }
    val repository by lazy { TimeRepository(Room.databaseBuilder(this, TimeDatabase::class.java, "zeitfluss.db").build()) }
    val dynamicColor get() = preferences.data.map { it[booleanPreferencesKey("dynamic")] ?: true }
    suspend fun setDynamic(value: Boolean) { preferences.edit { it[booleanPreferencesKey("dynamic")] = value } }
}
