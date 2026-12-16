package com.tomer629.supertom.importer.hevy

import com.tomer629.supertom.model.SetType
import org.apache.commons.csv.CSVFormat
import java.io.Reader
import java.io.UncheckedIOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

data class SessionKey(val title: String, val startMs: Long, val endMs: Long)
data class HevySet(
    val name: String, val index: Int, val type: SetType, val weight: Double?, val reps: Int?,
    val miles: Double?, val seconds: Int?, val rpe: Double?, val notes: String?, val superset: String?
)
data class ImportResult(
    val sessionsImported: Int, val setsImported: Int, val duplicatesSkipped: Int, val warnings: List<String>
)

interface ImportSink {
    /** Return null if title + start already exists. */
    suspend fun begin(key: SessionKey, description: String?): Long?
    suspend fun append(session: Long, set: HevySet)
}

private val date = DateTimeFormatter.ofPattern("d MMM uuuu, HH:mm", Locale.ENGLISH)
    .withResolverStyle(ResolverStyle.STRICT)

/** Caller owns the reader. Only session keys are retained, including for interleaved exports. */
suspend fun importHevy(input: Reader, sink: ImportSink, zone: ZoneId = ZoneId.systemDefault()): ImportResult {
    val reader = input.buffered()
    val warnings = mutableListOf<String>()
    val sessions = mutableMapOf<SessionKey, Long?>()
    var sets = 0
    fun result() = ImportResult(sessions.values.count { it != null }, sets,
        sessions.values.count { it == null }, warnings)
    val header = reader.readLine()?.removePrefix("\uFEFF").orEmpty()
    val sep = if ('\t' in header) '\t' else ','
    val columns = header.split(sep).map { it.trim().trim('"').lowercase(Locale.ROOT) }
    val required = listOf("title", "start_time", "end_time", "exercise_title", "set_index", "set_type")
    if (!columns.containsAll(required)) {
        warnings += "Missing columns: " + (required - columns).joinToString()
        return result()
    }
    val format = CSVFormat.DEFAULT.builder().setDelimiter(sep).setIgnoreSurroundingSpaces(true).get()
    val iterator = format.parse(reader).iterator()
    while (true) {
        val row = try {
            if (!iterator.hasNext()) break
            iterator.next()
        } catch (e: UncheckedIOException) {
            if (e.cause !is org.apache.commons.csv.CSVException) throw e
            warnings += "Malformed trailing record"
            break
        }
        fun field(name: String) = columns.indexOf(name).takeIf { it >= 0 }
            ?.let { row.get(it).trim().ifEmpty { null } }
        fun number(name: String) = field(name)?.let { requireNotNull(it.toDoubleOrNull()?.takeIf(Double::isFinite)) }
        fun integer(name: String) = field(name)?.let { requireNotNull(it.toIntOrNull()?.takeIf { n -> n >= 0 }) }
        fun time(name: String) = LocalDateTime.parse(requireNotNull(field(name)), date)
            .atZone(zone).toInstant().toEpochMilli()
        val parsed = try {
            require(row.size() == columns.size)
            val key = SessionKey(requireNotNull(field("title")), time("start_time"), time("end_time"))
            require(key.endMs >= key.startMs)
            key to HevySet(requireNotNull(field("exercise_title")), requireNotNull(integer("set_index")),
                SetType.valueOf(requireNotNull(field("set_type")).uppercase(Locale.ROOT)),
                number("weight_lbs"), integer("reps"), number("distance_miles"), integer("duration_seconds"),
                number("rpe"), field("exercise_notes"), field("superset_id"))
        } catch (e: Exception) {
            if (e !is IllegalArgumentException && e !is java.time.DateTimeException) throw e
            warnings += "Skipped malformed record ${row.recordNumber + 1}"
            continue
        }
        val (key, set) = parsed
        if (key !in sessions) sessions[key] = sink.begin(key, field("description"))
        val id = sessions[key] ?: continue
        sink.append(id, set)
        sets++
    }
    return result()
}
