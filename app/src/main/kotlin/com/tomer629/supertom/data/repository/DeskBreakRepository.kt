package com.tomer629.supertom.data.repository

import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.*

suspend fun Dashboard.startDeskBreak(routine: Routine, now: Long) = db.write {
    require(train.active() == null && routine in DeskBreaks.all)
    val settings = requireNotNull(train.settings())
    val session = WorkoutSessionEntity(title = routine.title, startTimeEpochMs = now,
        seasonProfileId = settings.activeSeasonProfileId, deskMinutes = routine.minutes,
        readinessTierAtStart = snapshot(instantDate(now)).readinessTier)
    val id = train.add(session)
    routine.moves.forEachIndexed { index, move ->
        val existing = train.find(move.name)
        val mode = if (move.gear == Gear.NONE) Mode.BODYWEIGHT_REPS else Mode.TOTAL_EFFECTIVE_VOLUME
        val exercise = if (existing != null && !existing.needsReview) existing.id else {
            val row = ExerciseEntity(existing?.id ?: 0, move.name, move.muscle, move.gear.tag, mode)
            val saved = train.save(row)
            existing?.id ?: saved
        }
        val history = training.history(exercise, now)
        val previous = history.firstNotNullOfOrNull { it.work.firstOrNull() }
        val weight = previous?.weightLbs?.takeIf { it > 0 && move.gear != Gear.NONE }
        val rule = RepRule(move.reps / 2, move.reps + move.reps / 2, plannedLbs = weight)
        val reps = suggestReps(mode, listOf(rule), history).single()
        train.add(PlannedSet(id, index + 1, exercise, 0, reps, weight, mode))
    }
    id
}

suspend fun Dashboard.advanceDeskBreak(id: Long, position: Int, reps: Int?, pounds: Double? = null) = db.write {
    val session = train.session(id)
    require(session.deskMinutes != null && session.endTimeEpochMs == null && session.pausedAt == null)
    val current = plans(session).first { !it.complete }
    require(position == current.position)
    if (reps == null) train.skipMove(id, position)
    else {
        require(reps in 1..999 && (pounds == null || pounds > 0 && pounds.isFinite()))
        training.log(WorkoutSetEntity(sessionId = id, exerciseId = current.exercise.id,
            setIndex = 0, reps = reps, weightLbs = pounds))
    }
}

// Completing a break feeds Training Volume, Daily Movement, and lifting history.
suspend fun Dashboard.finishDeskBreak(id: Long, now: Long, peakHr: Int? = null) = db.write {
    val session = train.session(id)
    require(session.deskMinutes != null && session.endTimeEpochMs == null && train.sets(id).isNotEmpty())
    val date = instantDate(now)
    val before = refresh(date).score
    val finished = session.copy(
        endTimeEpochMs = now,
        peakHr = peakHr,
        pausedAt = null,
        pauseTotal = (session.pauseTotal ?: 0) + (session.pausedAt?.let { now - it } ?: 0)
    )
    train.update(finished)
    days.save(DeskBreakLogEntity(dateIso = date.toString(), timestampEpochMs = now,
        activityName = session.title, verifiedByGarmin = false, status = BreakStatus.COMPLETED, sessionId = id, peakHr = peakHr))
    val delta = refresh(date).score - before
    train.update(finished.copy(dayDelta = delta))
    delta
}
