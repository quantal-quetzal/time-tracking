package de.felix.zeitfluss

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class DailyCounterTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun entry(id: String, start: String, end: String? = null) = Interval(id, "default", Instant.parse(start), end?.let(Instant::parse))

    @Test fun runningCounterKeepsTheSameAnchorAsTimePasses() {
        val entries = listOf(entry("done", "2026-11-17T07:00:00.123Z", "2026-11-17T08:00:00.456Z"), entry("running", "2026-11-17T09:00:00.789Z"))
        val first = TimeMath.dailyCounter(entries, zone, Instant.parse("2026-11-17T10:00:00Z"))
        val later = TimeMath.dailyCounter(entries, zone, Instant.parse("2026-11-17T10:00:07.123Z"))
        assertEquals(first.base, later.base)
        assertEquals(first.elapsedMillis + 7123, later.elapsedMillis)
    }

    @Test fun millisecondsAreAddedBeforeRoundingSeconds() {
        val now = Instant.parse("2026-11-17T10:00:00.600Z")
        val entries = listOf(entry("done", "2026-11-17T08:00:00Z", "2026-11-17T08:00:00.600Z"), entry("running", "2026-11-17T10:00:00Z"))
        val daily = TimeMath.dailyCounter(entries, zone, now)
        assertEquals(1200L, daily.elapsedMillis)
        assertEquals(1L, daily.seconds)
        assertEquals(daily.seconds, TimeMath.total(entries, now.atZone(zone).toLocalDate(), zone, now))
    }

    @Test fun ongoingEntryAndEarlierDayResetAtLocalMidnight() {
        val entries = listOf(entry("done", "2026-11-17T18:00:00Z", "2026-11-17T19:00:00Z"), entry("running", "2026-11-17T22:00:00Z"))
        val before = TimeMath.dailyCounter(entries, zone, Instant.parse("2026-11-17T22:59:59.999Z"))
        val after = TimeMath.dailyCounter(entries, zone, Instant.parse("2026-11-17T23:00:00.500Z"))
        assertEquals(7_199_999L, before.elapsedMillis)
        assertEquals(500L, after.elapsedMillis)
        assertEquals(Instant.parse("2026-11-17T23:00:00Z"), after.base)
    }

    @Test fun springTimeChangeUsesTheRealLengthOfTheDay() {
        val entries = listOf(entry("running", "2026-03-28T23:00:00Z"))
        val daily = TimeMath.dailyCounter(entries, zone, Instant.parse("2026-03-29T21:59:59Z"))
        assertEquals((23 * 3600L - 1) * 1000, daily.elapsedMillis)
        assertEquals(entries.single().start, daily.base)
    }

    @Test fun elapsedProjectionRemainsCorrectWhenRenderingIsDelayed() {
        val now = Instant.parse("2026-11-17T10:00:00Z")
        val counter = TimeMath.dailyCounter(listOf(entry("running", "2026-11-17T09:00:00.123Z")), zone, now)
        assertEquals(3_600_123L, counter.elapsedRealtimeBase(now.toEpochMilli() + 57, 7_200_057L))
    }
}
