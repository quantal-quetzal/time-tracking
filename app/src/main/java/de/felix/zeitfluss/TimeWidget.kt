package de.felix.zeitfluss

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import android.util.SizeF
import android.util.TypedValue
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter

class TimeWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        // Every broadcast produces a fresh snapshot, including reboot and clock changes.
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val repository = (context.applicationContext as ZeitflussApp).repository
                when (intent.action) {
                    START -> repository.setRunning(true)
                    STOP -> intent.getStringExtra(RunningIndicator.ENTRY_ID)?.let { repository.stopEntry(it) } ?: repository.setRunning(false)
                    RunningIndicator.HIDE -> intent.getStringExtra(RunningIndicator.ENTRY_ID)?.let { RunningIndicator.dismiss(context, it) }
                }
                refresh(context)
            } catch (_: Exception) {
                withContext(Dispatchers.Main) { Toast.makeText(context, "Zeitfluss konnte nicht aktualisiert werden. Bitte App öffnen.", Toast.LENGTH_LONG).show() }
            } finally { pending.finish() }
        }
    }
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = Unit
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = Unit

    companion object {
        private const val START = "de.felix.zeitfluss.START"
        const val STOP = "de.felix.zeitfluss.STOP"
        private const val MIDNIGHT = "de.felix.zeitfluss.MIDNIGHT"
        internal fun render(context: Context, seconds: Long, active: Interval?, width: Int, height: Int, base: Long = SystemClock.elapsedRealtime() - seconds * 1000): RemoteViews {
            val wide = width >= 200 && (width > height * 1.35f || height < 150)
            val small = !wide && minOf(width, height) < 155
            val layout = if (wide) R.layout.time_widget_wide else R.layout.time_widget
            // Give the new hierarchy an explicit identity so existing hosts replace the old clock view.
            val views = if (Build.VERSION.SDK_INT >= 31) RemoteViews(context.packageName, layout, R.id.widget_root)
                else RemoteViews(context.packageName, layout)
            val textSize = if (wide) ((width - 120) / 4.2f).coerceIn(18f, 44f) else (minOf(width, height) * .17f).coerceIn(18f, 46f)
            views.setTextViewText(R.id.widget_total, DateUtils.formatElapsedTime(seconds))
            views.setTextViewTextSize(R.id.widget_total, TypedValue.COMPLEX_UNIT_SP, textSize)
            views.setTextViewTextSize(R.id.widget_clock, TypedValue.COMPLEX_UNIT_SP, textSize)
            views.setChronometer(R.id.widget_clock, base, null, active != null)
            views.setViewVisibility(R.id.widget_clock, if (active != null) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_total, if (active == null) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_title, if (small) View.GONE else View.VISIBLE)
            val showStart = active != null && ((wide && height >= 140) || (!wide && minOf(width, height) >= 220))
            views.setViewVisibility(R.id.widget_status, if (showStart) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_start, View.GONE)
            if (active != null) views.setTextViewText(R.id.widget_status, "Seit ${active.start.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))}")
            val motion = Build.VERSION.SDK_INT >= 31 && active != null && Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
            views.setViewVisibility(R.id.widget_rotor, if (motion) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_shape, if (motion) View.GONE else View.VISIBLE)
            if (Build.VERSION.SDK_INT >= 31 && small) {
                views.setViewLayoutWidth(R.id.widget_action, 36f, TypedValue.COMPLEX_UNIT_DIP)
                views.setViewLayoutHeight(R.id.widget_action, 36f, TypedValue.COMPLEX_UNIT_DIP)
                views.setViewPadding(R.id.widget_action, 6, 6, 6, 6)
            }
            views.setImageViewResource(R.id.widget_action, if (active == null) R.drawable.widget_play else R.drawable.widget_stop)
            views.setContentDescription(R.id.widget_action, if (active == null) "Starten" else "Stoppen")
            views.setOnClickPendingIntent(R.id.widget_action, PendingIntent.getBroadcast(context, if (active == null) 1 else 2, Intent(context, TimeWidget::class.java).setAction(if (active == null) START else STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            return views
        }

        suspend fun refresh(context: Context) {
            RunningIndicator.sync(context)
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, TimeWidget::class.java))
            val alarm = context.getSystemService(AlarmManager::class.java)
            val midnightIntent = PendingIntent.getBroadcast(context, 900, Intent(context, TimeWidget::class.java).setAction(MIDNIGHT), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val entries = (context.applicationContext as ZeitflussApp).repository.snapshot()
            val active = entries.firstOrNull { it.end == null }
            if (ids.isEmpty() && active == null) { alarm.cancel(midnightIntent); return }
            val now = Instant.now()
            val zone = ZoneId.systemDefault()
            val today = now.atZone(zone).toLocalDate()
            val counter = TimeMath.dailyCounter(entries, zone, now)
            val seconds = counter.seconds
            val base = counter.elapsedRealtimeBase(System.currentTimeMillis(), SystemClock.elapsedRealtime())
            ids.forEach { id ->
                val options = manager.getAppWidgetOptions(id)
                @Suppress("DEPRECATION")
                val sizes = if (Build.VERSION.SDK_INT >= 31) options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES) else null
                val views = if (Build.VERSION.SDK_INT >= 31 && !sizes.isNullOrEmpty()) {
                    RemoteViews(sizes.take(16).associateWith { size -> render(context, seconds, active, size.width.toInt(), size.height.toInt(), base) })
                } else render(context, seconds, active,
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 180),
                    options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 180), base)
                manager.updateAppWidget(id, views)
            }
            // Inexact on purpose: no special alarm permission and no foreground service.
            // Android may defer the midnight repaint during Doze; persisted intervals remain exact.
            alarm.setWindow(AlarmManager.RTC_WAKEUP, today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), 10 * 60 * 1000L, midnightIntent)
        }
    }
}
