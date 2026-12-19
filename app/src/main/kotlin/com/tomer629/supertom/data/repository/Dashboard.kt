package com.tomer629.supertom.data.repository

import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.CAP
import java.time.*
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

fun instantDate(time: Long): LocalDate = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
fun tier(value: Double) = when {
    value >= 2.0 -> Tier.GREEN
    value >= 1.2 -> Tier.YELLOW
    else -> Tier.RED
}

fun WorkoutSessionEntity.isFormalWorkout() =
    templateId != null && deskMinutes == null && !isHistoricalImport

fun WorkoutSessionEntity.isQuickSet() =
    templateId == null && deskMinutes == null && !isHistoricalImport

fun breakDue(now: ZonedDateTime, settings: AppSettingsEntity, day: DailyGarminSnapshotEntity,
             count: Int, target: Int, log: DeskBreakLogEntity?): Boolean {
    if (now.hour !in settings.workdayStartHour until settings.workdayEndHour || count >= target) return false
    val start = now.toLocalDate().atTime(settings.workdayStartHour, 0).atZone(now.zone).toInstant().toEpochMilli()
    val afterMovement = maxOf(start, day.lastMovementMs ?: 0) + 50 * 60_000L
    val afterLog = log?.let { it.timestampEpochMs + (if (it.status == BreakStatus.SNOOZED) 30 else 50) * 60_000L } ?: 0
    return now.toInstant().toEpochMilli() >= maxOf(afterMovement, afterLog)
}

data class BiometricBaselines(
    val sleepHours: Double?,
    val hrvMs: Double?,
    val bodyBattery: Double?,
    val stress: Double?,
    val restingHr: Double?
)

enum class DayActivity { NONE, ACTIVE, LIFT }

data class WeekDayDot(val dateIso: String, val label: String, val status: DayActivity, val isToday: Boolean)

data class WeeklyStats(
    val lifts: Int,
    val liftingFloor: Int,
    val intensityMinutes: Int,
    val intensityTarget: Int,
    val sets: Int,
    val prs: Int,
    val days: List<WeekDayDot>
)

data class TrendPoint(val dateIso: String, val label: String, val score: Double?, val isToday: Boolean)

data class ScoreTrend(
    val points: List<TrendPoint>,
    val average: Double?,
    val streak: Int
)

