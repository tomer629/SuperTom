package com.tomer629.supertom

import android.content.Intent
import com.google.gson.JsonParser
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.sync.*
import java.io.StringWriter
import java.time.*
import kotlin.test.*
import kotlinx.coroutines.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DailyUseTest {
    private val app get() = RuntimeEnvironment.getApplication() as SuperApp
    private val home get() = app.home
    @BeforeTest fun prepare() = runBlocking { home.training.initialize() }

    @Test fun notificationDoneScoresOnceAndPersists() = runBlocking {
        val intent = Intent(app, BreakReceiver::class.java).setAction("COMPLETED")
            .putExtra("issued", System.currentTimeMillis()-1)
        BreakReceiver().onReceive(app, intent)
        val date = LocalDate.now().toString()
        withTimeout(5000) { while (home.days.completed(date) == 0) delay(20) }
        val expected = com.tomer629.supertom.scoring.dayRating(0.0, 1, 4, null, false, false, 0, 6000, setUnits = 0.25).score
        assertEquals(expected, home.days.day(date)!!.dayScore!!, 0.01)
        assertEquals(0.0, home.recordBreak(BreakStatus.COMPLETED, System.currentTimeMillis(), intent.getLongExtra("issued",0)))
        assertEquals(1, home.days.completed(date))
    }

    @Test fun deskBreakCountsOnceAndFeedsStrengthHistory() = runBlocking {
        val start = LocalDate.now().atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val routine = DeskBreaks.all.single { it.title == "Dumbbell Pair" }
        val id = home.startDeskBreak(routine, start)
        val session = home.train.session(id)
        assertEquals(90_000L, session.copy(pausedAt = start + 30000).deskRemaining(start + 50000))
        assertEquals(90_000L, session.copy(pauseTotal = 20000).deskRemaining(start + 50000))
        assertFailsWith<IllegalArgumentException> { home.finishDeskBreak(id, start) }
        home.advanceDeskBreak(id, 1, null)
        assertTrue(home.plans(session).first().skipped)
        home.advanceDeskBreak(id, 2, 14, 27.5)
        val expectedDelta = com.tomer629.supertom.scoring.dayRating(0.0, 1, 4, null, false, false, 0, 6000, setUnits = 1.0).score
        assertEquals(expectedDelta, home.finishDeskBreak(id, start + 120000), 0.05)
        assertFailsWith<IllegalArgumentException> { home.finishDeskBreak(id, start + 130000) }
        val today = home.today()
        assertEquals(1, today.breaks)
        assertEquals("A", today.template.slot)
        assertEquals(0, today.weekly.lifts)
        val press = home.training.preview(today.template.id, start + 200000).single { it.exercise.name.startsWith("Arnold") }
        assertEquals(14, press.reps.first())
        assertEquals(27.5, press.rules.first().plannedLbs)
        val result = home.train.completed().single()
        assertNull(result.workoutRating)
        home.remove(result)
        assertEquals(0, home.today().breaks)
        assertEquals(0.0, home.today().day.compA)
        assertEquals(0.0, home.today().day.compC)
    }

    @Test fun livePeakScoresOnceAndGarminUsesTheHigherQuality() = runBlocking {
        val date = LocalDate.now()
        val start = date.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val id = home.startDeskBreak(DeskBreaks.all.first { it.minutes == 1 }, start)
        home.advanceDeskBreak(id, 1, 20)
        val live = app.workout
        live.id = id
        live.simulate = true
        live.recordBleSample(200)
        assertNull(live.peakFor(id))
        live.simulate = false
        live.recordBleSample(160)
        live.recordBleSample(130)
        assertNull(live.peakFor(id + 1))
        home.finishDeskBreak(id, start + 60000, live.peakFor(id))
        live.end()
        assertEquals(160, home.train.session(id).peakHr)
        assertEquals(160, home.days.latest(date.toString())!!.peakHr)
        // Live HR peak gives 5/6 quality (~26.39 pts); 20 intensity min gives (20-10)/30 = 1/3 (~10.56 pts).
        val hrHigher = home.refresh(date) { it.copy(restingHr = 60, intensityMinutes = 20) }
        assertEquals((5.0 / 6.0) * com.tomer629.supertom.scoring.INTENSITY_MAX, hrHigher.intensity, 0.05)
        // 40 intensity min gives 1.0 quality (31.67 pts), outranking live HR 5/6.
        val garminHigher = home.refresh(date) { it.copy(intensityMinutes = 40) }
        assertEquals(com.tomer629.supertom.scoring.INTENSITY_MAX, garminHigher.intensity, 0.05)
    }

    @Test fun workoutPeakUsesUnroundedSevenDayRestingAverage() = runBlocking {
        val date = LocalDate.now()
        val start = date.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        home.refresh(date.minusDays(7)) { it.copy(restingHr = 90) }
        home.refresh(date.minusDays(6)) { it.copy(restingHr = 61) }
        home.refresh(date.minusDays(1)) { it.copy(restingHr = 60) }
        home.refresh(date) { it.copy(restingHr = 60) }
        val id = home.training.start(home.today().template.id, start, Tier.GREEN)
        val target = home.train.targets(id).first()
        home.training.log(WorkoutSetEntity(sessionId = id, exerciseId = target.exerciseId,
            setIndex = 0, reps = 12, weightLbs = 35.0))
        home.finish(id, start + 60000, peakHr = 135)
        assertEquals(135, home.train.session(id).peakHr)
        // With max 185, 135 is moderate (2.5/6) at rest 60, but below threshold at 60 + 1/3.
        val beforeAdjust = home.refresh(date)
        home.refresh(date.minusDays(6)) { it.copy(restingHr = 60) }
        val afterAdjust = home.refresh(date)
        assertTrue(afterAdjust.intensity > beforeAdjust.intensity)
        assertEquals((2.5 / 6.0) * com.tomer629.supertom.scoring.INTENSITY_MAX, afterAdjust.intensity, 0.05)
    }

    @Test fun libraryRemainsAvailablePastDailyTarget() = runBlocking {
        val start = LocalDate.now().atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        home.refresh { it.copy(steps = 8000) }
        repeat(4) { home.recordBreak(BreakStatus.COMPLETED, start + it) }
        val routine = DeskBreaks.all.single { it.minutes == 1 }
        val id = home.startDeskBreak(routine, start + 5000)
        home.advanceDeskBreak(id, 1, 20)
        val setVolDelta = (0.25 / com.tomer629.supertom.scoring.VOLUME_SET_TARGET) * com.tomer629.supertom.scoring.VOLUME_MAX
        assertEquals(3.0 + setVolDelta, home.finishDeskBreak(id, start + 65000), 0.1)
        assertEquals(5, home.today().breaks)
        val sixth = home.startDeskBreak(routine, start + 70000)
        home.advanceDeskBreak(sixth, 1, 20)
        assertEquals(1.5 + setVolDelta, home.finishDeskBreak(sixth, start + 130000), 0.1)
        assertEquals(6, home.today().breaks)
        assertEquals(routine.title, home.train.completed().first().title)
    }

    @Test fun quickSetFeedsVolumeWithoutRotatingOrCountingAsFormalLift() = runBlocking {
        val pullUp = checkNotNull(home.train.find("Pull Up"))
        val bench = checkNotNull(home.train.find("Bench Press (Dumbbell)"))
        assertFailsWith<IllegalArgumentException> { home.logQuickSet(pullUp.id, 0, null, null) }
        assertTrue(home.train.completed().isEmpty())
        val now = LocalDate.now().atTime(11, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pullDelta = home.logQuickSet(pullUp.id, 10, null, 8.0, now)
        val pullCollisionDelta = home.logQuickSet(pullUp.id, 10, null, 8.0, now)
        val benchDelta = home.logQuickSet(bench.id, 10, 45.0, 8.0, now)
        assertTrue(pullDelta > benchDelta, "Pull-up delta ($pullDelta) should exceed DB bench ($benchDelta)")
        assertEquals(pullDelta, pullCollisionDelta, 0.01)
        val today = home.today()
        assertEquals("A", today.season.nextRotationSlot)
        assertEquals(0, today.weekly.lifts)
        assertEquals(3, today.weekly.sets)
        val sessions = home.train.completed()
        assertEquals(3, sessions.size)
        assertEquals(2, sessions.filter { it.title == "Quick Set: Pull Up" }.map { it.startTimeEpochMs }.distinct().size)
        assertTrue(sessions.all { it.isQuickSet() && it.workoutRating == null })
    }

    @Test fun legacyDailyRowUpgradesOnTodayAndStreakExceedsSevenDays() = runBlocking {
        val today = LocalDate.now()
        // Seed 9 consecutive prior Daily Win days so streak > 7 days.
        for (back in 1L..9L) {
            val d = today.minusDays(back)
            home.days.save(DailyGarminSnapshotEntity(
                dateIso = d.toString(), readinessTier = Tier.GREEN, readinessScoreNormalized = 2.0,
                hrvMs = 60, restingHr = 56, sleepSeconds = 27000, bodyBattery = 80, stress = 25,
                steps = 5000, intensityMinutes = 30, isRestDay = false, restDayTargetMet = false,
                dayScore = 112.0, compA = 2.0, compB = 2.0, compC = 2.0, compD = 1.5
            ))
        }
        // Seed today with an old-scale legacy row (92.0 from 6k steps + good sleep, 0 workouts).
        home.days.save(DailyGarminSnapshotEntity(
            dateIso = today.toString(), readinessTier = Tier.GREEN, readinessScoreNormalized = 2.0,
            hrvMs = 65, restingHr = 54, sleepSeconds = 28800, bodyBattery = 85, stress = 20,
            steps = 6000, intensityMinutes = 0, isRestDay = false, restDayTargetMet = false,
            dayScore = 92.0, compA = 2.0, compB = 1.1875, compC = 0.0, compD = 2.375
        ))
        val state = home.today(today.atTime(12, 0).atZone(ZoneId.systemDefault()))
        assertTrue((state.day.dayScore ?: 99.0) < 40.0, "Legacy 92 should recalculate lower, got ${state.day.dayScore}")
        assertEquals(9, state.trend.streak)
        assertEquals(60.0, state.baselines.hrvMs!!, 0.01)
        assertEquals(56.0, state.baselines.restingHr!!, 0.01)
    }

    @Test fun baselineExcludesTodaysSetsSoFirstSetEffortStaysStable() = runBlocking {
        val bench = checkNotNull(home.train.find("Bench Press (Dumbbell)"))
        val today = LocalDate.now()
        val yesterday = today.minusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val noon = today.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        // Seed prior-day baseline: 50 lb x 10 = 500 output.
        home.logQuickSet(bench.id, 10, 50.0, null, yesterday)
        // First set today at 50 lb x 10 matches baseline (1.0x effort -> 1.0 set-unit).
        val firstDelta = home.logQuickSet(bench.id, 10, 50.0, null, noon)
        // Second set today is much heavier (70 lb x 10 -> 1.15x effort + high-effort quality).
        home.logQuickSet(bench.id, 10, 70.0, null, noon + 60_000)
        // Third set today at 50 lb x 10 must still score 1.0x against yesterday's 500 baseline (not pulled down by 70 lb set).
        val thirdDelta = home.logQuickSet(bench.id, 10, 50.0, null, noon + 120_000)
        assertEquals(firstDelta, thirdDelta, 0.01)
    }

    @Test fun midnightCrossingDeskBreakExcludedFromItsOwnBaseline() = runBlocking {
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val beforeMidnight = today.atStartOfDay(zone).minusMinutes(1).toInstant().toEpochMilli()
        val afterMidnight = today.atStartOfDay(zone).plusMinutes(1).toInstant().toEpochMilli()
        val routine = DeskBreaks.all.single { it.title == "Pull-Up Sets" }
        val id = home.startDeskBreak(routine, beforeMidnight)
        home.advanceDeskBreak(id, 1, 10)
        home.finishDeskBreak(id, afterMidnight)
        val pullUp = checkNotNull(home.train.find("Pull Up"))
        val cutoff = today.atStartOfDay(zone).toInstant().toEpochMilli()
        assertTrue(home.train.recentBaselineSets(pullUp.id, cutoff).isEmpty())
    }

    @Test fun fiftyMinutesAndSnooze() = runBlocking {
        val now = LocalDate.now().atTime(8,0).atZone(ZoneId.systemDefault())
        val today = home.today(now)
        fun due(mins: Long, log: DeskBreakLogEntity? = null, count: Int = 0) =
            breakDue(now.plusMinutes(mins), today.settings, today.day, count, 4, log)
        assertFalse(due(49))
        assertTrue(due(50))
        val snooze = DeskBreakLogEntity(dateIso = today.day.dateIso, timestampEpochMs = now.plusMinutes(50)
            .toInstant().toEpochMilli(), activityName = "Test", verifiedByGarmin = false, status = BreakStatus.SNOOZED)
        assertFalse(due(79, snooze))
        assertTrue(due(80, snooze))
        assertFalse(due(80, count = 4))
        assertFalse(due(540))
    }

    @Test fun backupRoundTripFieldsAndSessionCsv() = runBlocking {
        val id = home.training.start(home.today().template.id, 100, Tier.GREEN)
        val target = home.train.targets(id).first()
        home.training.log(WorkoutSetEntity(sessionId=id,exerciseId=target.exerciseId,setIndex=0,reps=12,weightLbs=35.0))
        home.finish(id, 400)
        val output = StringWriter()
        Archive(home.db).export(output)
        val obj = JsonParser.parseString(output.toString()).asJsonObject
        assertEquals(3, obj["schemaVersion"].asInt)
        assertEquals(15, obj["targets"].asJsonArray.size())
        assertEquals(35.0, obj["work_sets"].asJsonArray.first().asJsonObject["weightLbs"].asDouble)
        assertEquals(12, obj.size())
        assertFalse(output.toString().contains("bearer"))
        val backup = com.tomer629.supertom.update.saveUpdateBackup(app.cacheDir) { Archive(home.db).export(it) }
        assertEquals(obj, JsonParser.parseString(backup.readText()))
        assertEquals("json", backup.extension)
        val csv = StringWriter()
        Archive(home.db).export(csv, id, true)
        assertTrue(csv.toString().contains("Bench Press (Dumbbell)"))
    }

    @Test fun mappedGarminDay() = runBlocking {
        val client = Garmin(MemoryVault(), Transport { path, method, _ ->
            Response(200, when {
                method == "POST" -> "a.b.c"
                path.contains("usersummary") -> """{"totalSteps":5432,"moderateIntensityMinutes":3,"vigorousIntensityMinutes":7,"restingHeartRate":55,"bodyBatteryMostRecentValue":95,"averageStressLevel":9}"""
                path.contains("sleep-service") -> """{"dailySleepDTO":{"sleepTimeSeconds":28800}}"""
                else -> """{"hrvSummary":{"lastNightAvg":61,"status":"BALANCED"}}"""
            })
        })
        client.configure("sample")
        client.sync(home, true)
        val data = home.snapshot()
        assertEquals(5432, data.steps)
        assertEquals(17, data.intensityMinutes)
        assertEquals(61, data.hrvMs)
        assertEquals(55, data.restingHr)
        assertEquals(95, data.bodyBattery)
        assertEquals(9, data.stress)
        assertEquals(28800, data.sleepSeconds)
        assertEquals(Tier.GREEN, data.readinessTier)
    }

    @Test fun garminSyncUsesMorningPeakBatteryAndParsesFloatOrFallbackHrv() = runBlocking {
        val client = Garmin(MemoryVault(), Transport { path, method, _ ->
            Response(200, when {
                method == "POST" -> "a.b.c"
                path.contains("usersummary") -> """{"totalSteps":4200,"restingHeartRate":54,"bodyBatteryMostRecentValue":25,"bodyBatteryHighestValue":88,"averageStressLevel":22}"""
                path.contains("sleep-service") -> """{"dailySleepDTO":{"sleepTimeSeconds":28800,"avgOvernightHrv":58.6}}"""
                else -> """{"hrvSummary":{"lastNightAvg":55.4,"status":"BALANCED"}}"""
            })
        })
        client.configure("sample")
        client.sync(home, true)
        val first = home.snapshot()
        assertEquals(25, first.bodyBattery)
        assertEquals(55, first.hrvMs)
        assertEquals(Tier.GREEN, first.readinessTier)

        val fallbackClient = Garmin(MemoryVault(), Transport { path, method, _ ->
            when {
                method == "POST" -> Response(200, "a.b.c")
                path.contains("hrv-service") -> Response(404, "")
                path.contains("usersummary") -> Response(200, """{"totalSteps":4200,"bodyBatteryMostRecentValue":30,"bodyBatteryHighestValue":90,"averageStressLevel":20}""")
                else -> Response(200, """{"dailySleepDTO":{"sleepTimeSeconds":28800,"avgOvernightHrv":58.6}}""")
            }
        })
        fallbackClient.configure("sample")
        val tomorrow = LocalDate.now().plusDays(1)
        fallbackClient.sync(home, true, tomorrow)
        val second = home.snapshot(tomorrow)
        assertEquals(59, second.hrvMs)
        assertEquals(Tier.GREEN, second.readinessTier)

        // Multi-step backfill: morning sync (with avgOvernightHrv only, no status) -> unsuccessful midday retry
        // with high daytime stress -> later successful HRV status backfill. Original morning stress stays intact
        // AND needsMorningBackfill stays true until HRV status arrives.
        val sharedVault = MemoryVault()
        var phase = 0
        val stagedClient = Garmin(sharedVault, Transport { path, method, _ ->
            when {
                method == "POST" -> Response(200, "a.b.c")
                phase == 0 && path.contains("hrv-service") -> Response(404, "")
                phase == 0 && path.contains("usersummary") -> Response(200, """{"totalSteps":1000,"bodyBatteryAtWakeTime":90,"averageStressLevel":15}""")
                phase == 0 -> Response(200, """{"dailySleepDTO":{"sleepTimeSeconds":28800,"avgOvernightHrv":58.6}}""")
                phase == 1 && path.contains("usersummary") -> Response(200, """{"totalSteps":3500,"bodyBatteryMostRecentValue":30,"averageStressLevel":65}""")
                phase == 1 -> Response(404, "")
                path.contains("hrv-service") -> Response(200, """{"hrvSummary":{"lastNightAvg":55.4,"status":"BALANCED"}}""")
                path.contains("usersummary") -> Response(200, """{"totalSteps":4200,"bodyBatteryMostRecentValue":25,"averageStressLevel":75}""")
                else -> Response(404, "")
            }
        })
        stagedClient.configure("sample")
        val dayAfter = LocalDate.now().plusDays(2)
        stagedClient.sync(home, true, dayAfter)
        val afterMorning = home.snapshot(dayAfter)
        val morningScore = afterMorning.readinessScoreNormalized
        assertEquals(59, afterMorning.hrvMs)
        assertEquals(Tier.GREEN, afterMorning.readinessTier)
        assertTrue(stagedClient.needsMorningBackfill(dayAfter, afterMorning))

        phase = 1
        stagedClient.sync(home, true, dayAfter, onlyBackfillReadiness = true)
        val afterFailedRetry = home.snapshot(dayAfter)
        assertEquals(morningScore, afterFailedRetry.readinessScoreNormalized, 1e-9)
        assertEquals(65, afterFailedRetry.stress)
        assertTrue(stagedClient.needsMorningBackfill(dayAfter, afterFailedRetry))

        phase = 2
        stagedClient.sync(home, true, dayAfter, onlyBackfillReadiness = true)
        val afterLateHrv = home.snapshot(dayAfter)
        assertEquals(55, afterLateHrv.hrvMs)
        assertEquals(Tier.GREEN, afterLateHrv.readinessTier)
        assertFalse(stagedClient.needsMorningBackfill(dayAfter, afterLateHrv))
        // avg(sleep 1.0, wakeBattery 0.90, morningStress 0.85, hrvStatus 1.0) * CAP = 0.9375 * 2.375 = 2.2265625
        val expectedReadiness = listOf(1.0, 0.90, 0.85, 1.0).average() * com.tomer629.supertom.scoring.CAP
        assertEquals(expectedReadiness, afterLateHrv.readinessScoreNormalized, 1e-6)

        // Zero sleepingSeconds in early morning summary must be treated as missing and replaced once sleep uploads.
        val zeroSleepVault = MemoryVault()
        var sleepReady = false
        val zeroSleepClient = Garmin(zeroSleepVault, Transport { path, method, _ ->
            when {
                method == "POST" -> Response(200, "a.b.c")
                path.contains("usersummary") -> Response(200, """{"totalSteps":500,"sleepingSeconds":0,"bodyBatteryAtWakeTime":88,"averageStressLevel":20}""")
                path.contains("sleep-service") && sleepReady -> Response(200, """{"dailySleepDTO":{"sleepTimeSeconds":28800}}""")
                else -> Response(404, "")
            }
        })
        zeroSleepClient.configure("sample")
        val dayZero = LocalDate.now().plusDays(3)
        zeroSleepClient.sync(home, true, dayZero)
        assertNull(home.snapshot(dayZero).sleepSeconds)
        assertTrue(zeroSleepClient.needsMorningBackfill(dayZero, home.snapshot(dayZero)))
        sleepReady = true
        zeroSleepClient.sync(home, true, dayZero, onlyBackfillReadiness = true)
        val afterSleep = home.snapshot(dayZero)
        assertEquals(28800, afterSleep.sleepSeconds)
        assertEquals(Tier.GREEN, afterSleep.readinessTier)
        assertEquals(listOf(1.0, 0.88, 0.80).average() * com.tomer629.supertom.scoring.CAP, afterSleep.readinessScoreNormalized, 1e-6)
    }

    @Test fun replanAndScoreWithSnapshot() = runBlocking {
        val id = home.training.start(home.today().template.id, System.currentTimeMillis(), Tier.YELLOW)
        home.change(id, 1, count=2, pins=listOf(13,11))
        home.change(id, 2, skip=true)
        home.change(id, 4, swap=home.train.find("Triceps Pushdown")!!.id)
        val plans = home.plans(home.train.session(id))
        assertEquals(listOf(13,11), plans.first().targets.map { it.reps })
        assertTrue(plans[1].skipped)
        assertEquals("Triceps Pushdown", plans[3].exercise.name)
        home.finish(id, System.currentTimeMillis())
        assertNotNull(home.train.session(id).dayDelta)
        assertNull(home.train.active())
    }
}
