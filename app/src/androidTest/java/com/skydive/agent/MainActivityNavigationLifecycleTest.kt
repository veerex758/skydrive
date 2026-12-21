package com.skydive.agent

import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityNavigationLifecycleTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun settingsNavigationAndSelectedDestinationSurviveActivityRecreation() {
        composeRule.activityRule.scenario.onActivity { activity ->
            activity.getSharedPreferences("spacedrive_onboarding", android.content.Context.MODE_PRIVATE)
                .edit()
                .putBoolean("completed", false)
                .commit()
        }
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Continue to SpaceDrive").performClick()
        composeRule.waitForIdle()
        composeRule.onRoot(useUnmergedTree = true).printToLog("SpaceDriveNavigationSemantics")
        // Target the visible Settings label; its click is handled by the
        // enclosing NavigationBarItem.
        composeRule.onNodeWithText("Settings", useUnmergedTree = true).performTouchInput { click() }
        composeRule.onNodeWithText("Settings and privacy").assertExists()
        composeRule.onNodeWithText("Review permissions").assertExists()

        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Settings and privacy").assertExists()
    }
}
