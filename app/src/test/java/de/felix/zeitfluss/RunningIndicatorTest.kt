package de.felix.zeitfluss

import android.app.Application
import android.app.Notification
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import android.widget.Chronometer
import android.widget.FrameLayout

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RunningIndicatorTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val entry = Interval("current", "default", Instant.parse("2026-11-17T08:30:00Z"), null)
    private val now = Instant.parse("2026-11-17T12:00:00Z")
    private val counter get() = TimeMath.dailyCounter(listOf(entry), ZoneId.of("UTC"), now)

    @Test fun systemChronometerUsesTheSavedStartAndSurvivesTheAppProcess() {
        val notification = RunningIndicator.build(context, entry, counter)
        assertEquals(entry.start.toEpochMilli(), notification.`when`)
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(Notification.VISIBILITY_PUBLIC, notification.visibility)
    }

    @Test fun requestsNativeLiveUpdateWithoutCustomViewsOrColorization() {
        val notification = RunningIndicator.build(context, entry, counter)
        assertTrue(notification.extras.getBoolean(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING))
        assertFalse(notification.extras.getBoolean(Notification.EXTRA_COLORIZED))
        assertNull(notification.contentView)
        assertEquals("Heute gearbeitet", notification.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test fun stopActionTargetsTheRecordedEntry() {
        val notification = RunningIndicator.build(context, entry, counter)
        val action = notification.actions.single()
        val intent = org.robolectric.Shadows.shadowOf(action.actionIntent).savedIntent
        assertEquals("Stoppen", action.title)
        assertEquals(TimeWidget.STOP, intent.action)
        assertEquals(entry.id, intent.getStringExtra(RunningIndicator.ENTRY_ID))
    }

    @Test fun lockScreenAndWidgetUseTheSameDailyTotalIncludingEarlierWork() {
        val previous = Interval("previous", "default", Instant.parse("2026-11-17T06:00:00.123Z"), Instant.parse("2026-11-17T08:00:00.456Z"))
        val daily = TimeMath.dailyCounter(listOf(previous, entry), ZoneId.of("UTC"), now)
        val notification = RunningIndicator.build(context, entry, daily)
        val elapsedNow = 25_000_000L
        val widgetBase = daily.elapsedRealtimeBase(now.toEpochMilli(), elapsedNow)
        val view = TimeWidget.render(context, daily.seconds, entry, 240, 240, widgetBase).apply(context, FrameLayout(context))
        val clock = view.findViewById<Chronometer>(R.id.widget_clock)
        assertEquals(19_800_333L, daily.elapsedMillis)
        assertEquals(now.toEpochMilli() - notification.`when`, elapsedNow - clock.base)
        assertEquals(entry.start.toEpochMilli() - 7_200_333L, notification.`when`)
    }
}
