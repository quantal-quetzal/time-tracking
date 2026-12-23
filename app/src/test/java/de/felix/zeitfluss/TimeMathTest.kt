package de.felix.zeitfluss

import org.junit.Assert.*
import org.junit.Test
import java.time.*

class TimeMathTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun instant(local: String) = LocalDateTime.parse(local).atZone(zone).toInstant()
    private fun entry(start: String, end: String? = null, id: String = "a") = Interval(id, "default", instant(start), end?.let(::instant))
    @Test fun midnightSplitsWithoutDoubleCounting() {
        val e = entry("2026-11-16T23:00", "2026-11-17T02:00")
        val now = instant("2026-11-17T03:00")
        assertEquals(3600L, TimeMath.total(listOf(e), LocalDate.parse("2026-11-16"), zone, now))
        assertEquals(7200L, TimeMath.total(listOf(e), LocalDate.parse("2026-11-17"), zone, now))
    }
    @Test fun monthClipsBothBoundaries() {
        val entries = listOf(entry("2026-10-31T23:00", "2026-11-01T01:00"), entry("2026-11-30T23:00", "2026-12-01T01:00", "b"))
        val slices = TimeMath.slices(entries, LocalDate.parse("2026-11-01"), LocalDate.parse("2026-12-01"), zone, instant("2026-12-02T00:00"))
        assertEquals(7200L, slices.sumOf { it.seconds })
        assertEquals(2, slices.size)
    }
    @Test fun springDayIs23Hours() {
        val e = entry("2026-03-29T00:00", "2026-03-30T00:00")
        assertEquals(23 * 3600L, TimeMath.total(listOf(e), LocalDate.parse("2026-03-29"), zone, e.end!!))
    }
    @Test fun autumnDayIs25Hours() {
        val e = entry("2026-10-25T00:00", "2026-10-26T00:00")
        assertEquals(25 * 3600L, TimeMath.total(listOf(e), LocalDate.parse("2026-10-25"), zone, e.end!!))
    }
    @Test fun activeEntryUsesNowAndSurvivesLongSpans() {
        val e = entry("2026-11-15T10:00")
        assertEquals(12 * 3600L, TimeMath.total(listOf(e), LocalDate.parse("2026-11-17"), zone, instant("2026-11-17T12:00")))
    }
    @Test fun adjacentEntriesAreAllowed() {
        val first = entry("2026-11-17T08:00", "2026-11-17T09:00")
        TimeMath.validate(entry("2026-11-17T09:00", "2026-11-17T10:00", "b"), listOf(first), instant("2026-11-17T12:00"))
    }
    @Test(expected = IllegalArgumentException::class) fun overlappingEntriesAreRejected() {
        TimeMath.validate(entry("2026-11-17T08:30", "2026-11-17T10:00", "b"), listOf(entry("2026-11-17T08:00", "2026-11-17T09:00")), instant("2026-11-17T12:00"))
    }
    @Test(expected = IllegalArgumentException::class) fun secondActiveEntryIsRejected() {
        TimeMath.validate(entry("2026-11-17T10:00", id = "b"), listOf(entry("2026-11-17T08:00")), instant("2026-11-17T12:00"))
    }
    @Test(expected = IllegalArgumentException::class) fun endBeforeStartIsRejected() {
        TimeMath.validate(entry("2026-11-17T10:00", "2026-11-17T09:00"), emptyList(), instant("2026-11-17T12:00"))
    }
    @Test(expected = IllegalArgumentException::class) fun futureEndIsRejected() {
        TimeMath.validate(entry("2026-11-17T10:00", "2026-11-17T13:00"), emptyList(), instant("2026-11-17T12:00"))
    }
    @Test fun editingDoesNotConflictWithItself() {
        val e = entry("2026-11-17T08:00", "2026-11-17T09:00")
        TimeMath.validate(e, listOf(e), instant("2026-11-17T12:00"))
    }
    @Test fun csvUsesClippedIntervalsAndMarksRunningEntries() {
        val csv = TimeMath.csv(listOf(entry("2026-10-31T23:00")), YearMonth.of(2026, 11), zone, instant("2026-11-01T01:00"))
        assertTrue(csv.startsWith("\uFEFFDatum;"))
        assertTrue(csv.contains("2026-11-01T00:00+01:00"))
        assertTrue(csv.contains(";01:00:00;3600;laufend;a"))
        assertFalse(csv.contains("2026-10-31"))
    }
    @Test fun durationDoesNotWrapAt24Hours() { assertEquals("127:35", TimeMath.clock(127 * 3600L + 35 * 60)) }
}
