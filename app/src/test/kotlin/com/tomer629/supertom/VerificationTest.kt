package com.tomer629.supertom

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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

    @Test fun previewAndCustomize() {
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
