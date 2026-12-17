package com.skydive.agent.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelMemoryBudgetTest {
    @Test
    fun qwenKvCacheEstimateUsesModelArchitectureAndConfiguredContextLimit() {
        val budget = ModelMemoryBudget.estimate(totalRamMb = 4096L, androidLowMemoryThresholdMb = 200L)
        assertEquals(2048, ModelMemoryBudget.MAX_CONTEXT_TOKENS)
        assertEquals(328L, budget.modelWeightsMb)
        assertEquals(448L, budget.kvCacheMb)
        assertEquals(192L, budget.inferenceBuffersMb)
        assertEquals(256L, budget.runtimeOverheadMb)
        assertEquals(1224L, budget.workingSetMb)
        assertEquals(306L, budget.safetyMarginMb)
    }

    @Test
    fun androidReserveUsesTheMostConservativeOfThresholdMinimumAndRamFraction() {
        val budget = ModelMemoryBudget.estimate(totalRamMb = 4096L, androidLowMemoryThresholdMb = 700L)
        assertEquals(828L, budget.androidReserveMb)
        assertEquals(
            budget.workingSetMb + budget.safetyMarginMb + budget.androidReserveMb,
            budget.requiredAvailableRamMb
        )
    }

    @Test
    fun largerContextBudgetWouldIncreaseKvMemoryEstimate() {
        val budget = ModelMemoryBudget.estimate(totalRamMb = 1795L, androidLowMemoryThresholdMb = 150L)
        assertTrue(budget.requiredAvailableRamMb > 1500L)
    }
}
