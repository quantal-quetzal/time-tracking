package de.felix.zeitfluss

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import java.time.Instant
import java.time.format.DateTimeFormatter

object RunningIndicator {
    const val CHANNEL = "running_time"
    const val ID = 20
    const val HIDE = "de.felix.zeitfluss.HIDE_INDICATOR"
    const val ENTRY_ID = "entryId"
    private val enabledKey = booleanPreferencesKey("running_indicator")
    private val askedKey = booleanPreferencesKey("notification_permission_asked")
    private val dismissedKey = stringPreferencesKey("dismissed_indicator_entry")
    private val mutex = Mutex()

    fun enabled(context: Context) = context.preferences.data.map { it[enabledKey] ?: true }
    fun allowed(context: Context) = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    suspend fun shouldRequest(context: Context): Boolean {
        val values = context.preferences.data.first()
        return Build.VERSION.SDK_INT >= 33 && !allowed(context) && (values[enabledKey] ?: true) && values[askedKey] != true
    }
    suspend fun markAsked(context: Context) { context.preferences.edit { it[askedKey] = true } }
    suspend fun setEnabled(context: Context, value: Boolean) {
        context.preferences.edit { it[enabledKey] = value; if (value) it.remove(dismissedKey) }
        sync(context)
    }
    suspend fun dismiss(context: Context, entryId: String) { context.preferences.edit { it[dismissedKey] = entryId } }

    suspend fun sync(context: Context) = mutex.withLock {
        val manager = context.getSystemService(NotificationManager::class.java)
        val settings = context.preferences.data.first()
        val entries = (context.applicationContext as ZeitflussApp).repository.snapshot()
        val active = entries.firstOrNull { it.end == null }
        if (active == null || settings[enabledKey] == false || settings[dismissedKey] == active.id || !allowed(context)) {
            manager.cancel(ID)
            return@withLock
        }
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Laufende Arbeitszeit", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        val counter = TimeMath.dailyCounter(entries, ZoneId.systemDefault(), Instant.now())
        manager.notify(ID, build(context, active, counter))
    }

    internal fun build(context: Context, active: Interval, counter: DailyCounter): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(context, 20, Intent(context, MainActivity::class.java), flags)
        val stop = PendingIntent.getBroadcast(context, 21, Intent(context, TimeWidget::class.java)
            .setAction(TimeWidget.STOP).putExtra(ENTRY_ID, active.id), flags)
        val hide = PendingIntent.getBroadcast(context, 22, Intent(context, TimeWidget::class.java)
            .setAction(HIDE).putExtra(ENTRY_ID, active.id), flags)
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_timer_notification)
            .setContentTitle("Heute gearbeitet")
            .setContentText("Seit ${active.start.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))}")
            .setWhen(counter.base.toEpochMilli())
            .setUsesChronometer(true)
            .setShowWhen(true)
            .setOngoing(true)
            .setRequestPromotedOngoing(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setColor(if (Build.VERSION.SDK_INT >= 31) context.getColor(android.R.color.system_accent1_600) else 0xFF6750A4.toInt())
            .setContentIntent(open)
            .setDeleteIntent(hide)
            .addAction(0, "Stoppen", stop)
            .build()
    }
}
