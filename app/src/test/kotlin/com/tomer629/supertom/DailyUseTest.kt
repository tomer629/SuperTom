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
        assertEquals(9.9, home.days.day(date)!!.dayScore!!, 0.1)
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
        assertEquals(9.9, home.finishDeskBreak(id, start + 120000), 0.1)
        assertFailsWith<IllegalArgumentException> { home.finishDeskBreak(id, start + 130000) }
        val today = home.today()
        assertEquals(1, today.breaks)
        assertEquals("A", today.template.slot)
        val press = home.training.preview(today.template.id, start + 200000).single { it.exercise.name.startsWith("Arnold") }
        assertEquals(14, press.reps.first())
        assertEquals(27.5, press.rules.first().plannedLbs)
        val result = home.train.completed().single()
        assertNull(result.workoutRating)
        home.remove(result)
        assertEquals(0, home.today().breaks)
        assertEquals(0.0, home.today().day.compB)
    }

    @Test fun livePeakScoresOnceAndGarminUsesTheHigherBonus() = runBlocking {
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
        assertEquals(5.0, home.refresh(date) { it.copy(restingHr = 60, intensityMinutes = 20) }.bonus)
        assertEquals(5.25, home.refresh(date) { it.copy(intensityMinutes = 60) }.bonus)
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
        // With max 185, 135 is exactly moderate at rest 60, but below it at 60 + 1/3.
        assertEquals(0.0, home.refresh(date).bonus)
        home.refresh(date.minusDays(6)) { it.copy(restingHr = 60) }
        assertEquals(2.5, home.refresh(date).bonus)
    }

    @Test fun libraryRemainsAvailablePastDailyTarget() = runBlocking {
        val start = LocalDate.now().atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        repeat(4) { home.recordBreak(BreakStatus.COMPLETED, start + it) }
        val routine = DeskBreaks.all.single { it.minutes == 1 }
        val id = home.startDeskBreak(routine, start + 5000)
        home.advanceDeskBreak(id, 1, 20)
        assertEquals(3.0, home.finishDeskBreak(id, start + 65000), 0.1)
        assertEquals(5, home.today().breaks)
        val sixth = home.startDeskBreak(routine, start + 70000)
        home.advanceDeskBreak(sixth, 1, 20)
        assertEquals(1.5, home.finishDeskBreak(sixth, start + 130000), 0.1)
        assertEquals(6, home.today().breaks)
        assertEquals(routine.title, home.train.completed().first().title)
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
