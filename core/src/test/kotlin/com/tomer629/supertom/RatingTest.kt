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

    @Test fun movementAndEffortTiers() {
        assertEquals(1.25, movementTier("Pull Up", BODYWEIGHT_REPS))
        assertEquals(1.25, movementTier("Bulgarian Split Squat", E1RM))
        assertEquals(1.25, movementTier("Kickstand RDL (Dumbbell)", E1RM))
        assertEquals(1.0, movementTier("Bench Press (Dumbbell)", TOTAL_EFFECTIVE_VOLUME))
        assertEquals(1.0, movementTier("Push Up", BODYWEIGHT_REPS))
        assertEquals(0.75, movementTier("Cross Body Hammer Curl", TOTAL_EFFECTIVE_VOLUME))
        assertEquals(0.25, movementTier("Wall Push Up", BODYWEIGHT_REPS))
        assertEquals(0.25, movementTier("Wall Incline Push Up", BODYWEIGHT_REPS))
        assertEquals(0.25, movementTier("Chin Tuck", BODYWEIGHT_REPS))

        val pullUp = setEffortUnits("Pull Up", BODYWEIGHT_REPS, null, 10, 8.0, null)
        val workingBench = setEffortUnits("Bench Press (Dumbbell)", TOTAL_EFFECTIVE_VOLUME, 45.0, 10, 8.0, null)
        val easyBench = setEffortUnits("Bench Press (Dumbbell)", TOTAL_EFFECTIVE_VOLUME, 20.0, 10, null, 450.0)
        val mobility = setEffortUnits("Wall Push Up", BODYWEIGHT_REPS, null, 15, null, null)
        assertTrue(pullUp > workingBench)
        assertTrue(workingBench > easyBench)
        assertTrue(easyBench > mobility)
        assertEquals(1.25, pullUp, 1e-9)
        assertEquals(1.0, workingBench, 1e-9)
        assertEquals(200.0 / 450.0, easyBench, 1e-9)
        assertEquals(0.25, mobility, 1e-9)
        assertTrue(isHighEffortSet(BODYWEIGHT_REPS, null, 10, 8.5, 12.0))
        assertFalse(isHighEffortSet(BODYWEIGHT_REPS, null, 10, 7.0, 8.0))
        assertTrue(isHighEffortSet(BODYWEIGHT_REPS, null, 11, null, 10.0))
        assertFalse(isHighEffortSet(BODYWEIGHT_REPS, null, 10, null, 10.0))
    }

    @Test fun lazyDayVsEarnedDaysAndZeroStepMaxMovement() {
        // Lazy day: good sleep (2.0/2.375), 6k steps, 2 light breaks (1.0 set-units), 0 workout, 0 intensity min.
        val lazy = dayRating(2.0, 2, 4, null, false, false, 6000, 6000, 0, 0.0, setUnits = 1.0)
        assertTrue(lazy.score in 40.0..50.0, "Expected lazy day ~44-48, got ${lazy.score}")
        assertFalse(lazy.win)

        // Solid workout day: good sleep, 105-rated workout, 12 set-units, 2 breaks, 4k steps.
        val liftDay = dayRating(2.0, 2, 4, 105.0, false, false, 4000, 6000, 15, 0.0, setUnits = 12.0)
        assertTrue(liftDay.win && liftDay.score in 115.0..135.0, "Got ${liftDay.score}")

        // Pure 40-min cardio day: no lifting, 0 steps, 3 breaks, good sleep -> still a Daily Win.
        val cardioDay = dayRating(2.0, 3, 4, null, false, false, 0, 6000, 40, 5.0, setUnits = 0.0)
        assertTrue(cardioDay.win && cardioDay.score > 130.0, "Got ${cardioDay.score}")

        // Zero-step day can still max out Daily Movement via extra desk breaks (6/4 breaks).
        val zeroStepBreaks = dayRating(0.0, 6, 4, null, false, false, 0, 6000)
        assertEquals(MOVEMENT_MAX, zeroStepBreaks.movement, 1e-9)
    }

    @Test fun overflowHalvesAndDayStaysCapped() {
        fun day(count: Int) = dayRating(0.0, count, 4, null, false, false, 8000, 6000)
        assertEquals(MOVEMENT_MAX, day(4).movement, 1e-9)
        listOf(3.0, 1.5, 0.75).forEachIndexed { i, points ->
            assertEquals(points, day(5 + i).score - day(4 + i).score, 1e-10)
            assertEquals(MOVEMENT_MAX, day(5 + i).movement, 1e-9)
        }
        assertEquals(PERFECT, dayRating(CAP, 7, 4, PERFECT, false, false, 8000, 6000, 60, 6.0, 15.0, 5).score, 1e-9)
        assertEquals("158.3", dayRating(CAP, 6, 4, 140.0, false, false, 8000, 6000, 40, 6.0, 12.0).display)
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

    @Test fun cardioUsesStrongerQualitySourceAndGuardsNonFinite() {
        assertEquals(0.0, dailyHrCardioBonus(emptyList()))
        assertEquals(4.375, dailyHrCardioBonus(listOf(2.5, 0.0, 2.5, 2.5)))
        assertEquals(6.0, dailyHrCardioBonus(listOf(2.5, 5.0)))
        val liveStronger = dayRating(0.0, 0, 4, null, false, false, 0, 6000, 20, 5.0)
        assertEquals((5.0 / 6.0) * INTENSITY_MAX, liveStronger.intensity, 1e-9)
        val garminStronger = dayRating(0.0, 0, 4, null, false, false, 0, 6000, 40, 2.5)
        assertEquals(INTENSITY_MAX, garminStronger.intensity, 1e-9)
        val guarded = dayRating(Double.NaN, -2, 4, Double.POSITIVE_INFINITY, false, false, -50, 6000, -10, Double.NaN, Double.NaN, -3)
        assertEquals(0.0, guarded.score, 1e-9)
    }

    @Test fun restDayFloorAndSingleBreakDelta() {
        val rest = dayRating(2.0, 4, 4, null, true, true, 6000, 6000)
        assertTrue(rest.volume >= VOLUME_MAX * 0.55 - 1e-9)
        val oneBreak = dayRating(0.0, 1, 4, null, false, false, 0, 6000, setUnits = 0.25)
        assertTrue(oneBreak.score in 6.5..7.5, "Got ${oneBreak.score}")
    }
    @Test fun hr() {
        assertEquals(185, maxHr(null, null, null))
        assertEquals(180, maxHr(40, null, null))
        assertEquals(195, maxHr(40, 195, null))
        assertEquals(178, maxHr(40, 195, 178))
        assertEquals(120, targetHr(60.0, 180, STRENGTH_REST))
        assertEquals(108, targetHr(60.0, 180, DESK_BREAK))
    }
}
