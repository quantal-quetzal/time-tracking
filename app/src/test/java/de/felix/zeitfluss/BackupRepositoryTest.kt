package de.felix.zeitfluss

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class BackupRepositoryTest {
    private lateinit var db: TimeDatabase
    private lateinit var repository: TimeRepository
    private val captured = Instant.now().minusSeconds(86400).toEpochMilli()
    private val incoming = BackupDocument(BackupCodec.FORMAT, 1, captured,
        listOf(BackupProject("other", "Neues Projekt")),
        listOf(BackupEntry("incoming", "other", captured - 3_600_123, captured - 123)))

    @Before fun setup() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TimeDatabase::class.java).allowMainThreadQueries().build()
        repository = TimeRepository(db)
        db.dao().project(Project())
        db.dao().put(TimeEntry("original", "default", captured - 7200000, captured - 3600000))
    }
    @After fun close() { db.close() }

    @Test fun exportAndRestorePreservesTheEntireDatabase() = runBlocking {
        db.dao().project(Project("unused", "Projekt ohne Einträge"))
        val original = repository.dataSnapshot()
        val exported = BackupCodec.decode(BackupCodec.encode(repository.createBackup()))
        repository.restoreBackup(incoming, original)
        repository.restoreBackup(exported, repository.dataSnapshot())
        assertEquals(original, repository.dataSnapshot())
    }

    @Test fun restoreReplacesProjectsEntriesAndIdsTogether() = runBlocking {
        repository.restoreBackup(incoming, repository.dataSnapshot())
        assertEquals(listOf(Project("other", "Neues Projekt")), db.dao().projects())
        assertEquals(listOf(TimeEntry("incoming", "other", captured - 3_600_123, captured - 123)), db.dao().all())
        // Starting again still creates the implicit default project after restoring future projects.
        repository.setRunning(true)
        assertEquals(1, db.dao().all().count { it.endAt == null })
        assertTrue(db.dao().projects().any { it.id == "default" })
    }

    @Test fun invalidBackupLeavesOriginalDatabaseUntouched() = runBlocking {
        val original = repository.dataSnapshot()
        try { repository.restoreBackup(incoming.copy(projects = emptyList()), original); fail("Expected validation failure") }
        catch (_: IllegalArgumentException) { }
        assertEquals(original, repository.dataSnapshot())
    }

    @Test fun editsAfterPreviewAbortRestore() = runBlocking {
        val expected = repository.dataSnapshot()
        db.dao().put(TimeEntry("later", "default", captured + 1000, captured + 2000))
        val changed = repository.dataSnapshot()
        try { repository.restoreBackup(incoming, expected); fail("Expected stale preview failure") }
        catch (_: IllegalArgumentException) { }
        assertEquals(changed, repository.dataSnapshot())
    }

    @Test fun runningLocalTimerPreventsRestore() = runBlocking {
        repository.setRunning(true)
        val original = repository.dataSnapshot()
        try { repository.restoreBackup(incoming, original); fail("Expected active timer failure") }
        catch (_: IllegalArgumentException) { }
        assertEquals(original, repository.dataSnapshot())
    }

    @Test fun activeBackupTimerIsClosedAtBackupTimestamp() = runBlocking {
        repository.restoreBackup(incoming.copy(entries = incoming.entries.map { it.copy(endAt = null) }), repository.dataSnapshot())
        assertEquals(captured, db.dao().all().single().endAt)
        assertTrue(db.dao().all().none { it.endAt == null })
    }

    @Test fun confirmedEmptyBackupCanClearData() = runBlocking {
        repository.restoreBackup(incoming.copy(entries = emptyList(), projects = emptyList()), repository.dataSnapshot())
        assertTrue(db.dao().all().isEmpty())
        assertTrue(db.dao().projects().isEmpty())
    }

    @Test fun insertFailureRollsBackDeletionOfExistingEntriesAndProjects() = runBlocking {
        val original = repository.dataSnapshot()
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_import BEFORE INSERT ON entries WHEN NEW.id = 'incoming' BEGIN SELECT RAISE(ABORT, 'test import failure'); END")
        try { repository.restoreBackup(incoming, original); fail("Expected database failure") }
        catch (_: android.database.sqlite.SQLiteException) { }
        assertEquals(original, repository.dataSnapshot())
    }

    @Test fun staleNotificationCannotStopANewerTimer() = runBlocking {
        repository.setRunning(true)
        val active = db.dao().all().first { it.endAt == null }
        repository.stopEntry("original")
        assertNull(db.dao().all().first { it.id == active.id }.endAt)
        repository.stopEntry(active.id)
        assertNotNull(db.dao().all().first { it.id == active.id }.endAt)
        val stopped = repository.dataSnapshot()
        repository.stopEntry(active.id)
        assertEquals(stopped, repository.dataSnapshot())
    }
}
