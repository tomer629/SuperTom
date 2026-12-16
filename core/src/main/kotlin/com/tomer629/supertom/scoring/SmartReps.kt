package com.tomer629.supertom.scoring

import com.tomer629.supertom.model.*
import kotlin.math.roundToInt

/** Weights always use the same units as logged sets, pounds per single dumbbell. */
data class RepRule(
    val min: Int, val max: Int, val override: Int? = null,
    val targetRpe: Double = 8.0, val plannedLbs: Double? = null
) {
    init {
        require(min > 0 && max >= min && (override == null || override > 0))
        require(targetRpe in 1.0..10.0 && (plannedLbs == null || plannedLbs > 0))
    }
}

/** One rule per working set. History is matched by working-set position, ignoring warmups. */
fun suggestReps(mode: Mode, rules: List<RepRule>, history: List<Performance>): List<Int> {
    val recent = history.filterNot { it.imported }.sortedByDescending { it.startMs }
        .map { it.work }.filter { it.isNotEmpty() }.take(4)
    return rules.mapIndexed { index, rule ->
        rule.override ?: run {
            val samples = recent.mapNotNull { it.getOrNull(index) }
            val estimates = samples.map { set ->
                val reps = set.reps!!.toDouble()
                val load = rule.plannedLbs
                val weight = set.weightLbs ?: 0.0
                val adjusted = when {
                    load == null || weight <= 0 || mode == Mode.BODYWEIGHT_REPS -> reps
                    mode == Mode.E1RM -> (weight / load * (30 + reps)) - 30
                    else -> reps * weight / load
                }
                adjusted + (rule.targetRpe - (set.rpe ?: rule.targetRpe)).coerceIn(-2.0, 2.0)
            }.sorted()
            val n = estimates.size
            val estimate = if (n == 0) (rule.min + rule.max) / 2.0
                else (estimates[(n - 1) / 2] + estimates[n / 2]) / 2.0
            estimate.roundToInt().coerceIn(rule.min, rule.max)
        }
    }
}
