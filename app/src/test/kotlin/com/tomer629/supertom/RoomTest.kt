package com.tomer629.supertom

import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.tomer629.supertom.data.local.*
import com.tomer629.supertom.data.repository.*
import com.tomer629.supertom.model.*
import com.tomer629.supertom.scoring.CAP
import java.time.*
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class RoomTest {
    private lateinit var db: SuperDatabase
    private lateinit var repo: TrainingRepository
    private val dao get() = db.training()

    @BeforeTest fun open() {
        db = Room.inMemoryDatabaseBuilder<SuperDatabase>(RuntimeEnvironment.getApplication())
            .setDriver(AndroidSQLiteDriver()).build()
        repo = TrainingRepository(db)
        runBlocking { repo.initialize() }
    }

    @AfterTest fun close() = db.close()

    private fun createLegacyDatabase(version: Int, populate: (android.database.sqlite.SQLiteDatabase) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        val schema = org.json.JSONObject(java.io.File(
            "schemas/com.tomer629.supertom.data.local.SuperDatabase/$version.json"
        ).readText()).getJSONObject("database").getJSONArray("entities")
        context.openOrCreateDatabase("supertom.db", 0, null).use { old ->
            repeat(schema.length()) { i ->
                val entity = schema.getJSONObject(i)
                fun create(json: org.json.JSONObject) = old.execSQL(json.getString("createSql")
                    .replace("\${TABLE_NAME}", entity.getString("tableName")))
                create(entity)
                entity.optJSONArray("indices")?.let { indices ->
                    repeat(indices.length()) { create(indices.getJSONObject(it)) }
                }
            }
            populate(old)
            old.version = version
        }
    }

    @Test fun migrateFiveToSixPreservesLinkedBreak() = runBlocking {
        createLegacyDatabase(5) { old ->
            old.execSQL("""INSERT INTO sessions(id,title,startTimeEpochMs,endTimeEpochMs,isHistoricalImport,
                finisherCompleted,pacingPenaltyTotal,deskMinutes) VALUES(5,'Break',123,456,0,0,0,1)""")
            old.execSQL("INSERT INTO breaks VALUES(9,'2026-01-01',456,'Break',0,'COMPLETED',5)")
        }
        val upgraded = SuperDatabase.open(RuntimeEnvironment.getApplication())
        try {
            val log = requireNotNull(upgraded.days().latest("2026-01-01"))
            assertEquals(5L, log.sessionId)
            assertNull(log.peakHr)
            assertNull(upgraded.training().session(5).peakHr)
        } finally { upgraded.close() }
    }

    @Test fun migrateOriginalWorkoutB() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        createLegacyDatabase(1) { old ->
            old.execSQL("INSERT INTO seasons VALUES(1,'Winter Indoor',3,4,4,6000,'[]','B')")
            old.execSQL("INSERT INTO templates VALUES(2,1,'B','Pull')")
            old.execSQL("INSERT INTO exercises VALUES(1,'Face Pull + Banded Lateral Raise','Shoulders','bands','TOTAL_EFFECTIVE_VOLUME',null,null,0)")
            old.execSQL("INSERT INTO exercises VALUES(2,'Curl','Biceps','fixed_dumbbells','TOTAL_EFFECTIVE_VOLUME',null,null,0)")
            old.execSQL("INSERT INTO slots VALUES(2,4,1,12,20,3,'superset',8),(2,5,2,8,15,3,'dropset',8)")
        }
        val upgraded = SuperDatabase.open(context)
        try {
            val training = upgraded.training()
            assertEquals(listOf("Face Pull", "Banded Lateral Raise", "Curl"),
                training.slots(2).map { training.exercise(it.exerciseId).name })
            assertEquals("Face Pull + Banded Lateral Raise", training.exercise(1).name)
        } finally { upgraded.close() }
    }

    @Test fun migrateMilestoneTwo() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        createLegacyDatabase(3) { old ->
            old.execSQL("INSERT INTO seasons VALUES(1,'Winter Indoor',3,4,4,6000,'[]','B')")
            old.execSQL("INSERT INTO settings VALUES(1,'Test',1,40,NULL,178,8,17,1)")
            old.execSQL("""INSERT INTO sessions(id,title,startTimeEpochMs,isHistoricalImport,finisherCompleted,pacingPenaltyTotal)
                VALUES(5,'Test session',123,0,0,0.15)""")
            old.execSQL("INSERT INTO breaks VALUES(9,'2026-01-01',123,'Legacy',0,'COMPLETED')")
        }
        val upgraded = SuperDatabase.open(context)
        try {
            val training = upgraded.training()
            val expected = AppSettingsEntity(1, "Test", 1, 40, null, 178, 8, 17, true)
            assertEquals(expected, training.settings())
            assertEquals(0.15, training.session(5).pacingPenaltyTotal)
            assertNull(training.session(5).deskMinutes)
            val legacy = upgraded.days().latest("2026-01-01")!!
            assertEquals("Legacy", legacy.activityName)
            assertNull(legacy.sessionId)
            training.pair("00:11:22:33:44:55", "Synthetic strap")
            assertEquals(expected.copy(sensorAddress = "00:11:22:33:44:55", sensorName = "Synthetic strap"),
                training.settings())
        } finally { upgraded.close() }
    }

    @Test fun observedPeakOnlyIncreasesWithinRange() = runBlocking {
        for (value in listOf(39, 221)) dao.observeHr(value)
        assertNull(dao.settings()!!.highestObservedHr)
        for (value in listOf(40, 160, 155, 230)) dao.observeHr(value)
        assertEquals(160, dao.settings()!!.highestObservedHr)
        dao.observeHr(220)
        assertEquals(220, dao.settings()!!.highestObservedHr)
    }

    @Test fun seedIsIdempotent() = runBlocking {
        repo.configure(dao.settings()!!.copy(displayName = "TOM"))
        repo.initialize()
        assertEquals("TOM", dao.settings()!!.displayName)
        assertEquals(listOf("A", "B"), repo.templates().map { it.slot })
        for (template in repo.templates()) {
            val preview = repo.preview(template.id, 100)
            assertEquals(if (template.slot == "A") 5 else 6, preview.size)
            if (template.slot == "B") {
                val pair = preview.filter { it.slot.supersetGroupId == "B_SUP_1" }
                assertEquals(listOf("Face Pull", "Banded Lateral Raise"), pair.map { it.exercise.name })
                assertTrue(pair.all { it.exercise.scoringMode == Mode.TOTAL_EFFECTIVE_VOLUME })
            }
            assertTrue(preview.all { it.reps.size == 3 })
            assertTrue(preview.map { it.reps.first() }.distinct().size > 1)
        }
    }

    @Test fun immutablePlanAndRotation() = runBlocking {
        val template = repo.templates().first()
        val exercise = dao.slots(template.id).first().exerciseId
        repo.customize(SetPreference(exercise, 0, reps = 14))
        val id = repo.start(template.id, 10, Tier.RED)
        repo.customize(SetPreference(exercise, 0, reps = 6))
        val plan = dao.targets(id)
        assertEquals(14, plan.first().reps)
        assertEquals(15, plan.size)
        plan.forEach {
            repo.log(WorkoutSetEntity(sessionId = id, exerciseId = it.exerciseId,
                setIndex = it.setIndex, weightLbs = 20.0, reps = it.reps, rpe = 7.0))
        }
        val rating = repo.finish(id, 20)
        assertEquals("99.0", rating.display)
        assertEquals(rating.score, dao.session(id).workoutRating)
        assertEquals("B", dao.season(template.seasonProfileId).nextRotationSlot)
        assertEquals(6, repo.preview(template.id, 22).first().reps.first())
        assertFailsWith<IllegalArgumentException> { repo.finish(id, 23) }
        Unit
    }

    @Test fun nextPlanLearnsFromSavedSets() = runBlocking {
        val template = repo.templates().first().id
        val id = repo.start(template, 10, Tier.GREEN)
        val exercise = dao.targets(id).first().exerciseId
        repo.log(WorkoutSetEntity(sessionId = id, exerciseId = exercise, setIndex = 0,
            reps = 13, rpe = 7.0, weightLbs = 25.0, restOverrunSeconds = 80), pausedSeconds = 52)
        repo.log(WorkoutSetEntity(sessionId = id, exerciseId = exercise, setIndex = 1,
            reps = 9, rpe = 9.0, weightLbs = 25.0))
        repo.finish(id, 15)
        assertEquals(28, dao.sets(id).first().restOverrunSeconds)
        val next = repo.preview(template, 20).first()
        assertEquals(listOf(14, 8, 12), next.reps)
        assertEquals(25.0, next.rules[0].plannedLbs)
        assertEquals("lb per dumbbell", next.exercise.weightLabel())
    }

    @Test fun rampAndSwap() = runBlocking {
        repo.configure(dao.settings()!!.copy(rampInTwoSetMode = true))
        val template = repo.templates().last()
        val lowRow = dao.find("Low Row (Suspension)")!!.id
        val id = repo.start(template.id, 1, Tier.GREEN, mapOf(1 to lowRow))
        assertEquals(12, dao.targets(id).size)
        assertEquals(lowRow, dao.targets(id).first().exerciseId)
        assertFailsWith<IllegalArgumentException> { repo.start(template.id, 2, Tier.RED, mapOf(2 to lowRow)) }
        assertNull(dao.existing(template.name, 2))
    }

    @Test fun importTwiceAndExcludeFromLiveHistory() = runBlocking {
        val data = """Title,start_time,end_time,exercise_title,set_index,set_type,weight_lbs,reps
            |A,"1 Oct 2026, 19:29","1 Oct 2026, 20:00",Pull Up,0,normal,,8
            |A,"1 Oct 2026, 19:29","1 Oct 2026, 20:00",Ring Dips,0,normal,,9""".trimMargin()
        val importer = HevyRepository(db)
        assertEquals(2, importer.load(data.reader(), ZoneOffset.UTC).setsImported)
        val again = importer.load(data.reader(), ZoneOffset.UTC)
        assertEquals(1, again.duplicatesSkipped)
        assertEquals(0, again.setsImported)
        val id = dao.find("Pull Up")!!.id
        assertTrue(dao.history(id, Long.MAX_VALUE, false).isEmpty())
        val row = dao.history(id, Long.MAX_VALUE, true).single()
        assertTrue(dao.session(row.set.sessionId).isHistoricalImport)
        assertEquals("Ring Dips", dao.unreviewed().single().name)
    }

    @Test fun dailyScoreAndCues() = runBlocking {
        val days = DayRepository(db)
        val date = "2026-10-01"
        repeat(5) {
            days.log(DeskBreakLogEntity(dateIso = date, timestampEpochMs = it.toLong(),
                activityName = "Walk", verifiedByGarmin = false,
                status = if (it == 0) BreakStatus.SNOOZED else BreakStatus.COMPLETED))
        }
        val rating = days.score(DailyGarminSnapshotEntity(date, Tier.GREEN, CAP, restingHr = 65,
            steps = 6000, intensityMinutes = 0, isRestDay = true, restDayTargetMet = true))
        val expected = com.tomer629.supertom.scoring.dayRating(CAP, 4, 4, null, true, true, 6000, 6000, setUnits = 1.0)
        assertEquals(expected.display, rating.display)
        assertEquals(rating.score, db.days().day(date)!!.dayScore)
        assertEquals(Cues(125, 113), days.cues(LocalDate.parse(date)))
    }
}
