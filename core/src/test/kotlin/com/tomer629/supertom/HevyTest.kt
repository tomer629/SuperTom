package com.tomer629.supertom

import com.tomer629.supertom.importer.hevy.*
import com.tomer629.supertom.model.SetType
import java.time.*
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class HevyTest : ImportSink {
    private val keys = mutableListOf<SessionKey>()
    private val sets = mutableListOf<Pair<Long, HevySet>>()
    private val header = "Title,start_time,end_time,description,exercise_title,superset_id,exercise_notes,set_index,set_type,weight_lbs,reps,distance_miles,duration_seconds,rpe"
    private val row = """A,"1 Oct 2026, 19:29","1 Oct 2026, 20:00",,Pull Up,,,0,WarmUp,,8,,,"""
    override suspend fun begin(key: SessionKey, description: String?): Long? {
        if (keys.any { it.title == key.title && it.startMs == key.startMs }) return null
        keys += key
        return keys.size.toLong()
    }
    override suspend fun append(session: Long, set: HevySet) { sets += session to set }
    private fun parse(vararg rows: String) = runBlocking {
        importHevy(rows.joinToString("\r\n").reader(), this@HevyTest, ZoneOffset.UTC)
    }

    @Test fun csvInterleavedAndQuoted() {
        val other = row.replaceFirst("A,", "B,").replace("WarmUp", "DropSet")
            .replace("Pull Up", "\"Press, Dumbbell\"").replace(",,8,,,", ",25,8,,,8.5")
        val result = parse(header, row, other, row.replace("WarmUp", "failure"))
        assertEquals(ImportResult(2, 3, 0, emptyList()), result)
        assertEquals(listOf(1L, 2L, 1L), sets.map { it.first })
        assertEquals(listOf(SetType.WARMUP, SetType.DROPSET, SetType.FAILURE), sets.map { it.second.type })
        assertEquals("Press, Dumbbell", sets[1].second.name)
        assertEquals(8.5, sets[1].second.rpe)
        assertEquals(Instant.parse("2026-10-01T19:29:00Z").toEpochMilli(), keys.first().startMs)
        assertEquals(2, parse(header, row, other, row).duplicatesSkipped)
    }

    @Test fun tsvBodyweight() {
        val tsv = row.replace(",", "\t").replace("2026\t", "2026,").replace("\"", "")
        val result = parse("\uFEFF" + header.replace(",", "\t"), tsv,
            tsv.replaceFirst("A", "B").replace("Pull Up", "Ring Dips"))
        assertEquals(2, result.sessionsImported)
        assertTrue(sets.all { it.second.weight == null && it.second.reps == 8 })
    }

    @Test fun badRows() {
        val result = parse(header, row.replace("WarmUp", "bad"), row, "truncated", "A,\"broken")
        assertEquals(1, result.setsImported)
        assertEquals(3, result.warnings.size)
        assertTrue(parse("not a header").warnings.isNotEmpty())
    }
}
