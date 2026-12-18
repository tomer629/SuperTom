package com.tomer629.supertom

import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.tomer629.supertom.data.local.WorkoutSessionEntity
import com.tomer629.supertom.data.local.WorkoutSetEntity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VerificationTest {
    @get:Rule val screen = createAndroidComposeRule<MainActivity>()

    private fun awaitText(label: String) {
        screen.waitUntil(15_000) {
            screen.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w412dp-h915dp")
    @Test fun historyAndWorkoutDetail() {
        awaitText("History")
        val app = screen.activity.application as SuperApp
        val train = app.home.train
        val now = System.currentTimeMillis()
        val title = "Upper Body + Quads"
        kotlinx.coroutines.runBlocking {
            val id = train.add(WorkoutSessionEntity(title = title, startTimeEpochMs = now - 27 * 60_000,
                endTimeEpochMs = now, pauseTotal = 120_000, workoutRating = 124.8, prCount = 2, dayDelta = 14.2))
            suspend fun log(name: String, weight: Double?, vararg reps: Int) {
                val exercise = checkNotNull(train.find(name))
                reps.forEachIndexed { index, count ->
                    train.save(WorkoutSetEntity(sessionId = id, exerciseId = exercise.id, setIndex = index,
                        weightLbs = weight, reps = count, rpe = 8.0 + index * 0.5))
                }
            }
            log("Bench Press (Dumbbell)", 35.0, 12, 11, 10)
            log("Pull Up", null, 10, 8)
            log("Bulgarian Split Squat", 25.0, 10, 10)
            log("Arnold Press (Dumbbell)", 20.0, 10)
            log("TRX Fallout", null, 8)
            train.add(WorkoutSessionEntity(title = "Desk Break: Dumbbell Pair", deskMinutes = 2,
                startTimeEpochMs = now - 3600000, endTimeEpochMs = now - 3480000))
            train.add(WorkoutSessionEntity(title = "Garage Push", isHistoricalImport = true,
                startTimeEpochMs = now - 86400000, endTimeEpochMs = now - 85200000))
        }
        screen.onNodeWithText("History").performClick()
        awaitText(title)
        screen.onNodeWithText("25m • 9 sets • 1,855 lb", substring = true).assertExists()
        capture("history")
        screen.onNodeWithText(title).performClick()
        awaitText("Show 2 more")
        screen.onNodeWithText("1,855 lb").assertExists()
        screen.onNodeWithText("35 lb × 12").assertExists()
        screen.onAllNodesWithText("8.5")[0].assertIsDisplayed()
        capture("workout-detail")
        screen.onNodeWithText("Show 2 more").performClick()
        screen.onNodeWithText("Show less").performClick()
        screen.onNodeWithContentDescription("More options").performClick()
        screen.onNodeWithText("Delete session").performClick()
        screen.onNodeWithText("Delete permanently").performClick()
        awaitText("Garage Push")
        screen.onNodeWithText(title).assertDoesNotExist()
    }

    private fun capture(name: String) {
        val image = screen.onRoot().captureToImage().asAndroidBitmap()
        java.io.File("build/reports/$name.png").apply {
            parentFile?.mkdirs()
            outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp")
    @Test fun phoneLayout() {
        awaitText("History")
        screen.waitUntil(8000) {
            screen.onAllNodesWithText("DESK BREAKS", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        screen.onNodeWithText("DESK BREAKS", substring = true).assertIsDisplayed()
        val app = screen.activity.application as SuperApp
        kotlinx.coroutines.runBlocking {
            app.home.refresh { it.copy(steps = 5200, readinessScoreNormalized = 2.2, hrvMs = 64, sleepSeconds = 29520,
                bodyBattery = 82, stress = 24, restingHr = 55) }
            repeat(2) { app.home.recordBreak(com.tomer629.supertom.data.local.BreakStatus.COMPLETED, System.currentTimeMillis()) }
            app.changed()
        }
        awaitText("HRV 64 ms   •   Sleep 8.2 h")
        awaitText("BB 82   •   Stress 24   •   RHR 55")
        screen.onNodeWithContentDescription("Day Score").performTouchInput { longClick() }
        screen.onNodeWithText("Rest day target met").performClick()
        awaitText("DAILY WIN")
        capture("home-preview")
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h470dp")
    @Test fun compactPhone() {
        screen.waitUntil(15000) {
            screen.onAllNodesWithText("DESK BREAKS", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        screen.onNodeWithText("DESK BREAKS", substring = true).assertIsDisplayed()
        capture("compact")
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)

    @Config(qualifiers = "w412dp-h915dp")
    @Test fun todayThroughBoxScore() {
        awaitText("History")
        screen.waitUntil(15000) {
            screen.onAllNodesWithText("Start Free-Form").fetchSemanticsNodes().isNotEmpty() ||
                screen.onAllNodesWithText("Snooze 30m").fetchSemanticsNodes().isNotEmpty()
        }
        if (screen.onAllNodesWithText("Snooze 30m").fetchSemanticsNodes().isNotEmpty()) {
            screen.onNodeWithText("Snooze 30m").assertIsDisplayed().performClick()
            screen.waitUntil(15000) { screen.onAllNodesWithText("Snooze 30m").fetchSemanticsNodes().isEmpty() }
        }
        awaitText("Start Free-Form")
        capture("today")
        screen.onNodeWithText("Start Free-Form").assertIsDisplayed().performClick()
        awaitText("Bench Press (Dumbbell)")
        screen.onNodeWithText("Bench Press (Dumbbell)").performClick()
        awaitText("lb per dumbbell")
        capture("active")
        screen.onAllNodesWithText("✓")[0].performClick()
        awaitText("1/3 SETS")
        screen.onNodeWithText("Finish").performClick()
        screen.onNodeWithText("Finish and score").performClick()
        awaitText("Done - Return to Today")
        awaitText("0 clock overruns  •  4 skipped")
        capture("score")
        screen.onNodeWithText("Done - Return to Today").performScrollTo().performClick()
        awaitText("History")
        screen.onNodeWithText("History").performClick()
        awaitText("Push + Quads + Core")
        screen.onNodeWithText("Push + Quads + Core").performClick()
        awaitText("Bench Press (Dumbbell)")
        screen.onNodeWithText("0 clock overruns  •  4 skipped").assertDoesNotExist()
        screen.onNodeWithText("Breakdown").performClick()
        awaitText("0 clock overruns  •  4 skipped")
        awaitText("Share Box Score")
        screen.onNodeWithText("Done - Return to Today").performScrollTo().performClick()
        awaitText("History")
        screen.onNodeWithText("History").performClick()
        awaitText("Push + Quads + Core")
        screen.onNodeWithText("Push + Quads + Core").performTouchInput { longClick() }
        screen.onNodeWithText("Export CSV").assertExists()
        screen.onNodeWithText("Delete session").assertExists()
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp")
    @Test fun garminGuideFromTodayAndSettings() {
        awaitText("Connect Garmin")
        screen.onNodeWithText("Connect Garmin").performClick()
        screen.onNodeWithText("Connect your Garmin").assertIsDisplayed()
        screen.onNodeWithText("Watch pairing help").assertExists()
        screen.onNodeWithText("Open Garmin key page").assertExists()
        screen.onNodeWithText("Test & Sync Now").assertIsNotEnabled()
        capture("garmin-guide")
        screen.onNode(hasSetTextAction()).performScrollTo().performTextInput("sample-only")
        screen.onNodeWithText("Test & Sync Now").performScrollTo().assertIsEnabled()
        screen.onNodeWithText("Close").performClick()
        screen.onNodeWithText("Settings").performClick()
        awaitText("Connect Garmin")
        screen.onNodeWithText("Connect Garmin").performScrollTo().performClick()
        screen.onNodeWithText("Connect your Garmin").assertIsDisplayed()
    }

    @Test fun voiceLogCarriesOverrunAndUndoRestoresClock() {
        awaitText("Start Free-Form")
        screen.onNodeWithText("Start Free-Form").performScrollTo().assertIsDisplayed().performClick()
        awaitText("Bench Press (Dumbbell)")
        val app = screen.activity.application as SuperApp
        val live = app.workout
        screen.runOnIdle {
            live.clock = com.tomer629.supertom.heartrate.ShotClockEngine().complete()
                .advance(125000, null, 120, 60).startSet()
            live.transcript("forty five for twelve")
        }
        awaitText("1/3 SETS")
        val first = kotlinx.coroutines.runBlocking { app.home.train.sets(live.id).single() }
        kotlin.test.assertTrue(first.weightLbs == 45.0 && first.reps == 12 && first.restOverrunSeconds == 35)
        screen.onNodeWithText("Undo").performClick()
        screen.waitUntil(10000) { live.clock.overrun == 35 }
        kotlin.test.assertEquals(35, live.clock.overrun)
        kotlin.test.assertTrue(kotlinx.coroutines.runBlocking { app.home.train.sets(live.id).isEmpty() })
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w360dp-h780dp")
    @Test fun chooseDeskBreakAndFinishFromToday() {
        awaitText("Start a Desk Break")
        screen.onNodeWithText("DESK BREAKS", substring = true).performClick()
        awaitText("Duration")
        capture("desk-library")
        screen.onNodeWithText("Duration").performClick()
        screen.onNodeWithText("1 min").performClick()
        awaitText("Band Express")
        screen.onNodeWithText("Band Express").performClick()
        screen.onNodeWithText("Start break").performClick()
        awaitText("Log reps")
        capture("desk-active")
        screen.onNodeWithText("Pause").performClick()
        awaitText("Resume")
        screen.onNodeWithText("Log reps").assertIsNotEnabled()
        screen.onNodeWithText("Resume").performClick()
        awaitText("Pause")
        screen.onNodeWithText("Log reps").performClick()
        awaitText("Finish break")
        screen.onNodeWithText("Finish break").performClick()
        awaitText("DESK BREAKS   1/4")
        screen.onNodeWithText("History").performClick()
        awaitText("Band Express")
        screen.onNodeWithText("Band Express").performClick()
        awaitText("Desk break")
    }

    @Test fun previewAndCustomize() {
        awaitText("Settings")
        screen.onNodeWithText("Settings").performClick()
        awaitText("Smart Reps")
        screen.onNodeWithText("Smart Reps").performClick()
        awaitText("Bench Press (Dumbbell)")
        screen.onAllNodesWithText("+")[0].performClick()
        awaitText("Reset")
        screen.onNodeWithText("13").assertExists()
        screen.onNodeWithText("Reset").performClick()
        screen.waitUntil(10_000) { screen.onAllNodesWithText("Auto").fetchSemanticsNodes().size == 3 }
        screen.onNodeWithText("Workout B").performClick()
        awaitText("Pull Up")
        screen.onNodeWithText("Next exercise").performScrollTo().performClick()
        awaitText("Kickstand RDL (Dumbbell)")
    }
}
