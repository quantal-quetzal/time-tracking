package de.felix.zeitfluss

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

data class DailyBackupState(val uri: String? = null, val name: String = "", val lastSaved: Long? = null, val error: String? = null)

object DailyBackup {
    const val WORK_NAME = "daily-backup"
    private val uriKey = stringPreferencesKey("daily_backup_uri")
    private val nameKey = stringPreferencesKey("daily_backup_name")
    private val savedKey = longPreferencesKey("daily_backup_saved")
    private val errorKey = stringPreferencesKey("daily_backup_error")
    private val mutex = Mutex()

    fun state(context: Context) = context.preferences.data.map { DailyBackupState(it[uriKey], it[nameKey].orEmpty(), it[savedKey], it[errorKey]) }

    suspend fun configure(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val old = state(context).first()
            val resolver = context.contentResolver
            try {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                require(resolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }) {
                    "Dieser Speicherort erlaubt keine täglichen Backups. Bitte einen anderen wählen."
                }
                val saved = write(context, uri)
                val name = runCatching {
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                }.getOrNull() ?: "Zeitfluss-Backup.json"
                context.preferences.edit { it[uriKey] = uri.toString(); it[nameKey] = name; it[savedKey] = saved; it.remove(errorKey) }
                schedule(context)
                if (old.uri != null && old.uri != uri.toString()) release(context, Uri.parse(old.uri))
            } catch (e: Exception) {
                // Keep a previously configured backup working when a replacement fails.
                if (state(context).first().uri != uri.toString()) release(context, uri)
                throw e
            }
        }
    }

    suspend fun disable(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val old = state(context).first()
            context.preferences.edit { it.remove(uriKey); it.remove(nameKey); it.remove(savedKey); it.remove(errorKey) }
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME).result.get()
            old.uri?.let { release(context, Uri.parse(it)) }
        }
    }

    suspend fun ensureScheduled(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock { schedule(context) }
    }

    private suspend fun schedule(context: Context) {
        if (state(context).first().uri != null) {
            val request = PeriodicWorkRequestBuilder<DailyBackupWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(24, TimeUnit.HOURS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request).result.get()
        }
    }

    suspend fun run(context: Context) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val target = state(context).first().uri ?: return@withLock
            val saved = write(context, Uri.parse(target))
            context.preferences.edit { it[savedKey] = saved; it.remove(errorKey) }
        }
    }

    suspend fun recordError(context: Context, message: String) {
        context.preferences.edit { if (it[uriKey] != null) it[errorKey] = message }
    }

    private suspend fun write(context: Context, uri: Uri): Long {
        val repository = (context.applicationContext as ZeitflussApp).repository
        val bytes = BackupCodec.encode(repository.createBackup())
        // Keep a complete local recovery copy before asking a cloud provider to replace its file.
        val local = AtomicFile(File(context.filesDir, "last-backup.json"))
        val staging = local.startWrite()
        try { staging.write(bytes); local.finishWrite(staging) }
        catch (e: Exception) { local.failWrite(staging); throw e }
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("No output stream")
        output.use { it.write(bytes) }
        return Instant.now().toEpochMilli()
    }

    private fun release(context: Context, uri: Uri) {
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
    }
}

class DailyBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            DailyBackup.run(applicationContext)
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: SecurityException) {
            DailyBackup.recordError(applicationContext, "Speicherort erneut wählen")
            Result.failure()
        } catch (_: IllegalArgumentException) {
            DailyBackup.recordError(applicationContext, "Backup konnte nicht erstellt werden")
            Result.failure()
        } catch (_: Exception) {
            DailyBackup.recordError(applicationContext, "Backup fehlgeschlagen")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
