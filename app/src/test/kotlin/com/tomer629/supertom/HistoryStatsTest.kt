package com.tomer629.supertom

import com.tomer629.supertom.data.local.WorkoutSessionEntity
import com.tomer629.supertom.data.local.WorkoutSetEntity
import com.tomer629.supertom.ui.*
import kotlin.test.*

class HistoryStatsTest {
    private val press = WorkoutSetEntity(sessionId = 1, exerciseId = 2, setIndex = 0,
        weightLbs = 35.0, reps = 12, rpe = 8.5)

    @Test fun volumeUsesSingleDumbbellAndCompletedSetsOnly() {
        assertEquals(420.0, listOf(press, press.copy(isCompleted = false),
            press.copy(weightLbs = null), press.copy(reps = null)).volumeLbs())
        assertEquals("6,420 lb", 6420.0.volumeLabel())
        assertNull(0.0.volumeLabel())
    }

    @Test fun durationExcludesPauses() {
        val session = WorkoutSessionEntity(title = "Press", startTimeEpochMs = 1000)
        assertNull(session.activeDuration())
        assertEquals("<1m", session.copy(endTimeEpochMs = 60999).activeDuration())
        assertEquals("25m", session.copy(endTimeEpochMs = 1621000, pauseTotal = 120000).activeDuration())
    }

    @Test fun splitUsesKnownGroupsOnly() {
        assertEquals(listOf(MuscleShare("Chest", 2.0 / 3), MuscleShare("Back", 1.0 / 3)),
            muscleSplit(listOf("Back", "Unknown", "Chest", " ", "Chest")))
        assertTrue(muscleSplit(listOf("unknown", "")).isEmpty())
    }

    @Test fun cleanWeightAndPlainRpe() {
        assertEquals("35 lb × 12", press.setLabel())
        assertEquals("12", press.copy(weightLbs = null).setLabel())
        assertEquals("8.5", press.rpe!!.cleanNumber())
        assertEquals("9", 9.0.cleanNumber())
    }
}
