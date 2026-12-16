package com.tomer629.supertom.model

enum class Mode { E1RM, TOTAL_EFFECTIVE_VOLUME, BODYWEIGHT_REPS }
enum class SetType { NORMAL, WARMUP, DROPSET, FAILURE }
enum class Tier { GREEN, YELLOW, RED }

data class Effort(
    val index: Int, val reps: Int?, val weightLbs: Double? = null, val rpe: Double? = null,
    val type: SetType = SetType.NORMAL, val completed: Boolean = true, val overrunSeconds: Int = 0
) {
    val working get() = completed && type != SetType.WARMUP && (reps ?: 0) > 0
}

data class Performance(
    val startMs: Long, val sets: List<Effort>, val imported: Boolean = false
) {
    val work get() = sets.filter { it.working }.sortedBy { it.index }
}

data class Lift(
    val mode: Mode, val targets: List<Int>, val sets: List<Effort>,
    val history: List<Performance> = emptyList()
) {
    init { require(targets.isNotEmpty() && targets.all { it > 0 }) }
}
