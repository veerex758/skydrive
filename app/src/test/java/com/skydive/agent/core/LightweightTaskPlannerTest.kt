package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LightweightTaskPlannerTest {
    private val planner = LightweightTaskPlanner()

    @Test
    fun createsSettingsHandoffWithoutModel() {
        val plan = planner.createPlan("open settings").getOrThrow()
        assertEquals(CapabilityId.OPEN_SETTINGS, plan.steps.single().capability)
    }

    @Test
    fun storesExplicitNoteText() {
        val plan = planner.createPlan("save note buy rice tomorrow").getOrThrow()
        assertEquals(CapabilityId.SAVE_LOCAL_NOTE, plan.steps.single().capability)
        assertEquals("buy rice tomorrow", plan.steps.single().value)
    }

    @Test
    fun createsMapsSearchWithExactQuery() {
        val plan = planner.createPlan("search maps for Kogi State University").getOrThrow()
        assertEquals(CapabilityId.OPEN_MAPS_SEARCH, plan.steps.single().capability)
        assertTrue(plan.steps.single().value!!.contains("Kogi State University"))
    }

    @Test
    fun rejectsAmbiguousOrUnsupportedRequests() {
        assertTrue(planner.createPlan("organize my whole day").isFailure)
        assertTrue(planner.createPlan("open http://example.com").isFailure)
    }
}
