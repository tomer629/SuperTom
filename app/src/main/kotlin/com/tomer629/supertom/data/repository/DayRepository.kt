package com.tomer629.supertom.data.repository

import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.scoring.*
import com.tomer629.supertom.heartrate.*
import java.time.LocalDate
import java.time.ZoneId

data class Cues(val strength: Int, val deskBreak: Int)

class DayRepository(private val db: SuperDatabase) {
    private val days = db.days()
    suspend fun log(entry: DeskBreakLogEntity) = days.save(entry)
    suspend fun cues(date: LocalDate): Cues? {
        val average = days.resting(date.minusDays(6).toString(), date.toString()) ?: return null
        val settings = requireNotNull(db.training().settings())
        val max = maxHr(settings.userAge, settings.highestObservedHr, settings.maxHrOverride)
        return Cues(targetHr(average, max, STRENGTH_REST), targetHr(average, max, DESK_BREAK))
    }

    suspend fun score(snapshot: DailyGarminSnapshotEntity, zone: ZoneId = ZoneId.systemDefault()) = db.write {
        val date = LocalDate.parse(snapshot.dateIso)
        fun start(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val settings = requireNotNull(db.training().settings())
        val profile = db.training().season(settings.activeSeasonProfileId)
        val from = start(date)
        val until = start(date.plusDays(1))
        // Include the incoming resting HR in the seven-day average on the first sync.
        days.save(snapshot)
        val resting = days.resting(date.minusDays(6).toString(), snapshot.dateIso)
        val max = maxHr(settings.userAge, settings.highestObservedHr, settings.maxHrOverride)
        val liveBonus = dailyHrCardioBonus(days.cardioPeaks(snapshot.dateIso, from, until).map {
            hrCardioBonusFromAverage(it, resting, max)
        })
        val result = dayRating(snapshot.readinessScoreNormalized, days.completed(snapshot.dateIso),
            profile.dailyDeskBreakTarget, days.best(from, until),
            snapshot.isRestDay, snapshot.restDayTargetMet, snapshot.steps, profile.dailyStepFloor,
            snapshot.intensityMinutes, liveBonus)
        days.save(snapshot.copy(dayScore = result.score, compA = result.a, compB = result.b,
            compC = result.c, compD = result.d))
        result
    }
}
