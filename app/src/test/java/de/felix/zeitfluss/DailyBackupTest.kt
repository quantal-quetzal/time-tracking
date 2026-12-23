package de.felix.zeitfluss

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = ZeitflussApp::class)
class DailyBackupTest {
    private lateinit var app: ZeitflussApp
    @Before fun setup() = runBlocking {
        app = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        app.preferences.edit { it.clear() }
        Unit
    }

    @Test fun disabledBackupDoesNotScheduleOrWrite() = runBlocking {
        DailyBackup.ensureScheduled(app)
        assertTrue(WorkManager.getInstance(app).getWorkInfosForUniqueWork(DailyBackup.WORK_NAME).get().isEmpty())
        val worker = TestListenableWorkerBuilder<DailyBackupWorker>(app).build()
        assertEquals(ListenableWorker.Result.success(), worker.doWork())
        assertNull(DailyBackup.state(app).first().lastSaved)
    }

    @Test fun schedulingIsUniqueAndDisableCancelsIt() = runBlocking {
        app.preferences.edit { it[stringPreferencesKey("daily_backup_uri")] = "content://example/backup" }
        DailyBackup.ensureScheduled(app)
        val first = WorkManager.getInstance(app).getWorkInfosForUniqueWork(DailyBackup.WORK_NAME).get().single()
        assertEquals(WorkInfo.State.ENQUEUED, first.state)
        DailyBackup.ensureScheduled(app)
        assertEquals(first.id, WorkManager.getInstance(app).getWorkInfosForUniqueWork(DailyBackup.WORK_NAME).get().single().id)
        DailyBackup.disable(app)
        assertNull(DailyBackup.state(app).first().uri)
        assertTrue(WorkManager.getInstance(app).getWorkInfosForUniqueWork(DailyBackup.WORK_NAME).get().all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test fun providerFailureKeepsLastSuccessAndAValidLocalCopyAndRetries() = runBlocking {
        app.preferences.edit {
            it[stringPreferencesKey("daily_backup_uri")] = "content://missing-provider/backup"
            it[longPreferencesKey("daily_backup_saved")] = 123L
        }
        val worker = TestListenableWorkerBuilder<DailyBackupWorker>(app).build()
        assertEquals(ListenableWorker.Result.retry(), worker.doWork())
        val state = DailyBackup.state(app).first()
        assertEquals(123L, state.lastSaved)
        assertNotNull(state.error)
        val recovery = File(app.filesDir, "last-backup.json")
        assertTrue(recovery.isFile)
        BackupCodec.decode(recovery.readBytes())
        Unit
    }

    @Test fun retryBudgetIsBounded() = runBlocking {
        app.preferences.edit { it[stringPreferencesKey("daily_backup_uri")] = "content://missing-provider/backup" }
        val worker = TestListenableWorkerBuilder<DailyBackupWorker>(app).setRunAttemptCount(3).build()
        assertEquals(ListenableWorker.Result.failure(), worker.doWork())
        assertNotNull(DailyBackup.state(app).first().error)
    }
}
