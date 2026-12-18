package com.tomer629.supertom

import com.tomer629.supertom.model.*
import com.tomer629.supertom.model.Mode.*
import com.tomer629.supertom.scoring.*
import com.tomer629.supertom.heartrate.*
import kotlin.test.*

class RatingTest {
    private fun past(reps: Int = 12, weight: Double = 100.0) =
        listOf(1L, 2L).map { Performance(it, listOf(Effort(0, reps, weight))) }

    private fun benchmark(weights: List<Double>, reps: Int = 12, overrun: Int = 0): Rating {
        val lifts = weights.mapIndexed { i, weight ->
            val set = Effort(0, reps, weight, overrunSeconds = if (i == 0) overrun else 0)
            Lift(TOTAL_EFFECTIVE_VOLUME, listOf(12), listOf(set), past(reps))
        }
        return workoutRating(3, lifts)
    }

    @Test fun maintenance() = assertEquals(99.0, benchmark(List(4) { 100.0 }).score, 0.1)
    @Test fun overrun() = assertEquals(96.5, benchmark(List(4) { 100.0 }, overrun = 45).score, 0.1)
    @Test fun overload() = assertEquals(125.0, benchmark(listOf(110.0, 100.0, 100.0, 100.0)).score, 0.2)
    @Test fun recovery() = assertEquals(71.8, benchmark(List(4) { 97.0 }, 9).score, 0.2)
    @Test fun perfect() = assertEquals("158.3", benchmark(List(4) { 108.0 }).display)
    @Test fun caps() {
        assertEquals(PERFECT, computePasserRating(10.0, 3.0, 4.0, 5.0))
        assertEquals(0.0, computePasserRating(-1.0, -1.0, -1.0, -1.0))
    }
    @Test fun clockEdges() {
        assertEquals(29, activeOverrun(80, 51))
        assertEquals(0, activeOverrun(5, 10))
        for ((time, penalty) in listOf(29 to 0.0, 30 to 0.15, 60 to 0.15, 61 to 0.30))
            assertEquals(penalty, benchmark(listOf(100.0), overrun = time).penalties)
    }

    @Test fun bestEpleySetWins() {
        val lift = Lift(E1RM, listOf(12), listOf(Effort(0, 15, 75.0), Effort(1, 5, 120.0)), past())
        val score = workoutRating(3, listOf(lift))
        assertEquals(1.1875, score.b, 1e-9)
        assertEquals(CAP, score.c)
    }

    @Test fun extraRepAtLighterWeightDoesNotSetARecordWithLowerOutput() {
        val lift = Lift(E1RM, listOf(12), listOf(Effort(0, 13, 75.0)), past())
        assertEquals(0.0, workoutRating(3, listOf(lift)).c)
    }

    @Test fun skippedCannotBePadded() {
        val lift = Lift(BODYWEIGHT_REPS, listOf(8), listOf(Effort(0, 16)))
        val score = workoutRating(3, listOf(lift, lift.copy(sets = listOf(
            Effort(0, 20, type = SetType.WARMUP), Effort(1, 20, completed = false)))))
        assertEquals(0.0, score.a)
        assertEquals(0.5, score.penalties)
        assertEquals(1.1875, score.b, 1e-9)
        assertEquals(0.0, score.c)
    }

    @Test fun coldStartAndImportedHistory() {
        val history = past().map { it.copy(imported = it.startMs == 1L) }
        val lift = Lift(E1RM, listOf(12), listOf(Effort(0, 12, 20.0)), history)
        assertEquals(1.1875, workoutRating(3, listOf(lift)).b)
    }

    @Test fun rollingFourAndExpiredRecord() {
        val lift = Lift(E1RM, listOf(12), listOf(Effort(0, 12, 110.0)),
            (1L..5L).map { Performance(it, listOf(Effort(0, 12, if (it == 1L) 500.0 else 100.0))) })
        val rating = workoutRating(30L * 86_400_000, listOf(lift))
        assertEquals(CAP, rating.b)
        assertEquals(0.0, rating.c)
        assertEquals(CAP, workoutRating(30L * 86_400_000, listOf(lift), true).c)
    }

