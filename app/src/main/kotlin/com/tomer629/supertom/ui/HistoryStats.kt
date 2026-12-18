package com.tomer629.supertom.ui

import com.tomer629.supertom.data.local.WorkoutSessionEntity
import com.tomer629.supertom.data.local.WorkoutSetEntity
import java.text.NumberFormat
import java.util.Locale

internal fun WorkoutSessionEntity.activeDuration(): String? = endTimeEpochMs?.let {
    val minutes = (it - startTimeEpochMs - (pauseTotal ?: 0)) / 60_000
    if (minutes < 1) "<1m" else "${minutes}m"
}

internal fun List<WorkoutSetEntity>.volumeLbs() =
    sumOf { if (it.isCompleted) (it.weightLbs ?: 0.0) * (it.reps ?: 0) else 0.0 }

internal fun Double.cleanNumber(): String = NumberFormat.getNumberInstance(Locale.US).apply {
    maximumFractionDigits = 3
}.format(this)

internal fun Double.volumeLabel() = if (this == 0.0) null else "${cleanNumber()} lb"

internal fun WorkoutSetEntity.setLabel(): String =
    (weightLbs?.let { "${it.cleanNumber()} lb × " } ?: "") + (reps?.toString() ?: "—")

internal data class MuscleShare(val name: String, val fraction: Double)

internal fun muscleSplit(groups: List<String>): List<MuscleShare> {
    val known = groups.map { it.trim() }.filter { it.isNotEmpty() && !it.equals("Unknown", true) }
    return known.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        .map { MuscleShare(it.key, it.value.toDouble() / known.size) }
}
