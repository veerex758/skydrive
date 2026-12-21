package com.skydive.agent

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
        // NavigationBarItem's icon has an explicit accessibility content
        // description in MainActivity. Target that exposed semantic instead
        // of assuming its visual label is present in the merged tree.
        composeRule.onNodeWithTag("navigation-settings", useUnmergedTree = true).performClick()
        composeRule.onNodeWithText("Settings and privacy").assertExists()
        composeRule.onNodeWithText("Review permissions").assertExists()

        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Settings and privacy").assertExists()
        composeRule.onNodeWithContentDescription("Settings").assertExists()
    }
}
