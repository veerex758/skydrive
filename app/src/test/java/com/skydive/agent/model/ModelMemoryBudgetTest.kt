package com.skydive.agent.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelMemoryBudgetTest {
    @Test
    fun kvCacheBudgetScalesLinearlyWithContext() {
        val full = ModelMemoryBudget.estimate(4096L, 200L, 2048)
        val half = ModelMemoryBudget.estimate(4096L, 200L, 1024)
        val quarter = ModelMemoryBudget.estimate(4096L, 200L, 512)
        assertEquals(448L, full.kvCacheMb)
        assertEquals(224L, half.kvCacheMb)
        assertEquals(112L, quarter.kvCacheMb)
        assertTrue(full.requiredAvailableRamMb > half.requiredAvailableRamMb)
        assertTrue(half.requiredAvailableRamMb > quarter.requiredAvailableRamMb)
    }

    @Test
    fun budgetIncludesWeightsBuffersOverheadMarginAndAndroidReserve() {
        val budget = ModelMemoryBudget.estimate(4096L, 200L, 2048)
        assertEquals(328L, budget.modelWeightsMb)
        assertEquals(192L, budget.inferenceBuffersMb)
        assertEquals(256L, budget.runtimeOverheadMb)
        assertEquals(1224L, budget.workingSetMb)
        assertEquals(306L, budget.safetyMarginMb)
        assertEquals(614L, budget.androidReserveMb)
    }

    @Test
    fun largerAndroidLowMemoryThresholdIncreasesReserve() {
        val budget = ModelMemoryBudget.estimate(4096L, 700L, 2048)
        assertEquals(828L, budget.androidReserveMb)
    }
}
