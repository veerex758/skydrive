package com.skydive.agent

import android.content.Context
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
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

            data class WorkflowCase(
                val id: String,
                val prefix: String,
                val sample: String,
                val expectedRequest: String
            )
            val workflows = listOf(
                WorkflowCase("private-note", "Save note ", "Revise algebra before Friday", "Save note Revise algebra before Friday"),
                WorkflowCase("find-a-place", "Search Maps for ", "a pharmacy in Wuse 2", "Search Maps for a pharmacy in Wuse 2"),
                WorkflowCase("prepare-a-call", "Open dialer ", "08012345678", "Open dialer 08012345678"),
                WorkflowCase("set-an-alarm", "Set alarm ", "07:30 for morning study", "Set alarm 07:30 for morning study"),
                WorkflowCase("open-a-link", "Open https://", "example.com", "Open https://example.com")
            )
            workflows.forEach { workflow ->
                composeRule.onNodeWithTag("workflow-${workflow.id}")
                    .performScrollTo().performClick()
                // Wait for both the selected-workflow description and request
                // field state to settle before asserting the recomposed TextField.
                composeRule.waitForIdle()
                val requestInput = composeRule.onNodeWithTag("assistant-request-input")
                    .performScrollTo()
                requestInput.assertTextContains(workflow.prefix.trim())
                requestInput.performTextReplacement(workflow.expectedRequest)
                requestInput.assertTextEquals(workflow.expectedRequest)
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
