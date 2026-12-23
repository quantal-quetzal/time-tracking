@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package de.felix.zeitfluss

import android.app.Application
import android.os.Bundle
import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val app = application as ZeitflussApp
            val dynamic by app.dynamicColor.collectAsStateWithLifecycle(true)
            val dark = isSystemInDarkTheme()
            val colors = if (dynamic && android.os.Build.VERSION.SDK_INT >= 31) {
                if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
            } else if (dark) darkColorScheme() else lightColorScheme()
            MaterialExpressiveTheme(colorScheme = colors) { Zeitfluss() }
        }
    }
}
class TimeViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = (app as ZeitflussApp).repository
    val entries = repository.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val loaded = repository.entries.map { true }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val now = flow { while (true) { emit(Instant.now()); delay(1000) } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Instant.now())
    var busy by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    private fun work(action: suspend () -> Unit) {
        if (busy) return
        viewModelScope.launch {
            busy = true
            try { action(); TimeWidget.refresh(getApplication()) }
            catch (e: Exception) { if (e is CancellationException) throw e; error = e.message ?: "Die Änderung konnte nicht gespeichert werden." }
            finally { busy = false }
        }
    }
    fun running(value: Boolean) = work { repository.setRunning(value) }
    fun save(entry: Interval, done: () -> Unit) = work { repository.save(entry); done() }
    fun delete(id: String, done: () -> Unit) = work { repository.delete(id); done() }
    fun dynamic(value: Boolean) { viewModelScope.launch { (getApplication<Application>() as ZeitflussApp).setDynamic(value) } }
    fun indicator(value: Boolean) { viewModelScope.launch(Dispatchers.IO) { RunningIndicator.setEnabled(getApplication(), value) } }
    fun refreshIndicator() { viewModelScope.launch(Dispatchers.IO) { RunningIndicator.sync(getApplication()) } }
}
private val de = Locale.GERMANY
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", de)
private fun Instant.time(zone: ZoneId) = atZone(zone).format(timeFormat)

@Composable fun Zeitfluss(vm: TimeViewModel = viewModel()) {
    val entries by vm.entries.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val zone = ZoneId.systemDefault()
    val today = now.atZone(zone).toLocalDate()
    val navigation = rememberNavController()
    val destination by navigation.currentBackStackEntryAsState()
    val route = destination?.destination?.route ?: "timer"
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = entries.firstOrNull { it.id == editingId }
    var editorOpen by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val active = entries.firstOrNull { it.end == null }
    val context = LocalContext.current
    val indicatorEnabled by RunningIndicator.enabled(context).collectAsStateWithLifecycle(true)
    var notificationsAllowed by remember { mutableStateOf(RunningIndicator.allowed(context)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsAllowed = RunningIndicator.allowed(context)
        vm.indicator(granted)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsAllowed = RunningIndicator.allowed(context)
        vm.refreshIndicator()
    }
    LaunchedEffect(active?.id) {
        if (active != null && RunningIndicator.shouldRequest(context)) {
            RunningIndicator.markAsked(context)
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(vm.error) { vm.error?.let { snackbar.showSnackbar(it); vm.error = null } }
    Scaffold(containerColor = MaterialTheme.colorScheme.surface, snackbarHost = { SnackbarHost(snackbar) }, bottomBar = {
        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            listOf(Triple("timer", "Timer", "timer"), Triple("times", "Zeiten", "chart"), Triple("settings", "Einstellungen", "settings")).forEach { (target, label, icon) ->
                NavigationBarItem(
                    selected = route == target || route.startsWith("$target/"),
                    onClick = {
                        navigation.navigate(target) {
                            popUpTo(navigation.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    icon = { Mark(icon) }, label = { Text(label) },
                )
            }
        }
    }) { padding ->
        NavHost(navigation, startDestination = "timer", modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            composable("timer") {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        if (!loaded) CircularProgressIndicator(Modifier.align(Alignment.Center))
                        else Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
                            TimerScreen(entries, active, today, now, zone, vm.busy,
                                onToggle = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); vm.running(active == null) },
                                onEdit = { editingId = it.id; editorOpen = true }, onAdd = { editingId = null; editorOpen = true })
                        }
                    }
                }
            }
            composable("times") {
                Scaffold(contentWindowInsets = WindowInsets(0), topBar = { ScreenTopBar("Zeiten") }) { innerPadding ->
                    Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.TopCenter) {
                        if (!loaded) CircularProgressIndicator(Modifier.align(Alignment.Center))
                        else Box(Modifier.widthIn(max = 760.dp).fillMaxSize()) {
                            HistoryScreen(entries, now, zone, onEdit = { editingId = it.id; editorOpen = true }, onAdd = { editingId = null; editorOpen = true }, onError = { vm.error = it })
                        }
                    }
                }
            }
            composable("settings") {
                val app = context.applicationContext as ZeitflussApp
                val dynamic by app.dynamicColor.collectAsStateWithLifecycle(true)
                SettingsScreen(dynamic, indicatorEnabled && notificationsAllowed, vm::dynamic, onIndicator = { enabled ->
                    vm.indicator(enabled)
                    if (enabled && !notificationsAllowed) {
                        if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                    }
                }, onBackups = { navigation.navigate("settings/backups") { launchSingleTop = true } })
            }
            composable("settings/backups") {
                BackupScreen(onBack = { navigation.popBackStack() })
            }
        }
    }
    if (editorOpen && loaded) EntryEditor(editing, entries, now, zone, vm.busy, onDismiss = { if (!vm.busy) editorOpen = false }, onSave = { vm.save(it) { editorOpen = false } }, onDelete = { editing?.let { vm.delete(it.id) { editorOpen = false } } })
}

