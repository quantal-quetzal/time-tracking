package de.felix.zeitfluss

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.Instant

class BackupCodecTest {
    private val now = Instant.parse("2026-11-17T12:00:00Z")
    private val captured = now.minusSeconds(60).toEpochMilli()
    private val project = BackupProject("default", "Arbeit · Köln ☕")
    private val first = BackupEntry("one", "default", captured - 3_600_123, captured - 1_800_012)
    private val second = BackupEntry("two", "default", captured - 900_789, null)
    private fun document(entries: List<BackupEntry> = listOf(first, second)) = BackupDocument(BackupCodec.FORMAT, 1, captured, listOf(project), entries)
    private fun reject(document: BackupDocument) { assertThrows(IllegalArgumentException::class.java) { BackupCodec.validate(document, now) } }

    @Test fun roundTripPreservesIdsUnicodeMillisecondsAndActiveTimer() {
        val source = document()
        val restored = BackupCodec.decode(BackupCodec.encode(source, now), now)
        assertEquals(source, restored)
        assertNull(restored.entries.last().endAt)
        assertEquals(Instant.ofEpochMilli(first.startAt), Instant.ofEpochMilli(restored.entries.first().startAt))
    }

    @Test fun supportsMultipleProjects() {
        val source = document().copy(projects = listOf(project, BackupProject("extra", "Anderes Projekt")), entries = listOf(first, second.copy(projectId = "extra")))
        assertEquals(source, BackupCodec.read(ByteArrayInputStream(BackupCodec.encode(source, now)), now))
    }

    @Test fun emptyDatabaseIsAValidBackup() { BackupCodec.validate(document(emptyList()).copy(projects = emptyList()), now) }
    @Test fun acceptsUtf8Bom() { assertEquals(document(), BackupCodec.decode("\uFEFF".encodeToByteArray() + BackupCodec.encode(document(), now), now)) }
    @Test fun rejectsOtherApps() { reject(document().copy(format = "some.other.app")) }
    @Test fun rejectsUnknownVersions() { reject(document().copy(version = 2)) }
    @Test fun rejectsFutureCapture() { reject(document().copy(capturedAt = now.plusSeconds(1).toEpochMilli())) }
    @Test fun rejectsDuplicateProjects() { reject(document().copy(projects = listOf(project, project))) }
    @Test fun rejectsDuplicateEntryIds() { reject(document(listOf(first, first.copy(startAt = first.endAt!!, endAt = captured)))) }
    @Test fun rejectsMissingProjects() { reject(document().copy(projects = emptyList())) }
    @Test fun rejectsBlankProjectName() { reject(document().copy(projects = listOf(project.copy(name = " ")))) }
    @Test fun rejectsControlCharactersInIds() { reject(document(listOf(first.copy(id = "bad\u0000id")))) }
    @Test fun rejectsReversedIntervals() { reject(document(listOf(first.copy(endAt = first.startAt - 1)))) }
    @Test fun rejectsZeroLengthClosedIntervals() { reject(document(listOf(first.copy(endAt = first.startAt)))) }
    @Test fun rejectsIntervalsBeyondCapture() { reject(document(listOf(first.copy(endAt = captured + 1)))) }
    @Test fun preservesHistoricalTimesBeforeTheUnixEpoch() {
        val historical = document(listOf(first.copy(startAt = -3_600_123, endAt = -123)))
        assertEquals(historical, BackupCodec.decode(BackupCodec.encode(historical, now), now))
    }
    @Test fun rejectsOverlapsEvenAcrossProjects() {
        reject(document(listOf(first, second.copy(startAt = first.startAt + 1, projectId = "extra"))).copy(projects = listOf(project, BackupProject("extra", "Zwei"))))
    }
    @Test fun rejectsMultipleActiveEntries() { reject(document(listOf(first.copy(endAt = null), second))) }
    @Test fun allowsAdjacentEntriesRegardlessOfFileOrder() {
        BackupCodec.validate(document(listOf(second.copy(startAt = first.endAt!!), first)), now)
    }
    @Test fun activeTimerEndsAtCaptureOnRestore() {
        val restored = document().completedEntries()
        assertEquals(first, restored.first())
        assertEquals(captured, restored.last().endAt)
        assertEquals(second.startAt, restored.last().startAt)
    }
    @Test fun activeTimerAtCaptureIsNotRestoredAsAnInvalidZeroLengthEntry() {
        assertTrue(document(listOf(second.copy(startAt = captured))).completedEntries().isEmpty())
    }
    @Test fun rejectsBrokenJsonCsvAndMissingFields() {
        listOf("{", "Datum;Start;Ende", "{}", "null", "[]").forEach {
            assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(it.encodeToByteArray(), now) }
        }
    }
    @Test fun rejectsMalformedUtf8() {
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(byteArrayOf(0xc3.toByte(), 0x28), now) }
    }
    @Test fun rejectsOversizeInputBeforeParsing() {
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode(ByteArray(BackupCodec.MAX_BYTES + 1), now) }
    }
    @Test fun limitsStreamingProvidersWithoutTrustingMetadata() {
        var remaining = BackupCodec.MAX_BYTES + 8192
        val stream = object : InputStream() {
            override fun read() = if (remaining-- > 0) 32 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0) return -1
                val count = minOf(len, remaining)
                b.fill(32, off, off + count)
                remaining -= count
                return count
            }
        }
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.read(stream, now) }
    }
    @Test fun inputStreamErrorsAreNotConvertedIntoSuccessfulEmptyBackups() {
        val stream = object : InputStream() { override fun read(): Int = throw java.io.IOException("offline") }
        assertThrows(java.io.IOException::class.java) { BackupCodec.read(stream, now) }
    }
}
