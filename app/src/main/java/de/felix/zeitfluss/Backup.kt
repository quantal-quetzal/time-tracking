package de.felix.zeitfluss

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Instant

@Serializable
data class BackupProject(val id: String, val name: String)

@Serializable
data class BackupEntry(val id: String, val projectId: String, val startAt: Long, val endAt: Long?)

/** Portable data, rather than a copy of Room's SQLite/WAL files. Times are UTC epoch milliseconds. */
@Serializable
data class BackupDocument(
    val format: String,
    val version: Int,
    val capturedAt: Long,
    val projects: List<BackupProject>,
    val entries: List<BackupEntry>,
) {
    // A restored timer must never silently count the days since this backup was taken.
    // A timer started at the exact snapshot instant has no duration to restore.
    fun completedEntries(): List<BackupEntry> = entries.mapNotNull {
        if (it.endAt != null) it else if (it.startAt < capturedAt) it.copy(endAt = capturedAt) else null
    }
}

object BackupCodec {
    const val FORMAT = "de.felix.zeitfluss.backup"
    const val VERSION = 1
    const val MAX_BYTES = 10 * 1024 * 1024
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    fun encode(document: BackupDocument, now: Instant = Instant.now()): ByteArray {
        validate(document, now)
        val bytes = json.encodeToString(BackupDocument.serializer(), document).encodeToByteArray()
        require(bytes.size <= MAX_BYTES) { "Die Sicherung ist größer als 10 MiB." }
        return bytes
    }

    fun decode(bytes: ByteArray, now: Instant = Instant.now()): BackupDocument {
        require(bytes.size <= MAX_BYTES) { "Die Sicherung ist größer als 10 MiB." }
        val document = try {
            json.decodeFromString(BackupDocument.serializer(), bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF"))
        } catch (_: SerializationException) {
            throw IllegalArgumentException("Diese Datei ist kein lesbares Zeitfluss-Backup.")
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw IllegalArgumentException("Die Sicherung enthält ungültigen Text.")
        }
        validate(document, now)
        return document
    }

    /** Enforce the limit even when a cloud provider reports no size or an incorrect size. */
    fun read(input: InputStream, now: Instant = Instant.now()): BackupDocument {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            require(total <= MAX_BYTES) { "Die Sicherung ist größer als 10 MiB." }
            output.write(buffer, 0, read)
        }
        return decode(output.toByteArray(), now)
    }

    fun validate(document: BackupDocument, now: Instant = Instant.now()) {
        require(document.format == FORMAT) { "Diese Datei ist kein Zeitfluss-Backup." }
        require(document.version == VERSION) { "Diese Backup-Version wird nicht unterstützt. Bitte die App aktualisieren." }
        require(document.capturedAt in 0..now.toEpochMilli()) { "Der Sicherungszeitpunkt ist ungültig oder liegt in der Zukunft." }
        require(document.projects.size <= 1000 && document.entries.size <= 100_000) { "Die Sicherung enthält zu viele Datensätze." }
        fun validId(id: String) = id.isNotBlank() && id.length <= 128 && id.none { it.isISOControl() }
        require(document.projects.all { validId(it.id) && it.name.isNotBlank() && it.name.length <= 200 }) { "Die Sicherung enthält ungültige Projekte." }
        val projectIds = document.projects.map { it.id }.toSet()
        require(projectIds.size == document.projects.size) { "Die Sicherung enthält doppelte Projekte." }
        val entryIds = HashSet<String>()
        document.entries.forEach { entry ->
            require(validId(entry.id) && entryIds.add(entry.id)) { "Die Sicherung enthält ungültige oder doppelte Eintrag-IDs." }
            require(entry.projectId in projectIds) { "Ein Eintrag gehört zu einem fehlenden Projekt." }
            require(entry.startAt <= document.capturedAt) { "Die Sicherung enthält einen ungültigen Startzeitpunkt." }
            require(entry.endAt == null || (entry.endAt > entry.startAt && entry.endAt <= document.capturedAt)) { "Die Sicherung enthält einen ungültigen Endzeitpunkt." }
        }
        // Sort once: validation remains O(n log n) even for large histories.
        document.entries.sortedBy { it.startAt }.zipWithNext { previous, next ->
            require(previous.endAt != null && previous.endAt <= next.startAt) { "Die Sicherung enthält überlappende oder mehrere laufende Erfassungen." }
        }
    }
}
