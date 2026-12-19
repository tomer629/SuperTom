package com.tomer629.supertom.data.repository

import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.model.SetType
import com.tomer629.supertom.scoring.*
import com.tomer629.supertom.heartrate.*
import java.time.LocalDate
import java.time.ZoneId

data class Cues(val strength: Int, val deskBreak: Int)

class DayRepository(private val db: SuperDatabase) {
    private val days = db.days()
    private val train = db.training()
    suspend fun log(entry: DeskBreakLogEntity) = days.save(entry)
    suspend fun cues(date: LocalDate): Cues? {
        val average = days.resting(date.minusDays(6).toString(), date.toString()) ?: return null
        val settings = requireNotNull(train.settings())
        val max = maxHr(settings.userAge, settings.highestObservedHr, settings.maxHrOverride)
        return Cues(targetHr(average, max, STRENGTH_REST), targetHr(average, max, DESK_BREAK))
    }

    internal suspend fun evaluate(snapshot: DailyGarminSnapshotEntity, zone: ZoneId = ZoneId.systemDefault()): DayScore {
        val date = LocalDate.parse(snapshot.dateIso)
        fun start(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val settings = requireNotNull(train.settings())
        val profile = train.season(settings.activeSeasonProfileId)
        val from = start(date)
        val until = start(date.plusDays(1))
        val resting = days.resting(date.minusDays(6).toString(), snapshot.dateIso)
        val max = maxHr(settings.userAge, settings.highestObservedHr, settings.maxHrOverride)
        val liveBonus = dailyHrCardioBonus(days.cardioPeaks(snapshot.dateIso, from, until).map {
            hrCardioBonusFromAverage(it, resting, max)
        })
        val workingSets = train.dayWorkingSets(from, until)
        val baselines = workingSets.map { it.exerciseId to it.mode }.distinct().associate { (exerciseId, mode) ->
            val prior = train.history(exerciseId, from, false)
                .groupBy { it.set.sessionId }.values
                .mapNotNull { rows ->
                    val outputs = rows.mapNotNull { row ->
                        val s = row.set
                        val reps = s.reps ?: return@mapNotNull null
                        if (!s.isCompleted || s.setType == SetType.WARMUP || reps <= 0) null
                        else setOutput(mode, s.weightLbs, reps)
                    }
                    outputs.takeIf { it.isNotEmpty() }?.average()
                }
                .take(4)
            exerciseId to prior.takeIf { it.isNotEmpty() }?.average()
        }
        val setUnits = workingSets.sumOf { row ->
            setEffortUnits(row.exerciseName, row.mode, row.weightLbs, row.reps ?: 0, row.rpe, baselines[row.exerciseId])
        } + days.notificationBreaks(snapshot.dateIso) * 0.25
        val highEffort = workingSets.count { row ->
            isHighEffortSet(row.mode, row.weightLbs, row.reps ?: 0, row.rpe, baselines[row.exerciseId])
        }
        return dayRating(
            readiness = snapshot.readinessScoreNormalized,
            completedBreaks = days.completed(snapshot.dateIso),
            breakTarget = profile.dailyDeskBreakTarget,
            workout = days.best(from, until),
            restDay = snapshot.isRestDay,
            restMet = snapshot.restDayTargetMet,
            steps = snapshot.steps,
            stepFloor = profile.dailyStepFloor,
            intensityMinutes = snapshot.intensityMinutes,
            cardioHrBonus = liveBonus,
            setUnits = setUnits,
            highEffortSets = highEffort
        )
    }

    suspend fun score(snapshot: DailyGarminSnapshotEntity, zone: ZoneId = ZoneId.systemDefault()) = db.write {
        // Include the incoming resting HR in the seven-day average on the first sync.
        days.save(snapshot)
        val result = evaluate(snapshot, zone)
        days.save(snapshot.copy(
            dayScore = result.score,
            compA = result.volume,
            compB = result.intensity,
            compC = result.movement,
            compD = result.recovery
        ))
        result
    }
}
