package com.skydive.agent.core

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AgentRuntimePrivacyTest {
    @Test
    fun cloudOnlyPlanningDoesNotReadLocalMemory() = runBlocking {
        var memoryRead = false
        val localModel = UnavailableLocalModel()
        val cloud = FakeCloudPlanService()
        val runtime = SpaceDriveAgentRuntime(
            planner = TaskPlanner(localModel, cloud),
            localMemoryContext = {
                memoryRead = true
                "private note contents must stay local"
            }
        )

        val result = runtime.prepareTask(
            request = "Prepare a safe plan",
            preferences = AiRoutingPreferences(
                mode = AiRoutingMode.CLOUD_ONLY,
                allowCloudAi = true
            )
        )

        assertTrue(result.isSuccess)
        assertFalse("Cloud-only mode must not read private local memory.", memoryRead)
        assertTrue("Cloud-only mode should use the cloud plan provider.", cloud.called)
    }

    private class UnavailableLocalModel : LocalModelEngine {
        override val isLoaded: Boolean = false
        override suspend fun load(modelFile: File, maxContextTokens: Int): Result<Long> =
            Result.failure(UnsupportedOperationException())
        override suspend fun generate(systemPrompt: String, prompt: String): Result<ModelGeneration> =
            Result.failure(IllegalStateException("Local model is unavailable."))
        override suspend fun unload(): Result<Unit> = Result.success(Unit)
        override fun cancelCurrentGeneration() = Unit
        override fun close() = Unit
    }

    private class FakeCloudPlanService : CloudPlanService {
        var called = false
        override suspend fun isConfigured(): Boolean = true
        override fun hasValidatedInternet(): Boolean = true
        override suspend fun createPlan(request: String): Result<TaskPlan> {
            called = true
            return Result.success(
                TaskPlan(
                    summary = "Cloud proposal",
                    steps = listOf(
                        PlanStep(
                            id = "step-1",
                            capability = CapabilityId.SAVE_LOCAL_NOTE,
                            target = "private note",
                            value = "A harmless test note",
                            rationale = "Test a proposed local action.",
                            risk = RiskLevel.LOW
                        )
                    ),
                    limitations = emptyList()
                )
            )
        }
    }
}
