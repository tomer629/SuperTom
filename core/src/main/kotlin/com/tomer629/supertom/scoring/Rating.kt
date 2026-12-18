package com.tomer629.supertom.scoring

import com.tomer629.supertom.model.*
import java.util.Locale
import kotlin.math.pow

const val CAP = 2.375
const val PERFECT = CAP * 4 / 6 * 100
private fun Double.bounded() = coerceIn(0.0, CAP)

/** Both durations start at the recovery cue. Only pauses after that cue count. */
fun activeOverrun(elapsedSeconds: Int, pausedSeconds: Int): Int {
    require(elapsedSeconds >= 0 && pausedSeconds >= 0)
    return (elapsedSeconds - pausedSeconds).coerceAtLeast(0)
}

fun computePasserRating(a: Double, b: Double, c: Double, d: Double) =
    (a.bounded() + b.bounded() + c.bounded() + d.bounded()) / 6 * 100

data class Rating(val a: Double, val b: Double, val c: Double, val d: Double, val penalties: Double = 0.0,
                  val prs: Int = 0, val execution: Double? = null, val outputRatio: Double? = null,
                  val bonus: Double = 0.0) {
    val score get() = minOf(PERFECT, computePasserRating(a, b, c, d) + bonus)
    val display get() = String.format(Locale.US, "%.1f", score)
    val win get() = score >= 100.0
}

private fun output(mode: Mode, work: List<Effort>): Double = when (mode) {
    Mode.E1RM -> work.maxOfOrNull { (it.weightLbs ?: 0.0) * (1 + it.reps!! / 30.0) } ?: 0.0
    Mode.TOTAL_EFFECTIVE_VOLUME -> work.filter { it.rpe == null || it.rpe >= 8.0 }
        .sumOf { (it.weightLbs?.takeIf { lbs -> lbs > 0 } ?: 1.0) * it.reps!! }
    Mode.BODYWEIGHT_REPS -> if (work.any { it.type == SetType.DROPSET })
        work.sumOf { it.reps!!.toDouble() } else work.maxOfOrNull { it.reps!!.toDouble() } ?: 0.0
}

private fun record(mode: Mode, work: List<Effort>, prior: List<List<Effort>>): Boolean {
    if (prior.isEmpty() || work.isEmpty()) return false
    val past = prior.flatten()
    if (output(mode, work) > prior.maxOf { output(mode, it) }) return true
    val bestWeight = past.maxOf { it.weightLbs ?: 0.0 }
    val bestReps = past.maxOf { it.reps!! }
    val recordLoad = past.filter { it.reps == bestReps }.maxOf { it.weightLbs ?: 0.0 }
    return work.any { set ->
        val weight = set.weightLbs ?: 0.0
        weight > bestWeight || (set.reps!! > bestReps && weight >= recordLoad)
    }
}

fun workoutRating(startMs: Long, lifts: List<Lift>, finisher: Boolean = false): Rating {
    require(lifts.isNotEmpty())
    var execution = 0.0
    var ratios = 0.0
    var records = if (finisher) 1 else 0
    var penalties = 0.0
    for (lift in lifts) {
        val work = lift.sets.filter { it.working }
        val prior = lift.history.filter { !it.imported && it.startMs < startMs && it.work.isNotEmpty() }
            .sortedByDescending { it.startMs }
        execution += minOf(1.0, work.sumOf { it.reps!! }.toDouble() / lift.targets.sum())
        val baseline = prior.take(4).map { output(lift.mode, it.work) }
        ratios += if (baseline.size < 2 || baseline.sum() == 0.0) 1.0
            else output(lift.mode, work) / baseline.average()
        val window = prior.takeWhile { startMs - it.startMs <= 28L * 86_400_000 }
        if (record(lift.mode, work, window.map { it.work })) records++
        if (work.isEmpty()) penalties += 0.50
        penalties += work.sumOf {
            when {
                it.overrunSeconds > 60 -> 0.30
                it.overrunSeconds >= 30 -> 0.15
                else -> 0.0
            }
        }
    }
    return Rating(
        ((execution / lifts.size - 0.50) * 4.75).bounded(),
        // Center the same linear scale at 1.00 to keep neutral output exactly 1.1875.
        (CAP / 2 + (ratios / lifts.size - 1.0) * 14.84375).bounded(),
        (records * 4.75 / lifts.size).bounded(),
        (CAP - penalties).bounded(), penalties, records - (if (finisher) 1 else 0),
        execution / lifts.size, ratios / lifts.size
    )
}

fun cardioIntensityBonus(intensityMinutes: Int): Double =
    if (intensityMinutes <= 0) 0.0 else 6.0 * (1.0 - 0.5.pow(intensityMinutes / 20.0))

fun hrCardioBonus(peakHr: Int?, restingHr: Int?, maxHr: Int?): Double =
    hrCardioBonusFromAverage(peakHr, restingHr?.toDouble(), maxHr)

fun hrCardioBonusFromAverage(peakHr: Int?, restingHr: Double?, maxHr: Int?): Double {
    if (peakHr == null || restingHr == null || maxHr == null || maxHr <= restingHr) return 0.0
    val hrr = (peakHr - restingHr) / (maxHr - restingHr)
    return when {
        hrr >= 0.75 -> 5.0
        hrr >= 0.60 -> 2.5
        else -> 0.0
    }
}

fun dailyHrCardioBonus(bonuses: List<Double>): Double =
    bonuses.filter { it > 0 }.sortedDescending()
        .foldIndexed(0.0) { index, total, bonus -> total + bonus * 0.5.pow(index) }
        .coerceAtMost(6.0)

fun dayRating(readiness: Double, completedBreaks: Int, breakTarget: Int, workout: Double?,
              restDay: Boolean, restMet: Boolean, steps: Int, stepFloor: Int,
              intensityMinutes: Int = 0, cardioHrBonus: Double = 0.0): Rating {
    require(breakTarget > 0 && stepFloor > 0)
    val overflow = (completedBreaks - breakTarget).coerceAtLeast(0)
    // Geometric sum of 3, 1.5, 0.75, ...
    val breakBonus = 6.0 * (1.0 - 0.5.pow(overflow))
    return Rating(
        readiness.bounded(), (completedBreaks * CAP / breakTarget).bounded(),
        when {
            !restDay -> ((workout ?: 0.0) / PERFECT * CAP).bounded()
            restMet -> CAP
            else -> 0.0
        },
        (steps * CAP / stepFloor).bounded(),
        bonus = breakBonus + maxOf(cardioIntensityBonus(intensityMinutes), cardioHrBonus)
    )
}