data class Today(
    val settings: AppSettingsEntity, val season: SeasonProfileEntity, val day: DailyGarminSnapshotEntity,
    val breaks: Int, val due: Boolean, val template: WorkoutTemplateEntity, val preview: List<Preview>,
    val recovery: Int, val lastSync: Long?,
    val baselines: BiometricBaselines = BiometricBaselines(null, null, null, null, null),
    val weekly: WeeklyStats = WeeklyStats(0, 3, 0, 150, 0, 0, emptyList()),
    val trend: ScoreTrend = ScoreTrend(emptyList(), null, 0),
    val templates: List<WorkoutTemplateEntity> = emptyList(),
    val previews: Map<String, List<Preview>> = emptyMap(),
    val exercises: List<ExerciseEntity> = emptyList()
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

    suspend fun refresh(date: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(),
                        transform: (DailyGarminSnapshotEntity) -> DailyGarminSnapshotEntity = { it }) = db.write {
        val next = transform(snapshot(date))
        require(next.readinessScoreNormalized in 0.0..CAP && next.steps >= 0)
        daily.score(next.copy(readinessTier = tier(next.readinessScoreNormalized)), zone)
    }

    suspend fun today(now: ZonedDateTime = ZonedDateTime.now()): Today {
        val date = now.toLocalDate()
        val zone = now.zone
        val existing = days.day(date.toString())
        if (existing == null) {
            refresh(date, zone)
        } else {
            val expected = daily.evaluate(existing, zone)
            val stale = existing.dayScore == null ||
                abs(existing.dayScore - expected.score) > 1e-6 ||
                abs((existing.compA ?: -1.0) - expected.volume) > 1e-6 ||
                abs((existing.compB ?: -1.0) - expected.intensity) > 1e-6 ||
                abs((existing.compC ?: -1.0) - expected.movement) > 1e-6 ||
                abs((existing.compD ?: -1.0) - expected.recovery) > 1e-6
            if (stale) refresh(date, zone)
        }
        val day = snapshot(date)
        val settings = requireNotNull(train.settings())
        val season = train.season(settings.activeSeasonProfileId)
        val count = days.completed(day.dateIso)
        val templates = training.templates()
        val template = templates.single { it.slot == season.nextRotationSlot }
        val atMs = now.toInstant().toEpochMilli()
        val previews = templates.associate { it.slot to training.preview(it.id, atMs) }
        val due = breakDue(now, settings, day, count, season.dailyDeskBreakTarget, days.latest(day.dateIso))
        val cue = runCatching { daily.cues(date)?.strength }.getOrNull() ?: 120

        // 7-day biometric baselines strictly before today.
        val priorDays = days.range(date.minusDays(7).toString(), date.minusDays(1).toString())
        fun avg(values: List<Double>) = values.takeIf { it.isNotEmpty() }?.average()
        val baselines = BiometricBaselines(
            sleepHours = avg(priorDays.mapNotNull { it.sleepSeconds?.div(3600.0) }),
            hrvMs = avg(priorDays.mapNotNull { it.hrvMs?.toDouble() }),
            bodyBattery = avg(priorDays.mapNotNull { it.bodyBattery?.toDouble() }),
            stress = avg(priorDays.mapNotNull { it.stress?.toDouble() }),
            restingHr = avg(priorDays.mapNotNull { it.restingHr?.toDouble() })
        )

        // Calendar week (Mon..Sun) stats.
        val monday = date.with(DayOfWeek.MONDAY)
        val sunday = monday.plusDays(6)
        val weekStart = monday.atStartOfDay(zone).toInstant().toEpochMilli()
        val weekEnd = monday.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
        val weekSessions = train.completedInRange(weekStart, weekEnd)
        val weekDays = days.range(monday.toString(), sunday.toString()).associateBy { it.dateIso }
        val weekBreaks = days.breakDates(monday.toString(), sunday.toString()).toSet()
        val liftDates = weekSessions.filter { it.isFormalWorkout() && it.workoutRating != null }
            .map { Instant.ofEpochMilli(it.startTimeEpochMs).atZone(zone).toLocalDate().toString() }.toSet()
        val activeSessionDates = weekSessions.map { s ->
            val ts = if (s.deskMinutes != null) s.endTimeEpochMs ?: s.startTimeEpochMs else s.startTimeEpochMs
            Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().toString()
        }.toSet()
        val dots = (0L..6L).map { offset ->
            val d = monday.plusDays(offset)
            val iso = d.toString()
            val status = when {
                iso in liftDates -> DayActivity.LIFT
                iso in activeSessionDates || iso in weekBreaks || (weekDays[iso]?.intensityMinutes ?: 0) >= 15 -> DayActivity.ACTIVE
                else -> DayActivity.NONE
            }
            WeekDayDot(iso, d.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.US), status, d == date)
        }
        val weekly = WeeklyStats(
            lifts = weekSessions.count { it.isFormalWorkout() && it.workoutRating != null },
            liftingFloor = season.weeklyLiftingFloor,
            intensityMinutes = weekDays.values.sumOf { it.intensityMinutes.coerceAtLeast(0) },
            intensityTarget = 150,
            sets = train.workingSetCountInRange(weekStart, weekEnd),
            prs = weekSessions.filter { it.isFormalWorkout() }.sumOf { it.prCount ?: 0 },
            days = dots
        )

        // 7-day trend and full Daily Win streak without loading full historical entities.
        val trendDays = days.range(date.minusDays(6).toString(), date.toString()).associateBy { LocalDate.parse(it.dateIso) }
        val points = (6L downTo 0L).map { back ->
            val d = date.minusDays(back)
            TrendPoint(d.toString(), d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US).take(2),
                trendDays[d]?.dayScore, d == date)
        }
        val scored = points.mapNotNull { it.score }
        val winDates = days.winningDates(date.toString()).mapTo(HashSet()) { LocalDate.parse(it) }
        var cursor = if (date in winDates) date else date.minusDays(1)
        var streak = 0
        while (cursor in winDates) {
            streak++
            cursor = cursor.minusDays(1)
        }
        val trend = ScoreTrend(points, avg(scored), streak)

        return Today(
            settings = settings, season = season, day = day, breaks = count, due = due,
            template = template, preview = previews[template.slot].orEmpty(), recovery = cue,
            lastSync = days.lastSync(), baselines = baselines, weekly = weekly, trend = trend,
            templates = templates, previews = previews, exercises = train.allExercises()
        )
    }

    suspend fun logQuickSet(
        exerciseId: Long,
        reps: Int,
        weightLbs: Double? = null,
        rpe: Double? = null,
        now: Long = System.currentTimeMillis()
    ): Double = db.write {
        require(reps in 1..999) { "Reps must be between 1 and 999." }
        require(weightLbs == null || (weightLbs.isFinite() && weightLbs > 0.0)) { "Weight must be positive." }
        require(rpe == null || (rpe.isFinite() && rpe in 1.0..10.0)) { "RPE must be between 1 and 10." }
        val exercise = train.exercise(exerciseId)
        val settings = requireNotNull(train.settings())
        val title = "Quick Set: ${exercise.name}"
        var stamp = now
        while (train.existing(title, stamp) != null) stamp++
        val date = instantDate(stamp)
        val before = refresh(date).score
        val sessionId = train.add(WorkoutSessionEntity(
            templateId = null,
            seasonProfileId = settings.activeSeasonProfileId,
            title = title,
            startTimeEpochMs = stamp,
            endTimeEpochMs = stamp,
            isHistoricalImport = false,
            readinessTierAtStart = snapshot(date).readinessTier,
            deskMinutes = null
        ))
        train.save(WorkoutSetEntity(
            sessionId = sessionId,
            exerciseId = exercise.id,
            setIndex = 0,
            setType = SetType.NORMAL,
            weightLbs = weightLbs,
            reps = reps,
            rpe = rpe,
            isCompleted = true
        ))
        val after = refresh(date).score
        val delta = after - before
        train.update(train.session(sessionId).copy(dayDelta = delta))
        delta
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
