package com.skydive.agent.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TaskPlannerRoutingTest {
    @Test
    fun localOnlyNeverProbesCloudAndUsesDeterministicOfflinePlanner() = runBlocking {
        val cloud = FakeCloud(configured = true, internet = true)
        val result = TaskPlanner(UnavailableLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.LOCAL_ONLY, allowCloudAi = true)
        )

        assertTrue(result.isSuccess)
        assertEquals(CapabilityId.OPEN_SETTINGS, result.getOrThrow().steps.single().capability)
        assertEquals(0, cloud.configurationChecks)
        assertEquals(0, cloud.internetChecks)
        assertEquals(0, cloud.planCalls)
    }

    @Test
    fun automaticWithoutCloudConsentNeverProbesNetwork() = runBlocking {
        val cloud = FakeCloud(configured = true, internet = true)
        val result = TaskPlanner(UnavailableLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = false)
        )

        assertTrue(result.isSuccess)
        assertEquals(0, cloud.configurationChecks)
        assertEquals(0, cloud.internetChecks)
        assertEquals(0, cloud.planCalls)
    }

    @Test
    fun loadedLocalModelDoesNotPerformCloudReadinessChecks() = runBlocking {
        val cloud = FakeCloud(configured = true, internet = true)
        val result = TaskPlanner(AvailableLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true)
        )

        assertTrue(result.isSuccess)
        assertEquals(0, cloud.configurationChecks)
        assertEquals(0, cloud.internetChecks)
        assertEquals(0, cloud.planCalls)
    }


    @Test
    fun automaticDoesNotProbeCloudWhenLoadedLocalModelFailsWithoutConsent() = runBlocking {
        val cloud = FakeCloud(configured = true, internet = true)
        val result = TaskPlanner(FailingLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = false)
        )

        assertTrue(result.isSuccess)
        assertEquals(CapabilityId.OPEN_SETTINGS, result.getOrThrow().steps.single().capability)
        assertEquals(0, cloud.configurationChecks)
        assertEquals(0, cloud.internetChecks)
        assertEquals(0, cloud.planCalls)
    }

    @Test
    fun automaticChecksCloudOnlyAfterLocalInferenceFailsAndConsentExists() = runBlocking {
        val cloud = FakeCloud(configured = true, internet = true)
        val result = TaskPlanner(FailingLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true)
        )

        assertTrue(result.isSuccess)
        assertEquals("Cloud plan", result.getOrThrow().summary)
        assertEquals(1, cloud.configurationChecks)
        assertEquals(1, cloud.internetChecks)
        assertEquals(1, cloud.planCalls)
    }

    @Test
    fun automaticOfflineFallbackUsesLightweightPlannerWhenCloudInternetIsUnvalidated() = runBlocking {
        val cloud = FakeCloud(configured = true, internet = false)
        val result = TaskPlanner(UnavailableLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true)
        )

        assertTrue(result.isSuccess)
        assertEquals(CapabilityId.OPEN_SETTINGS, result.getOrThrow().steps.single().capability)
        assertEquals(1, cloud.configurationChecks)
        assertEquals(1, cloud.internetChecks)
        assertEquals(0, cloud.planCalls)
    }

    @Test
    fun automaticFallsBackToDeterministicPlannerWhenCloudProviderFails() = runBlocking {
        val cloud = FakeCloud(configured = true, internet = true, planFailure = true)
        val result = TaskPlanner(UnavailableLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.AUTOMATIC, allowCloudAi = true)
        )

        assertTrue(result.isSuccess)
        assertEquals(CapabilityId.OPEN_SETTINGS, result.getOrThrow().steps.single().capability)
        assertEquals(1, cloud.planCalls)
    }

    @Test
    fun cloudOnlyNeverSilentlyFallsBackToLocalPlanner() = runBlocking {
        val cloud = FakeCloud(configured = true, internet = true, planFailure = true)
        val result = TaskPlanner(UnavailableLocalModel(), cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.CLOUD_ONLY, allowCloudAi = true)
        )

        assertTrue(result.isFailure)
        assertEquals(1, cloud.planCalls)
        assertFalse(result.getOrNull()?.steps?.any { it.capability == CapabilityId.OPEN_SETTINGS } == true)
    }

    @Test
    fun cloudSessionWorksOnFreshInstallWithoutDownloadingLocalModel() = runBlocking {
        val local = UnavailableLocalModel()
        val cloud = FakeCloud(configured = true, internet = true)
        val result = TaskPlanner(local, cloud).createPlan(
            "open settings",
            AiRoutingPreferences(AiRoutingMode.CLOUD_ONLY, allowCloudAi = true)
        )

        assertTrue("Cloud Session should prepare a plan without a local model.", result.isSuccess)
        assertEquals("Cloud plan", result.getOrThrow().summary)
        assertFalse("The clean-install local model must remain unloaded.", local.isLoaded)
        assertEquals("Cloud readiness should be checked once.", 1, cloud.configurationChecks)
        assertEquals("A validated internet connection should be checked once.", 1, cloud.internetChecks)
        assertEquals("The cloud planner should receive the request once.", 1, cloud.planCalls)
    }


    @Test
    fun cancellationFromCloudProviderIsPropagatedWithoutLocalFallback() = runBlocking {
        val cloud = FakeCloud(configured = true, internet = true, throwCancellation = true)
        try {
            TaskPlanner(UnavailableLocalModel(), cloud).createPlan(
                "open settings",
                AiRoutingPreferences(AiRoutingMode.CLOUD_ONLY, allowCloudAi = true)
            )
            throw AssertionError("Cloud cancellation must propagate.")
        } catch (_: CancellationException) {
            assertEquals(1, cloud.planCalls)
        }
    }

    private class FakeCloud(
        private val configured: Boolean,
        private val internet: Boolean,
        private val planFailure: Boolean = false,
        private val throwCancellation: Boolean = false
    ) : CloudPlanService {
        var configurationChecks = 0
        var internetChecks = 0
        var planCalls = 0

        override suspend fun isConfigured(): Boolean {
            configurationChecks++
            return configured
        }

        override fun hasValidatedInternet(): Boolean {
            internetChecks++
            return internet
        }

        override suspend fun createPlan(request: String): Result<TaskPlan> {
            planCalls++
            if (throwCancellation) throw CancellationException("Stopped by user.")
            return if (planFailure) {
                Result.failure(IllegalStateException("Simulated provider outage."))
            } else {
                Result.success(
                    TaskPlan(
                        "Cloud plan",
                        listOf(
                            PlanStep(
                                id = "cloud-step",
                                capability = CapabilityId.OPEN_SETTINGS,
                                target = "Android system settings",
                                value = null,
                                rationale = "Open settings",
                                risk = RiskLevel.LOW
                            )
                        ),
                        emptyList()
                    )
                )
            }
        }
    }

    private class UnavailableLocalModel : LocalModelEngine {
        override val isLoaded: Boolean = false
        override suspend fun load(modelFile: File, maxContextTokens: Int): Result<Long> =
            Result.failure(IllegalStateException("No model loaded."))
        override suspend fun generate(systemPrompt: String, prompt: String): Result<ModelGeneration> =
            Result.failure(IllegalStateException("No model loaded."))
        override suspend fun unload(): Result<Unit> = Result.success(Unit)
        override fun cancelCurrentGeneration() = Unit
        override fun close() = Unit
    }


    private class FailingLocalModel : LocalModelEngine {
        override val isLoaded: Boolean = true
        override suspend fun load(modelFile: File, maxContextTokens: Int): Result<Long> =
            Result.success(0L)
        override suspend fun generate(systemPrompt: String, prompt: String): Result<ModelGeneration> =
            Result.failure(IllegalStateException("Simulated local inference failure."))
        override suspend fun unload(): Result<Unit> = Result.success(Unit)
        override fun cancelCurrentGeneration() = Unit
        override fun close() = Unit
    }

    private class AvailableLocalModel : LocalModelEngine {
        override val isLoaded: Boolean = true
        override suspend fun load(modelFile: File, maxContextTokens: Int): Result<Long> =
            Result.success(0L)
        override suspend fun generate(systemPrompt: String, prompt: String): Result<ModelGeneration> =
            Result.success(
                ModelGeneration(
                    text = """{"summary":"Open settings","steps":[{"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"Open settings"}],"limitations":[]}""",
                    firstChunkLatencyMs = 1L,
                    totalLatencyMs = 2L,
                    outputCharacters = 20
                )
            )
        override suspend fun unload(): Result<Unit> = Result.success(Unit)
        override fun cancelCurrentGeneration() = Unit
        override fun close() = Unit
    }
}
