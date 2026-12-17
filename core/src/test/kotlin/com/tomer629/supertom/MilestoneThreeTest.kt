package com.tomer629.supertom

import com.tomer629.supertom.heartrate.*
import com.tomer629.supertom.voice.*
import com.tomer629.supertom.voice.VoiceCommand.*
import kotlin.test.*

class MilestoneThreeTest {
    @Test fun measurements() {
        assertEquals(180, parseHeartRate(byteArrayOf(16, -76, 12)))
        assertEquals(513, parseHeartRate(byteArrayOf(1, 1, 2)))
        for (invalid in listOf(byteArrayOf(), byteArrayOf(0), byteArrayOf(1, 80))) assertNull(parseHeartRate(invalid))
    }

    @Test fun watchdog() {
        assertFalse(stale(10999, 1000))
        assertTrue(stale(11000, 1000))
        assertFalse(stale(11000, 10900))
    }

    private fun ShotClockEngine.step(ms: Long, bpm: Int? = 120) = advance(ms, bpm, 120, 60)

    @Test fun threeContinuousSeconds() {
        val low = ShotClockEngine().complete().step(0).step(2999)
        assertEquals(Phase.RECOVERING, low.phase)
        assertEquals(Phase.SHOT_CLOCK, low.step(1).phase)
        val jitter = low.step(1, 121).step(100).step(2900)
        assertEquals(Phase.RECOVERING, jitter.phase)
        assertEquals(Phase.SHOT_CLOCK, jitter.step(100).phase)
    }

    @Test fun countdownAndPause() {
        val rest = ShotClockEngine().complete().step(59999, null)
        assertEquals(Phase.RECOVERING, rest.phase)
        val shot = rest.step(1, null)
        assertEquals(Phase.SHOT_CLOCK, shot.phase)
        assertFalse(shot.step(24999).warning)
        val amber = shot.step(25000)
        assertTrue(amber.warning)
        val paused = amber.copy(paused = true).step(100000)
        assertEquals(Phase.PAUSED, paused.phase)
        assertEquals(25, paused.seconds)
        val late = paused.copy(paused = false).step(5000)
        assertEquals(Phase.OVERRUN, late.phase)
        assertEquals(0, late.overrun)
        val lifting = late.step(61000).startSet().step(40000)
        assertEquals(Phase.LIFTING, lifting.phase)
        assertEquals(61, lifting.overrun)
        assertEquals(0, lifting.complete().overrun)
    }

    @Test fun voiceSets() {
        assertEquals(Log(10), VoiceCommandParser.parse("Done, 10 reps"))
        assertEquals(Log(12), VoiceCommandParser.parse("twelve reps"))
        assertEquals(Log(12,45.0), VoiceCommandParser.parse("45 pounds, 12 reps"))
        assertEquals(Log(12,45.0), VoiceCommandParser.parse("forty five for twelve"))
        assertEquals(Log(10, rpe = 8.0), VoiceCommandParser.parse("10 reps RPE 8"))
        assertEquals(Log(10,45.0,9.0), VoiceCommandParser.parse("45 for 10 at R P E nine"))
        assertEquals(Log(8,35.0,drop = true), VoiceCommandParser.parse("Dropset, 35 pounds, 8 reps"))
    }

    @Test fun controlsAndChatter() {
        listOf("pause","resume","next exercise","skip exercise","finisher done","finish workout")
            .forEachIndexed { i, words -> assertEquals(Control.entries[i], VoiceCommandParser.parse(words)) }
        for (words in listOf("45", "ten", "45 pounds 8", "sing for you", "next time", "we are done",
            "10 reps tonight", "0 reps", "10 reps rpe 11", "finish")) assertNull(VoiceCommandParser.parse(words))
    }
}
