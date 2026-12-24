package com.skydive.agent

import android.content.Context
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.skydive.agent.core.EverydayWorkflowCatalog
import org.junit.Assert.assertTrue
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

            // Read the canonical workflow catalog instead of maintaining a
            // second list of ids, prefixes and sample requests in this test.
            // This keeps the UI acceptance assertions aligned with the exact
            // prompt each production quick-action chip inserts.
            EverydayWorkflowCatalog.initial.forEach { workflow ->
                composeRule.onNodeWithTag("workflow-${workflow.id}")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assertHasClickAction()
                    // Exercise the same pointer path as a real tap. The
                    // semantics action was present but did not select the
                    // workflow in the hosted emulator acceptance run.
                    .performTouchInput { click() }

                composeRule.waitForIdle()
                val requestInput = composeRule.onNodeWithTag("assistant-request-input")

                // First prove the click selected the workflow. This distinguishes
                // a missed click from a failure to propagate the selected prompt.
                val descriptionVisible = runCatching {
                    composeRule.waitUntil(timeoutMillis = 5_000) {
                        runCatching {
                            composeRule.onNodeWithText(workflow.description).fetchSemanticsNode()
                            true
                        }.getOrDefault(false)
                    }
                    true
                }.getOrDefault(false)

                if (!descriptionVisible) {
                    val observedRequest = runCatching {
                        requestInput.fetchSemanticsNode().config.toString()
                    }.getOrNull()
                    assertTrue(
                        "Clicking workflow '${workflow.id}' did not display its selected description. " +
                            "Request field semantics: $observedRequest",
                        descriptionVisible
                    )
                }

                // Then wait for the selected workflow's prompt to reach the
                // actual editable field, not merely for Compose to become idle.
                val requestUpdated = runCatching {
                    composeRule.waitUntil(timeoutMillis = 5_000) {
                        runCatching {
                            requestInput.assertTextContains(workflow.promptPrefix.trimEnd())
                            true
                        }.getOrDefault(false)
                    }
                    true
                }.getOrDefault(false)
                val observedRequest = runCatching {
                    requestInput.fetchSemanticsNode().config.toString()
                }.getOrNull()
                assertTrue(
                    "Workflow '${workflow.id}' was selected, but its prompt was not inserted. " +
                        "Expected prefix '${workflow.promptPrefix.trimEnd()}'. " +
                        "Request field semantics: $observedRequest",
                    requestUpdated
                )

                requestInput.performScrollTo()
                requestInput.assertTextContains(workflow.promptPrefix.trimEnd())
                requestInput.performTextReplacement(workflow.exampleRequest)
                requestInput.assertTextEquals(workflow.exampleRequest)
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
