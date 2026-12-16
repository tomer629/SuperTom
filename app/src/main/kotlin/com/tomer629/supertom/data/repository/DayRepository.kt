package com.tomer629.supertom.data.repository

import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.scoring.dayRating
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
        val profile = db.training().season(requireNotNull(db.training().settings()).activeSeasonProfileId)
        val result = dayRating(snapshot.readinessScoreNormalized, days.completed(snapshot.dateIso),
            profile.dailyDeskBreakTarget, days.best(start(date), start(date.plusDays(1))),
            snapshot.isRestDay, snapshot.restDayTargetMet, snapshot.steps, profile.dailyStepFloor)
        days.save(snapshot.copy(dayScore = result.score, compA = result.a, compB = result.b,
            compC = result.c, compD = result.d))
        result
    }
}
