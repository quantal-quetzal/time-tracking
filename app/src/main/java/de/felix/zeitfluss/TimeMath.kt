package de.felix.zeitfluss

import java.time.*
import java.util.Locale

data class Interval(val id: String, val projectId: String, val start: Instant, val end: Instant?)
data class DaySlice(val entry: Interval, val date: LocalDate, val start: Instant, val end: Instant) {
    val seconds: Long get() = Duration.between(start, end).seconds.coerceAtLeast(0)
}
data class DailyCounter(val elapsedMillis: Long, val base: Instant) {
    val seconds: Long get() = elapsedMillis / 1000
    fun elapsedRealtimeBase(wallNowMillis: Long, elapsedNowMillis: Long): Long =
        elapsedNowMillis - (wallNowMillis - base.toEpochMilli())
}

object TimeMath {
    fun slices(entries: List<Interval>, from: LocalDate, until: LocalDate, zone: ZoneId, now: Instant): List<DaySlice> = buildList {
        val lower = from.atStartOfDay(zone).toInstant()
        val upper = until.atStartOfDay(zone).toInstant()
        entries.forEach { entry ->
            var cursor = maxOf(entry.start, lower)
            val end = minOf(entry.end ?: now, upper)
            while (cursor < end) {
                val date = cursor.atZone(zone).toLocalDate()
                val next = minOf(date.plusDays(1).atStartOfDay(zone).toInstant(), end)
                add(DaySlice(entry, date, cursor, next))
                cursor = next
            }
        }
    }
    fun dailyCounter(entries: List<Interval>, zone: ZoneId, now: Instant): DailyCounter {
        val day = now.atZone(zone).toLocalDate()
        val millis = slices(entries, day, day.plusDays(1), zone, now).sumOf { Duration.between(it.start, it.end).toMillis() }
        return DailyCounter(millis, now.minusMillis(millis))
    }
    fun total(entries: List<Interval>, day: LocalDate, zone: ZoneId, now: Instant) =
        slices(entries, day, day.plusDays(1), zone, now).sumOf { Duration.between(it.start, it.end).toMillis() } / 1000
    fun clock(seconds: Long, withSeconds: Boolean = false): String {
        val s = seconds.coerceAtLeast(0)
        return if (withSeconds) String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(Locale.ROOT, "%d:%02d", s / 3600, s / 60 % 60)
    }
    fun validate(candidate: Interval, entries: List<Interval>, now: Instant) {
        require(candidate.start <= now) { "Die Startzeit liegt in der Zukunft." }
        require(candidate.end == null || candidate.end > candidate.start) { "Das Ende muss nach dem Start liegen." }
        require(candidate.end == null || candidate.end <= now) { "Die Endzeit liegt in der Zukunft." }
        require(entries.none { other -> other.id != candidate.id && candidate.start < (other.end ?: Instant.MAX) && other.start < (candidate.end ?: Instant.MAX) }) {
            "Dieser Zeitraum überschneidet sich mit einem anderen Eintrag."
        }
    }
    fun csv(entries: List<Interval>, month: YearMonth, zone: ZoneId, now: Instant): String = buildString {
        append("\uFEFFDatum;Start;Ende;Dauer;Sekunden;Status;Eintrag-ID\r\n")
        slices(entries, month.atDay(1), month.plusMonths(1).atDay(1), zone, now)
            .sortedBy { it.start }.forEach { s ->
                append("${s.date};${s.start.atZone(zone).toOffsetDateTime()};${s.end.atZone(zone).toOffsetDateTime()};${clock(s.seconds, true)};${s.seconds};${if (s.entry.end == null) "laufend" else "beendet"};${s.entry.id}\r\n")
            }
    }
}
