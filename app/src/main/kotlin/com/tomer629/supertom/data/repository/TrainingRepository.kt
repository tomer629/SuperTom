package com.tomer629.supertom.data.repository

import androidx.room3.immediateTransaction
import androidx.room3.useWriterConnection
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.*

internal suspend fun <T> SuperDatabase.write(block: suspend () -> T): T =
    useWriterConnection { it.immediateTransaction { block() } }

data class Preview(val slot: WorkoutTemplateExerciseEntity, val exercise: ExerciseEntity,
                   val rules: List<RepRule>, val reps: List<Int>)

class TrainingRepository(private val db: SuperDatabase) {
    private val dao = db.training()
    val settings = dao.watchSettings()
    suspend fun initialize() = db.write { dao.seed() }
    suspend fun configure(settings: AppSettingsEntity) = dao.save(settings)
    suspend fun customize(pref: SetPreference) {
        require(pref.setIndex >= 0)
        RepRule(pref.minReps ?: 1, pref.maxReps ?: Int.MAX_VALUE, pref.reps,
            pref.targetRpe ?: 8.0, pref.plannedLbs)
        dao.save(pref)
    }

    internal suspend fun history(id: Long, at: Long) =
        dao.history(id, at, false).groupBy { it.set.sessionId }.values.map { rows ->
            Performance(rows.first().started, rows.map { it.set.effort() })
        }

    suspend fun templates() = dao.templates(requireNotNull(dao.settings()).activeSeasonProfileId)

    suspend fun preview(template: Long, at: Long, swaps: Map<Int, Long> = emptyMap()): List<Preview> {
        val ramp = requireNotNull(dao.settings()).rampInTwoSetMode
        return dao.slots(template).map { slot ->
            val original = dao.exercise(slot.exerciseId)
            val exercise = swaps[slot.position]?.let { dao.exercise(it) } ?: original
            require(original == exercise ||
                original.swapGroupId != null && exercise.swapGroupId == original.swapGroupId)
            val prefs = dao.preferences(exercise.id).associateBy { it.setIndex }
            val history = history(exercise.id, at)
            val last = history.firstOrNull { it.work.isNotEmpty() }?.work.orEmpty()
            val rules = List(if (ramp) minOf(2, slot.setCount) else slot.setCount) { index ->
                val p = prefs[index]
                RepRule(p?.minReps ?: slot.minReps, p?.maxReps ?: slot.maxReps, p?.reps,
                    p?.targetRpe ?: slot.targetRpe, p?.plannedLbs ?: last.getOrNull(index)?.weightLbs?.takeIf { it > 0 })
            }
            Preview(slot, exercise, rules, suggestReps(exercise.scoringMode, rules, history))
        }
    }

    suspend fun start(template: Long, at: Long, tier: Tier, swaps: Map<Int, Long> = emptyMap()) = db.write {
        require(dao.active() == null) { "Finish the active workout first." }
        val selected = templates().single { it.id == template }
        val id = dao.add(WorkoutSessionEntity(templateId = template, seasonProfileId = selected.seasonProfileId,
            title = selected.name, startTimeEpochMs = at, readinessTierAtStart = tier))
        for (plan in preview(template, at, swaps)) {
            plan.reps.forEachIndexed { index, reps ->
                dao.add(PlannedSet(id, plan.slot.position, plan.exercise.id, index, reps,
                    plan.rules[index].plannedLbs, plan.exercise.scoringMode))
            }
        }
        id
    }

    /** Supply overrun beyond the countdown, excluding pauses unless specified separately. */
    suspend fun log(set: WorkoutSetEntity, pausedSeconds: Int = 0): Long = db.write {
        require(dao.session(set.sessionId).endTimeEpochMs == null)
        require(dao.targets(set.sessionId).any { it.exerciseId == set.exerciseId })
        val active = activeOverrun(set.restOverrunSeconds, pausedSeconds)
        require(dao.sets(set.sessionId).none { it.exerciseId == set.exerciseId &&
            it.setIndex == set.setIndex && it.id != set.id })
        dao.save(set.copy(restOverrunSeconds = active))
    }

    suspend fun finish(id: Long, end: Long, finisher: Boolean = false, rpe: Double? = null,
                       peakHr: Int? = null) = db.write {
        val session = dao.session(id)
        require(session.endTimeEpochMs == null && end >= session.startTimeEpochMs)
        val sets = dao.sets(id).groupBy { it.exerciseId }
        val lifts = dao.targets(id).groupBy { it.position }.values.map { targets ->
            val first = targets.first()
            Lift(first.mode, targets.map { it.reps }, sets[first.exerciseId].orEmpty().map { it.effort() },
                history(first.exerciseId, session.startTimeEpochMs))
        }
        val rating = workoutRating(session.startTimeEpochMs, lifts, finisher)
        dao.update(session.copy(endTimeEpochMs = end, finisherCompleted = finisher, sessionRpe = rpe, peakHr = peakHr,
            workoutRating = rating.score, compA = rating.a, compB = rating.b, compC = rating.c,
            compD = rating.d, pacingPenaltyTotal = rating.penalties, prCount = rating.prs,
            execution = rating.execution, outputRatio = rating.outputRatio))
        val profile = dao.season(requireNotNull(session.seasonProfileId))
        val slot = dao.templates(profile.id).single { it.id == session.templateId }.slot
        dao.save(profile.copy(nextRotationSlot = if (slot == "A") "B" else "A"))
        rating
    }
}
