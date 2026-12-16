package com.tomer629.supertom

import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.*
import kotlin.test.*

class SmartRepsTest {
    private val rules = listOf(RepRule(6, 12), RepRule(5, 11))
    @Test fun individualSetRangesAndOverride() {
        assertEquals(listOf(9, 8), suggestReps(Mode.E1RM, rules, emptyList()))
        val custom = rules + RepRule(5, 10, override = 15)
        assertEquals(15, suggestReps(Mode.E1RM, custom, emptyList()).last())
    }

    @Test fun effortAndPosition() {
        val prior = Performance(3, listOf(Effort(0, 18, type = SetType.WARMUP),
            Effort(1, 10, rpe = 7.0), Effort(2, 9, rpe = 10.0)))
        assertEquals(listOf(11, 7), suggestReps(Mode.BODYWEIGHT_REPS, rules, listOf(prior)))
    }

    @Test fun changingLoads() {
        val history = listOf(Performance(1, listOf(Effort(0, 10, 80.0))))
        val rule = listOf(RepRule(2, 20, plannedLbs = 100.0))
        assertEquals(listOf(2), suggestReps(Mode.E1RM, rule, history))
        assertEquals(listOf(8), suggestReps(Mode.TOTAL_EFFECTIVE_VOLUME, rule, history))
        assertEquals(listOf(10), suggestReps(Mode.BODYWEIGHT_REPS, rule, history))
    }

    @Test fun recentMedianAndBounds() {
        val history = listOf(2, 8, 9, 11, 50, 2).mapIndexed { i, reps ->
            Performance(i.toLong(), listOf(Effort(1, reps)), imported = i == 5)
        }
        assertEquals(10, suggestReps(Mode.E1RM, rules, history).first())
        assertEquals(12, suggestReps(Mode.E1RM, rules, listOf(history[4])).first())
        assertFailsWith<IllegalArgumentException> { RepRule(9, 3) }
    }
}