    @Test fun resistanceFallback() {
        for (load in listOf(null, -1.0, 0.0, 1.0)) {
            val lift = Lift(TOTAL_EFFECTIVE_VOLUME, listOf(12), listOf(Effort(0, 12, load)), past(12, 1.0))
            assertEquals(1.1875, workoutRating(3, listOf(lift)).b)
        }
    }

    @Test fun dropsetsAndMixedRpe() {
        val sets = listOf(Effort(0, 20, 100.0, type = SetType.WARMUP), Effort(1, 10, 100.0, 8.0),
            Effort(2, 4, 50.0, type = SetType.DROPSET), Effort(3, 4, 50.0, 7.0))
        val lift = Lift(TOTAL_EFFECTIVE_VOLUME, listOf(18), sets, past())
        assertEquals(1.1875, workoutRating(3, listOf(lift)).b, 1e-9)
    }

    @Test fun bodyweightBestOrDropsetTotal() {
        val lift = Lift(BODYWEIGHT_REPS, listOf(12), listOf(Effort(0, 10), Effort(1, 2)), past())
        assertEquals(0.0, workoutRating(3, listOf(lift)).b)
        val drop = lift.copy(sets = listOf(Effort(0, 10), Effort(1, 2, type = SetType.DROPSET)))
        assertEquals(1.1875, workoutRating(3, listOf(drop)).b, 1e-9)
    }

    @Test fun overflowHalvesAndDayStaysCapped() {
        fun day(count: Int) = dayRating(0.0, count, 4, null, false, false, 0, 6000)
        assertEquals(CAP, day(4).b)
        listOf(3.0, 1.5, 0.75).forEachIndexed { i, points ->
            assertEquals(points, day(5 + i).score - day(4 + i).score, 1e-10)
            assertEquals(CAP, day(5 + i).b)
        }
        assertEquals(PERFECT, dayRating(CAP, 7, 4, PERFECT, false, false, 6000, 6000, 60, 6.0).score)
    }

    @Test fun intensityDiminishes() {
        assertEquals(0.0, cardioIntensityBonus(-1))
        assertEquals(listOf(0.0, 3.0, 4.5, 5.25), listOf(0, 20, 40, 60).map(::cardioIntensityBonus))
    }

    @Test fun reserveThresholds() {
        assertEquals(0.0, hrCardioBonus(119, 60, 160))
        assertEquals(2.5, hrCardioBonus(120, 60, 160))
        assertEquals(5.0, hrCardioBonus(135, 60, 160))
        assertEquals(0.0, hrCardioBonus(null, 60, 160))
        assertEquals(0.0, hrCardioBonus(135, null, 160))
        assertEquals(0.0, hrCardioBonus(135, 60, null))
        assertEquals(0.0, hrCardioBonus(135, 60, 60))
    }

    @Test fun cardioUsesStrongerSourceOnce() {
        assertEquals(0.0, dailyHrCardioBonus(emptyList()))
        assertEquals(4.375, dailyHrCardioBonus(listOf(2.5, 0.0, 2.5, 2.5)))
        assertEquals(6.0, dailyHrCardioBonus(listOf(2.5, 5.0)))
        fun score(minutes: Int) = dayRating(0.0, 0, 4, null, false, false, 0, 6000, minutes, 5.0).score
        assertEquals(5.0, score(20))
        assertEquals(5.25, score(60))
    }

    @Test fun perfectDay() = assertEquals("158.3", dayRating(CAP, 5, 4, PERFECT, false, false, 7000, 6000).display)
    @Test fun salvage() = assertEquals(105.5, dayRating(0.5, 4, 4, 72.0, false, false, 6000, 6000).score, 0.2)
    @Test fun deskBreak() = assertEquals(9.9, dayRating(0.0, 1, 4, null, true, false, 0, 6000).score, 0.1)
    @Test fun hr() {
        assertEquals(185, maxHr(null, null, null))
        assertEquals(180, maxHr(40, null, null))
        assertEquals(195, maxHr(40, 195, null))
        assertEquals(178, maxHr(40, 195, 178))
        assertEquals(120, targetHr(60.0, 180, STRENGTH_REST))
        assertEquals(108, targetHr(60.0, 180, DESK_BREAK))
    }
}
