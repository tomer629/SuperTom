package com.tomer629.supertom.data.repository

import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.CAP
import java.time.*

fun instantDate(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
fun tier(value: Double) = when {
    value >= 2.0 -> Tier.GREEN
    value >= 1.2 -> Tier.YELLOW
    else -> Tier.RED
}

fun breakDue(now: ZonedDateTime, settings: AppSettingsEntity, day: DailyGarminSnapshotEntity,
             count: Int, target: Int, log: DeskBreakLogEntity?): Boolean {
    if (now.hour !in settings.workdayStartHour until settings.workdayEndHour || count >= target) return false
    val start = now.toLocalDate().atTime(settings.workdayStartHour, 0).atZone(now.zone).toInstant().toEpochMilli()
    val afterMovement = maxOf(start, day.lastMovementMs ?: 0) + 50 * 60_000L
    val afterLog = log?.let { it.timestampEpochMs + (if (it.status == BreakStatus.SNOOZED) 30 else 50) * 60_000L } ?: 0
    return now.toInstant().toEpochMilli() >= maxOf(afterMovement, afterLog)
}

data class Today(
    val settings: AppSettingsEntity, val season: SeasonProfileEntity, val day: DailyGarminSnapshotEntity,
    val breaks: Int, val due: Boolean, val template: WorkoutTemplateEntity, val preview: List<Preview>,
    val recovery: Int, val lastSync: Long?
)
data class ExercisePlan(val exercise: ExerciseEntity, val targets: List<PlannedSet>,
                        val sets: List<WorkoutSetEntity>, val group: String?) {
    val position get() = targets.first().position
    val skipped get() = targets.first().skipped == true
    val complete get() = skipped || targets.all { t -> sets.any { it.setIndex == t.setIndex && it.isCompleted } }
}

class Dashboard(val db: SuperDatabase) {
    val training = TrainingRepository(db)
    val train = db.training()
    val days = db.days()
    private val daily = DayRepository(db)

    suspend fun snapshot(date: LocalDate = LocalDate.now()) = days.day(date.toString())
        ?: DailyGarminSnapshotEntity(date.toString(), Tier.RED, 0.0, steps = 0, intensityMinutes = 0,
            isRestDay = false, restDayTargetMet = false)

    suspend fun refresh(date: LocalDate = LocalDate.now(),
                        transform: (DailyGarminSnapshotEntity) -> DailyGarminSnapshotEntity = { it }) = db.write {
        val next = transform(snapshot(date))
        require(next.readinessScoreNormalized in 0.0..CAP && next.steps >= 0)
        daily.score(next.copy(readinessTier = tier(next.readinessScoreNormalized)))
    }

    suspend fun today(now: ZonedDateTime = ZonedDateTime.now()): Today {
        val date = now.toLocalDate()
        if (days.day(date.toString()) == null) refresh(date)
        val day = snapshot(date)
        val settings = requireNotNull(train.settings())
        val season = train.season(settings.activeSeasonProfileId)
        val count = days.completed(day.dateIso)
        val template = training.templates().single { it.slot == season.nextRotationSlot }
        val due = breakDue(now, settings, day, count, season.dailyDeskBreakTarget, days.latest(day.dateIso))
        val cue = runCatching { daily.cues(date)?.strength }.getOrNull() ?: 120
        return Today(settings, season, day, count, due, template,
            training.preview(template.id, now.toInstant().toEpochMilli()), cue, days.lastSync())
    }

    suspend fun recordBreak(status: BreakStatus, time: Long, notificationTime: Long? = null) = db.write {
        val date = instantDate(time)
        val key = date.toString()
        val settings = requireNotNull(train.settings())
        val target = train.season(settings.activeSeasonProfileId).dailyDeskBreakTarget
        if ((status != BreakStatus.COMPLETED && days.completed(key) >= target) || (notificationTime != null &&
            (instantDate(notificationTime) != date || (days.latest(key)?.timestampEpochMs ?: 0) >= notificationTime))) {
            return@write 0.0
        }
        val before = refresh(date).score
        daily.log(DeskBreakLogEntity(dateIso = key, timestampEpochMs = time,
            activityName = "20 Band Pullaparts", verifiedByGarmin = false, status = status))
        refresh(date).score - before
    }

    suspend fun rotate() = db.write {
        val season = train.season(requireNotNull(train.settings()).activeSeasonProfileId)
        train.save(season.copy(nextRotationSlot = if (season.nextRotationSlot == "A") "B" else "A"))
    }

    suspend fun plans(session: WorkoutSessionEntity): List<ExercisePlan> {
        val groups = session.templateId?.let { train.slots(it).associateBy { s -> s.position } }.orEmpty()
        val sets = train.sets(session.id).groupBy { it.exerciseId }
        return train.targets(session.id).groupBy { it.position }.values.map { targets ->
            val first = targets.first()
            ExercisePlan(train.exercise(first.exerciseId), targets, sets[first.exerciseId].orEmpty(),
                groups[first.position]?.supersetGroupId)
        }
    }

    // Only untouched exercises may be replanned. Explicit changes replace the current snapshot.
    suspend fun change(id: Long, position: Int, count: Int? = null, swap: Long? = null,
                       skip: Boolean = false, pins: List<Int?>? = null) = db.write {
        val session = train.session(id)
        require(session.endTimeEpochMs == null)
        val old = plans(session).single { it.position == position }
        require(old.sets.isEmpty()) { "This exercise already has logged sets." }
        val desired = count ?: old.targets.size
        require(desired in 1..12)
        val exercise = swap?.let { train.exercise(it) } ?: old.exercise
        require(exercise.id == old.exercise.id ||
            exercise.swapGroupId != null && exercise.swapGroupId == old.exercise.swapGroupId)
        val template = requireNotNull(session.templateId)
        val slot = train.slots(template).single { it.position == position }
        if (count != null) train.save(slot.copy(setCount = count))
        if (pins != null) {
            val prefs = train.preferences(exercise.id).associateBy { it.setIndex }
            pins.forEachIndexed { index, reps ->
                training.customize((prefs[index] ?: SetPreference(exercise.id, index)).copy(reps = reps))
            }
        }
        val preview = training.preview(template, session.startTimeEpochMs, mapOf(position to exercise.id))
            .single { it.slot.position == position }
        train.clearTargets(id, position)
        repeat(desired) { index ->
            val prev = old.targets.getOrNull(index)
            val unchanged = swap == null && pins == null && prev != null
            val reps = if (unchanged) prev.reps else preview.reps.getOrNull(index) ?: preview.reps.last()
            train.add(PlannedSet(id, position, exercise.id, index, reps,
                if (unchanged) prev.plannedLbs else preview.rules.getOrNull(index)?.plannedLbs,
                exercise.scoringMode, skip))
        }
    }

    suspend fun finish(id: Long, end: Long, peakHr: Int? = null) = db.write {
        val session = train.session(id)
        val date = instantDate(session.startTimeEpochMs)
        val before = refresh(date).score
        training.finish(id, end, session.finisherCompleted, peakHr = peakHr)
        val after = refresh(date) { it.copy(isRestDay = false, restDayTargetMet = false) }.score
        train.update(train.session(id).copy(dayDelta = after - before))
    }

    suspend fun remove(session: WorkoutSessionEntity) = db.write {
        train.delete(session.id)
        if (!session.isHistoricalImport) {
            val scoredAt = if (session.deskMinutes != null) session.endTimeEpochMs else session.startTimeEpochMs
            scoredAt?.let { refresh(instantDate(it)) }
        }
    }
}
