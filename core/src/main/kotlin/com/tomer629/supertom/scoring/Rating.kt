package com.tomer629.supertom.scoring

import com.tomer629.supertom.model.*
import java.util.Locale
import kotlin.math.pow

const val CAP = 2.375
const val PERFECT = CAP * 4 / 6 * 100
const val VOLUME_MAX = PERFECT * 0.45
const val INTENSITY_MAX = PERFECT * 0.20
const val MOVEMENT_MAX = PERFECT * 0.20
const val RECOVERY_MAX = PERFECT * 0.15
const val VOLUME_SET_TARGET = 12.0
const val VOLUME_INTENSITY_MIN_TARGET = 35.0
private fun Double.bounded() = if (isFinite()) coerceIn(0.0, CAP) else 0.0
private fun Double.unit() = if (isFinite()) coerceIn(0.0, 1.0) else 0.0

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

data class DayScore(
    val volume: Double,
    val intensity: Double,
    val movement: Double,
    val recovery: Double,
    val bonus: Double = 0.0
) {
    val a get() = volume
    val b get() = intensity
    val c get() = movement
    val d get() = recovery
    val score get() = minOf(PERFECT, volume + intensity + movement + recovery + bonus)
    val display get() = String.format(Locale.US, "%.1f", score)
    val win get() = score >= 100.0
}

fun movementTier(name: String, mode: Mode): Double {
    val key = name.trim().lowercase(Locale.US)
    val isWallPushUp = "wall" in key && ("push up" in key || "push-up" in key || "pushup" in key)
    val mobility = listOf("chin tuck", "shoulder blade squeeze",
        "wall slide", "seated trunk turn", "band pullapart", "band pull-apart")
    if (isWallPushUp || mobility.any { it in key }) return 0.25
    val tier1 = listOf("pull up", "pull-up", "pullup", "chin up", "chin-up", "dip",
        "bulgarian split squat", "split squat", "kickstand rdl", "rdl", "deadlift", "barbell squat")
    if (tier1.any { it in key }) return 1.25
    val tier2 = listOf("bench press", "arnold press", "overhead press", "shoulder press",
        "row", "push up", "push-up", "pushup", "step jack")
    if (tier2.any { it in key }) return 1.0
    val tier3 = listOf("curl", "triceps", "tricep", "lateral raise", "face pull", "fallout",
        "squat", "lunge", "hip hinge", "calf raise", "knee drive")
    if (tier3.any { it in key }) return 0.75
    return if (mode != Mode.BODYWEIGHT_REPS) 0.75 else 0.25
}

fun setOutput(mode: Mode, weightLbs: Double?, reps: Int): Double {
    if (reps <= 0) return 0.0
    val load = weightLbs?.takeIf { it.isFinite() && it > 0.0 }
    return when (mode) {
        Mode.E1RM -> (load ?: 0.0) * (1.0 + reps / 30.0)
        Mode.TOTAL_EFFECTIVE_VOLUME -> (load ?: 1.0) * reps
        Mode.BODYWEIGHT_REPS -> reps.toDouble()
    }
}

fun relativeEffort(mode: Mode, weightLbs: Double?, reps: Int, rpe: Double?, baselineOutput: Double?): Double {
    if (reps <= 0) return 0.0
    if (rpe != null && rpe.isFinite()) {
        return when {
            rpe >= 9.0 -> 1.15
            rpe >= 7.5 -> 1.0
            rpe >= 6.0 -> 0.7
            else -> 0.4
        }
    }
    if (baselineOutput != null && baselineOutput.isFinite() && baselineOutput > 0.0) {
        return (setOutput(mode, weightLbs, reps) / baselineOutput).coerceIn(0.4, 1.15)
    }
    return 1.0
}

fun setEffortUnits(name: String, mode: Mode, weightLbs: Double?, reps: Int, rpe: Double?, baselineOutput: Double?): Double =
    if (reps <= 0) 0.0 else movementTier(name, mode) * relativeEffort(mode, weightLbs, reps, rpe, baselineOutput)

fun isHighEffortSet(mode: Mode, weightLbs: Double?, reps: Int, rpe: Double?, baselineOutput: Double?): Boolean {
    if (reps <= 0) return false
    if (rpe != null && rpe.isFinite()) return rpe >= 8.5
    if (baselineOutput != null && baselineOutput.isFinite() && baselineOutput > 0.0) {
        return setOutput(mode, weightLbs, reps) >= baselineOutput * 1.05
    }
    return false
}

fun dayRating(
    readiness: Double,
    completedBreaks: Int,
    breakTarget: Int,
    workout: Double?,
    restDay: Boolean,
    restMet: Boolean,
    steps: Int,
    stepFloor: Int,
    intensityMinutes: Int = 0,
    cardioHrBonus: Double = 0.0,
    setUnits: Double = 0.0,
    highEffortSets: Int = 0
): DayScore {
    require(breakTarget > 0 && stepFloor > 0)
    val safeUnits = if (setUnits.isFinite()) setUnits.coerceAtLeast(0.0) else 0.0
    val safeMinutes = intensityMinutes.coerceAtLeast(0)
    val safeSteps = steps.coerceAtLeast(0)
    val safeBreaks = completedBreaks.coerceAtLeast(0)
    val safeHr = if (cardioHrBonus.isFinite()) cardioHrBonus.coerceAtLeast(0.0) else 0.0
    val baseVolume = (safeUnits / VOLUME_SET_TARGET + safeMinutes / VOLUME_INTENSITY_MIN_TARGET).unit()
    val volumeRatio = if (restDay && restMet) maxOf(baseVolume, 0.55) else baseVolume
    val workoutQuality = workout?.takeIf { it.isFinite() }?.let { ((it - 60.0) / 80.0).unit() } ?: 0.0
    val liveHrQuality = (safeHr / 6.0).unit()
    val garminStrain = ((safeMinutes - 10.0) / 30.0).unit()
    val setQuality = (highEffortSets.coerceAtLeast(0) * 0.10).coerceAtMost(0.50)
    val intensityRatio = maxOf(workoutQuality, liveHrQuality, garminStrain, setQuality)
    val breakRatio = (safeBreaks.toDouble() / breakTarget).unit()
    val stepTarget = maxOf(stepFloor, 8000)
    val stepRatio = (safeSteps.toDouble() / stepTarget).unit()
    val overflow = (safeBreaks - breakTarget).coerceAtLeast(0)
    val overflowBoost = (overflow * 0.15).coerceAtMost(0.30)
    val movementRatio = (breakRatio * 0.70 + stepRatio * 0.30 + overflowBoost).unit()
    val recoveryRatio = (readiness.bounded() / CAP).unit()
    // Geometric sum of 3, 1.5, 0.75, ...
    val breakBonus = 6.0 * (1.0 - 0.5.pow(overflow))
    return DayScore(
        volume = volumeRatio * VOLUME_MAX,
        intensity = intensityRatio * INTENSITY_MAX,
        movement = movementRatio * MOVEMENT_MAX,
        recovery = recoveryRatio * RECOVERY_MAX,
        bonus = breakBonus
    )
}
