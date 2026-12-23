@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package de.felix.zeitfluss

import android.app.Application
import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.*
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class RestorePreview(val document: BackupDocument, val localData: TimeData)

class BackupViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = (app as ZeitflussApp).repository
    private val resolver = app.contentResolver
    val daily = DailyBackup.state(app).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DailyBackupState())
    var busy by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null); private set
    var error by mutableStateOf<String?>(null); private set
    var preview by mutableStateOf<RestorePreview?>(null); private set

    private fun work(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        error = null
        viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { error = e.message ?: "Die Sicherung ist ungültig." }
            catch (_: SecurityException) { error = "Kein Zugriff auf diese Datei. Bitte im Dateidialog erneut auswählen." }
            catch (_: IOException) { error = "Datei nicht übertragen. Verbindung und Speicherplatz prüfen." }
            catch (_: Exception) { error = "Fehlgeschlagen. Bitte erneut versuchen." }
            finally { busy = false }
        }
    }

    fun save(uri: Uri) = work {
        val count = withContext(Dispatchers.IO) {
            val document = repository.createBackup()
            val bytes = BackupCodec.encode(document)
            val stream = resolver.openOutputStream(uri, "w") ?: throw IOException("No output stream")
            stream.use { it.write(bytes) }
            document.entries.size
        }
        message = "$count Einträge gesichert"
    }

    fun open(uri: Uri) = work {
        preview = null
        val candidate = withContext(Dispatchers.IO) {
            val stream = resolver.openInputStream(uri) ?: throw IOException("No input stream")
            val document = stream.use { BackupCodec.read(it) }
            val local = repository.dataSnapshot()
            require(local.entries.none { it.endAt == null }) { "Bitte die laufende Erfassung stoppen und das Backup erneut öffnen." }
            RestorePreview(document, local)
        }
        preview = candidate
    }

    fun restore() {
        val candidate = preview ?: return
        work {
            withContext(Dispatchers.IO) { repository.restoreBackup(candidate.document, candidate.localData) }
            preview = null
            message = "${candidate.document.completedEntries().size} Einträge wiederhergestellt."
            // The DB commit is already complete; a widget error must not report a failed import.
            try { withContext(Dispatchers.IO) { TimeWidget.refresh(getApplication()) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message += " Widget-Aktualisierung ausstehend." }
        }
    }

    fun configureDaily(uri: Uri) = work {
        DailyBackup.configure(getApplication(), uri)
        message = "Tägliche Sicherung aktiviert"
    }
    fun disableDaily() = work { DailyBackup.disable(getApplication()) }
    fun saveDaily() = work {
        try { DailyBackup.run(getApplication()); message = "Gesichert" }
        catch (e: Exception) {
            if (e is CancellationException) throw e
            DailyBackup.recordError(getApplication(), "Backup fehlgeschlagen")
            throw e
        }
    }
    fun cancelRestore() { if (!busy) { preview = null; error = null } }
    fun beginPick() { message = null; error = null }
    fun pickerUnavailable() { error = "Keine Dateien-App gefunden." }
}

@Composable
fun BackupScreen(onBack: () -> Unit, vm: BackupViewModel = viewModel()) {
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.save(uri)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.open(uri)
    }
    val daily by vm.daily.collectAsStateWithLifecycle()
    val dailyPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.configureDaily(uri)
    }
    val statusTime = DateTimeFormatter.ofPattern("dd.MM., HH:mm", Locale.GERMANY).withZone(ZoneId.systemDefault())
    val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss", Locale.ROOT).withZone(ZoneId.systemDefault())
    Scaffold(
            contentWindowInsets = WindowInsets(0),
            topBar = { ScreenTopBar("Backups", onBack) },
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Card {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Täglich sichern", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Switch(checked = daily.uri != null, enabled = !vm.busy, onCheckedChange = { enabled ->
                                if (!enabled) vm.disableDaily() else {
                                    vm.beginPick()
                                    try { dailyPicker.launch("Zeitfluss-Backup.json") }
                                    catch (_: ActivityNotFoundException) { vm.pickerUnavailable() }
                                }
                            })
                        }
                        if (daily.uri != null) {
                            Text(daily.name)
                            daily.lastSaved?.let { Text("Zuletzt ${statusTime.format(Instant.ofEpochMilli(it))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            daily.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                            Text("Ersetzt täglich diese Datei.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = vm::saveDaily, enabled = !vm.busy) { Text("Jetzt sichern") }
                                TextButton(enabled = !vm.busy, onClick = {
                                    vm.beginPick()
                                    try { dailyPicker.launch("Zeitfluss-Backup.json") }
                                    catch (_: ActivityNotFoundException) { vm.pickerUnavailable() }
                                }) { Text("Ändern") }
                            }
                        } else Text("Speicherort einmal auswählen, z. B. Google Drive.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                OutlinedButton(enabled = !vm.busy, onClick = {
                    vm.beginPick()
                    try { save.launch("Zeitfluss-Backup-${stamp.format(Instant.now())}.json") }
                    catch (_: ActivityNotFoundException) { vm.pickerUnavailable() }
                }, modifier = Modifier.fillMaxWidth()) { Text("Backup exportieren") }
                OutlinedButton(enabled = !vm.busy, onClick = {
                    vm.beginPick()
                    try { open.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }
                    catch (_: ActivityNotFoundException) { vm.pickerUnavailable() }
                }, modifier = Modifier.fillMaxWidth()) { Text("Backup öffnen") }
                if (vm.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                vm.message?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }

            }
        }
        vm.preview?.let { preview ->
            val document = preview.document
            val captured = DateTimeFormatter.ofPattern("d. MMMM uuuu, HH:mm:ss", Locale.GERMANY).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(document.capturedAt))
            AlertDialog(
                onDismissRequest = vm::cancelRestore,
                title = { Text("Zeiten ersetzen?") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Sicherung vom $captured")
                        Text("${document.completedEntries().size} Einträge aus dem Backup ersetzen ${preview.localData.entries.size} vorhandene Einträge.")
                        if (document.entries.any { it.endAt == null }) Text("Laufende Zeiten enden am Sicherungszeitpunkt.")
                        if (document.completedEntries().isEmpty()) Text("Das Backup ist leer. Alle lokalen Einträge werden gelöscht.", color = MaterialTheme.colorScheme.error)
                        vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                },
                confirmButton = { TextButton(onClick = vm::restore, enabled = !vm.busy, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Wiederherstellen") } },
                dismissButton = { TextButton(onClick = vm::cancelRestore, enabled = !vm.busy) { Text("Abbrechen") } },
            )
        }
}
