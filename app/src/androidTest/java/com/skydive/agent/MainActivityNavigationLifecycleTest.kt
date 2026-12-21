package com.skydive.agent

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityNavigationLifecycleTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun allPrimaryDestinationsAndSettingsRemainReachableAcrossActivityRecreation() {
        composeRule.activityRule.scenario.onActivity { activity ->
            activity.getSharedPreferences(
                "spacedrive_onboarding",
                android.content.Context.MODE_PRIVATE
            ).edit()
                .putBoolean("completed", false)
                .commit()
        }
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        val continueButtons = composeRule.onAllNodesWithText("Continue to SpaceDrive")
        if (continueButtons.fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()) {
            continueButtons[0].performClick()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Five everyday shortcuts").assertIsDisplayed()

        // Locate the real visible button labels instead of depending on test-only
        // semantics tags surviving Material3 button semantics merging.
        val workflowPrefixes = listOf(
            "Save a note" to "Save note ",
            "Find a place" to "Search Maps for ",
            "Prepare a call" to "Open dialer ",
            "Set an alarm" to "Set alarm ",
            "Open a link" to "Open https://"
        )
        workflowPrefixes.forEach { (label, prefix) ->
            composeRule.onNodeWithText(label).performScrollTo().performClick()
            composeRule.onNodeWithTag("assistant-request-input").assertTextEquals(prefix)
        }

        // Verify every primary destination is rendered and actually selectable.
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

        // Settings is deliberately a top-bar action, not a sixth crowded
        // bottom-navigation item. Verify its real click semantics and route.
        composeRule.onNodeWithTag(
            "navigation-item-settings",
            useUnmergedTree = true
        ).assertHasClickAction().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Settings and privacy").assertIsDisplayed()
        composeRule.onNodeWithText("Review permissions").assertIsDisplayed()

        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        // The selected destination must be restored, not reset to Assistant.
        composeRule.onNodeWithText("Settings and privacy").assertIsDisplayed()
        composeRule.onNodeWithText("Review permissions").assertIsDisplayed()
    }
}
