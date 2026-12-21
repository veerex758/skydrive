package com.skydive.agent

import android.content.Context
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityNavigationLifecycleTest {
    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun allPrimaryDestinationsAndSettingsRemainReachableAcrossActivityRecreation() {
        // Reset onboarding before launching the Activity. Resetting preferences
        // after launch is not sufficient because rememberSaveable correctly
        // restores the previous in-memory value during Activity recreation.
        val context: Context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("spacedrive_onboarding", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()

        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Continue to SpaceDrive")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            // The dashboard has a tall hero above this section. Scroll the
            // semantics node into the viewport before asserting visibility.
            composeRule.onNodeWithText("Five everyday shortcuts")
                .performScrollTo()
                .assertIsDisplayed()

            // Locate real visible button labels rather than depending on
            // test-only tags surviving Material3 button semantics merging.
            val workflowPrefixes = listOf(
                "Save a note" to "Save note ",
                "Find a place" to "Search Maps for ",
                "Prepare a call" to "Open dialer ",
                "Set an alarm" to "Set alarm ",
                "Open a link" to "Open https://"
            )
            workflowPrefixes.forEach { (label, prefix) ->
                composeRule.onNodeWithText(label)
                    .performScrollTo()
                    .performClick()
                composeRule.onNodeWithTag("assistant-request-input", useUnmergedTree = true)
                    .performScrollTo()
                    .assertTextEquals(prefix)
            }

            // Verify every primary destination is rendered and selectable.
            composeRule.onNodeWithTag("bottom-navigation-container").assertIsDisplayed()
            composeRule.onNodeWithTag("navigation-item-assistant").assertIsSelected()
            listOf("tasks", "models", "live", "activity").forEach { destination ->
                composeRule.onNodeWithTag("navigation-item-$destination")
                    .assertIsDisplayed()
                    .performClick()
                    .assertIsSelected()
            }
            composeRule.onNodeWithTag("navigation-item-assistant")
                .performClick()
                .assertIsSelected()

            // Settings is a top-bar action, not a sixth bottom-navigation item.
            composeRule.onNodeWithTag(
                "navigation-item-settings",
                useUnmergedTree = true
            ).assertHasClickAction().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Settings and privacy").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Review permissions").performScrollTo().assertIsDisplayed()

            scenario.recreate()
            composeRule.waitForIdle()

            // The selected destination must survive activity recreation.
            composeRule.onNodeWithText("Settings and privacy").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Review permissions").performScrollTo().assertIsDisplayed()
        } finally {
            scenario.close()
        }
    }
}
