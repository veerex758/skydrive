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
    fun primaryDestinationsAndSettingsRemainReachableAcrossActivityRecreation() {
        val context: Context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("spacedrive_onboarding", Context.MODE_PRIVATE)
            .edit().clear().commit()

        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Continue to SpaceDrive")
                .performScrollTo().performClick()
            composeRule.waitForIdle()

            // Assert the live dashboard section title, not a label from an
            // earlier dashboard layout.
            composeRule.onNodeWithText("Quick actions")
                .performScrollTo().assertIsDisplayed()

            val workflows = listOf(
                "private-note" to "Save note ",
                "find-a-place" to "Search Maps for ",
                "prepare-a-call" to "Open dialer ",
                "set-an-alarm" to "Set alarm ",
                "open-a-link" to "Open https://"
            )
            workflows.forEach { (id, expectedPrefix) ->
                composeRule.onNodeWithTag("workflow-$id")
                    .performScrollTo().performClick()
                composeRule.onNodeWithTag("assistant-request-input")
                    .performScrollTo().assertTextEquals(expectedPrefix)
            }

            // Assistant, Tasks and Tools are the three actual primary
            // destinations. Models, Live and Activity are secondary panels.
            composeRule.onNodeWithTag("bottom-navigation-container").assertIsDisplayed()
            composeRule.onNodeWithTag("navigation-item-assistant").assertIsSelected()
            listOf("tasks", "tools").forEach { destination ->
                composeRule.onNodeWithTag("navigation-item-$destination")
                    .assertIsDisplayed().performClick().assertIsSelected()
            }
            composeRule.onNodeWithTag("navigation-item-assistant")
                .performClick().assertIsSelected()

            composeRule.onNodeWithTag(
                "navigation-item-settings",
                useUnmergedTree = true
            ).assertHasClickAction().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Settings and privacy")
                .performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Review permissions")
                .performScrollTo().assertIsDisplayed()

            scenario.recreate()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Settings and privacy")
                .performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Review permissions")
                .performScrollTo().assertIsDisplayed()
        } finally {
            scenario.close()
        }
    }
}