@Composable private fun TimerScreen(entries: List<Interval>, active: Interval?, today: LocalDate, now: Instant, zone: ZoneId, busy: Boolean, onToggle: () -> Unit, onEdit: (Interval) -> Unit, onAdd: () -> Unit) {
    val todaySlices = TimeMath.slices(entries, today, today.plusDays(1), zone, now)
    val total = TimeMath.dailyCounter(entries, zone, now).seconds
    val rotation = if (active != null) rememberInfiniteTransition(label = "Arbeitszeit").animateFloat(0f, 360f, infiniteRepeatable(tween(20_000, easing = LinearEasing)), label = "Form") else null
    val face = MaterialShapes.Cookie12Sided.toShape()
    val container by animateColorAsState(if (active != null) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, label = "Status")
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Heute", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(today.format(DateTimeFormatter.ofPattern("EEE, d. MMM", de)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.widthIn(max = 360.dp).fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = rotation?.value ?: 0f }.background(container, face))
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (active != null) Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                            Text(if (active != null) "Läuft" else "Arbeitszeit", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        }
                        Text(TimeMath.clock(total, true), fontSize = 44.sp, fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"), maxLines = 1)
                        if (active != null) {
                            Text("Aktuell ${TimeMath.clock(Duration.between(active.start, now).seconds, true)}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                            TextButton(onClick = { onEdit(active) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) {
                                Text("Seit ${active.start.time(zone)}  ✎", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }
        item {
            Button(onClick = onToggle, enabled = !busy, modifier = Modifier.fillMaxWidth().height(72.dp), shapes = ButtonDefaults.shapes()) {
                Mark(if (active == null) "play" else "stop"); Spacer(Modifier.width(12.dp))
                Text(if (active == null) "Starten" else "Stoppen", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Einträge", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = onAdd) { Text("+ Eintragen") }
            }
        }
        if (todaySlices.isEmpty()) item { Text("Keine Einträge", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(todaySlices.sortedByDescending { it.start }, key = { it.entry.id }) { slice -> EntryRow(slice, zone, onEdit) }
    }
}

@Composable private fun EntryRow(slice: DaySlice, zone: ZoneId, onEdit: (Interval) -> Unit) {
    Surface(onClick = { onEdit(slice.entry) }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = CircleShape) { Mark(if (slice.entry.end == null) "play" else "check", Modifier.padding(10.dp)) }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text("${slice.start.time(zone)} – ${if (slice.end.atZone(zone).toLocalDate() > slice.date) "24:00" else if (slice.entry.end == null) "läuft" else slice.end.time(zone)}", fontWeight = FontWeight.SemiBold)
                Text(if (slice.entry.end == null) "Laufende Erfassung" else "Arbeitszeit", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
            Text("${TimeMath.clock(slice.seconds)} h", fontWeight = FontWeight.SemiBold)
        }
    }
}
@Composable private fun EmptyCard(title: String, subtitle: String? = null) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(24.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (subtitle != null) Text(subtitle, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun HistoryScreen(entries: List<Interval>, now: Instant, zone: ZoneId, onEdit: (Interval) -> Unit, onAdd: () -> Unit, onError: (String) -> Unit) {
    var monthText by rememberSaveable { mutableStateOf(YearMonth.from(now.atZone(zone)).toString()) }
    val month = YearMonth.parse(monthText)
    var view by rememberSaveable { mutableIntStateOf(0) }
    var selectedDay by remember(monthText) { mutableStateOf<LocalDate?>(null) }
    val slices = TimeMath.slices(entries, month.atDay(1), month.plusMonths(1).atDay(1), zone, now)
    val days = slices.groupBy { it.date }.toSortedMap(compareByDescending { it })
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportContents by rememberSaveable { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            try { withContext(Dispatchers.IO) { requireNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter(Charsets.UTF_8).use { it.write(exportContents) } } }
            catch (e: Exception) { onError("Export fehlgeschlagen: ${e.message}") }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                listOf("Einträge", "Monat").forEachIndexed { index, label ->
                    SegmentedButton(selected = view == index, onClick = { view = index }, shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(label) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { monthText = month.minusMonths(1).toString() }) { Text("‹", fontSize = 32.sp, modifier = Modifier.semantics { contentDescription = "Vorheriger Monat" }) }
                Text(month.format(DateTimeFormatter.ofPattern("MMMM uuuu", de)).replaceFirstChar { it.titlecase(de) }, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                IconButton(onClick = { monthText = month.plusMonths(1).toString() }) { Text("›", fontSize = 32.sp, modifier = Modifier.semantics { contentDescription = "Nächster Monat" }) }
            }
        }
        if (view == 1) {
            item {
                Column(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(MaterialTheme.colorScheme.primaryContainer).padding(24.dp)) {
                    Text("Gesamt", style = MaterialTheme.typography.labelMedium, letterSpacing = 1.sp)
                    Text("${TimeMath.clock(slices.sumOf { it.seconds })} h", fontSize = 44.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
                    Text("${days.size} Arbeitstage  ·  Ø ${TimeMath.clock(if (days.isEmpty()) 0 else slices.sumOf { it.seconds } / days.size)} h / Tag")
                }
            }
            item {
                Text("Stunden pro Tag", style = MaterialTheme.typography.titleMedium)
                val totals = (1..month.lengthOfMonth()).map { day -> days[month.atDay(day)]?.sumOf { it.seconds } ?: 0 }
                val max = totals.maxOrNull()?.coerceAtLeast(8 * 3600) ?: (8 * 3600L)
                Row(Modifier.fillMaxWidth().height(150.dp).padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                    totals.forEachIndexed { i, value ->
                        val date = month.atDay(i + 1)
                        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp)).clickable { selectedDay = date }.semantics { contentDescription = "${i + 1}.: ${TimeMath.clock(value)} Stunden" }, contentAlignment = Alignment.BottomCenter) {
                            Box(Modifier.fillMaxWidth().fillMaxHeight((value.toFloat() / max).coerceAtLeast(0.025f)).background(if (selectedDay == date) MaterialTheme.colorScheme.tertiary else if (value > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(6.dp)))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("1", style = MaterialTheme.typography.labelSmall); Text("${month.lengthOfMonth()}", style = MaterialTheme.typography.labelSmall) }
                selectedDay?.let { date -> Text("${date.format(DateTimeFormatter.ofPattern("d. MMMM", de))}: ${TimeMath.clock(days[date]?.sumOf { it.seconds } ?: 0)} h", Modifier.padding(top = 12.dp), fontWeight = FontWeight.SemiBold) }
            }
            item { OutlinedButton(onClick = { exportContents = TimeMath.csv(entries, month, zone, now); export.launch("Zeitfluss-$month.csv") }, modifier = Modifier.fillMaxWidth(), enabled = slices.isNotEmpty()) { Text("Monat als CSV exportieren") } }
        } else {
            item { Row(verticalAlignment = Alignment.CenterVertically) { Text("${TimeMath.clock(slices.sumOf { it.seconds })} h gesamt", Modifier.weight(1f), fontWeight = FontWeight.SemiBold); TextButton(onClick = onAdd) { Text("+ Eintragen") } } }
            days.forEach { (date, daySlices) ->
                item(key = date.toString()) { Text("${date.format(DateTimeFormatter.ofPattern("EEE, d. MMMM", de))} · ${TimeMath.clock(daySlices.sumOf { it.seconds })} h", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp)) }
                items(daySlices.sortedByDescending { it.start }, key = { "${date}-${it.entry.id}" }) { EntryRow(it, zone, onEdit) }
            }
        }
        if (slices.isEmpty()) item { EmptyCard("Keine Einträge") }
        if (slices.any { it.entry.end == null }) item { Text("Laufende Zeiten sind bis jetzt enthalten. Der Export ist eine Momentaufnahme.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }
    }
}

@Composable private fun EntryEditor(entry: Interval?, entries: List<Interval>, now: Instant, zone: ZoneId, busy: Boolean, onDismiss: () -> Unit, onSave: (Interval) -> Unit, onDelete: () -> Unit) {
    val startInitial = (entry?.start ?: now.minusSeconds(3600)).atZone(zone)
    val endInitial = (entry?.end ?: now).atZone(zone)
    var startDate by rememberSaveable { mutableStateOf(startInitial.toLocalDate().toString()) }
    var startTime by rememberSaveable { mutableStateOf(startInitial.format(timeFormat)) }
    var endDate by rememberSaveable { mutableStateOf(endInitial.toLocalDate().toString()) }
    var endTime by rememberSaveable { mutableStateOf(endInitial.format(timeFormat)) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val active = entry != null && entry.end == null
    fun parse(date: String, time: String, original: Instant?): Instant {
        val local = LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(time, DateTimeFormatter.ofPattern("HH:mm").withResolverStyle(ResolverStyle.STRICT)))
        val offsets = zone.rules.getValidOffsets(local)
        require(offsets.isNotEmpty()) { "Diese Uhrzeit existiert wegen der Zeitumstellung nicht." }
        if (original != null && original.atZone(zone).toLocalDateTime().withSecond(0).withNano(0) == local) return original
        val offset = original?.atZone(zone)?.offset?.takeIf { it in offsets } ?: offsets.first()
        return local.toInstant(offset)
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (entry == null) "Zeit nachtragen" else "Zeit korrigieren") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Start", style = MaterialTheme.typography.labelLarge)
            OutlinedTextField(startDate, { startDate = it }, label = { Text("Datum · JJJJ-MM-TT") }, singleLine = true, enabled = !busy)
            OutlinedTextField(startTime, { startTime = it }, label = { Text("Uhrzeit · HH:mm") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
            if (!active) {
                Text("Ende", style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(endDate, { endDate = it }, label = { Text("Datum · JJJJ-MM-TT") }, singleLine = true, enabled = !busy)
                OutlinedTextField(endTime, { endTime = it }, label = { Text("Uhrzeit · HH:mm") }, singleLine = true, enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
            } else Text("Läuft", style = MaterialTheme.typography.bodySmall)
            Text("Zeitzone: $zone", style = MaterialTheme.typography.labelSmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (entry != null) TextButton(onClick = { confirmDelete = true }, enabled = !busy) { Text("Eintrag löschen", color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        TextButton(enabled = !busy, onClick = {
            try {
                val candidate = Interval(entry?.id ?: UUID.randomUUID().toString(), entry?.projectId ?: "default", parse(startDate, startTime, entry?.start), if (active) null else parse(endDate, endTime, entry?.end))
                TimeMath.validate(candidate, entries, Instant.now())
                error = null; onSave(candidate)
            } catch (e: java.time.DateTimeException) { error = "Bitte Datum und Uhrzeit im angegebenen Format eingeben." }
            catch (e: IllegalArgumentException) { error = e.message }
        }) { Text(if (busy) "Speichert …" else "Speichern") }
    }, dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Abbrechen") } })
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Eintrag löschen?") }, text = { Text("Dieser Zeitraum wird dauerhaft entfernt.") }, confirmButton = { TextButton(onClick = onDelete, enabled = !busy) { Text("Löschen") } }, dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Behalten") } })
}

@Composable private fun Mark(kind: String, modifier: Modifier = Modifier) {
    val color = LocalContentColor.current
    Canvas(modifier.size(24.dp)) {
        val w = size.width; val h = size.height
        when (kind) {
            "settings" -> {
                drawCircle(color, radius = w * .28f, style = Stroke(2.dp.toPx()))
                drawCircle(color, radius = w * .09f, style = Stroke(2.dp.toPx()))
                repeat(8) { i ->
                    val angle = i * kotlin.math.PI / 4
                    val x = kotlin.math.cos(angle).toFloat(); val y = kotlin.math.sin(angle).toFloat()
                    drawLine(color, androidx.compose.ui.geometry.Offset(w * (.5f + .28f * x), h * (.5f + .28f * y)), androidx.compose.ui.geometry.Offset(w * (.5f + .43f * x), h * (.5f + .43f * y)), strokeWidth = 3.dp.toPx())
                }
            }
            "play" -> drawPath(Path().apply { moveTo(w * .28f, h * .15f); lineTo(w * .85f, h * .5f); lineTo(w * .28f, h * .85f); close() }, color)
            "stop" -> drawRoundRect(color, topLeft = androidx.compose.ui.geometry.Offset(w * .2f, h * .2f), size = androidx.compose.ui.geometry.Size(w * .6f, h * .6f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            "chart" -> { listOf(.45f, .8f, .6f).forEachIndexed { i, v -> drawRoundRect(color, topLeft = androidx.compose.ui.geometry.Offset(w * (.12f + .29f * i), h * (1 - v)), size = androidx.compose.ui.geometry.Size(w * .19f, h * v), cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())) } }
            "check" -> drawPath(Path().apply { moveTo(w * .2f, h * .5f); lineTo(w * .43f, h * .73f); lineTo(w * .82f, h * .27f) }, color, style = Stroke(2.dp.toPx()))
            else -> { drawCircle(color, radius = w * .4f, style = Stroke(2.dp.toPx())); drawPath(Path().apply { moveTo(w * .5f, h * .26f); lineTo(w * .5f, h * .5f); lineTo(w * .69f, h * .6f) }, color, style = Stroke(2.dp.toPx())) }
        }
    }
}
