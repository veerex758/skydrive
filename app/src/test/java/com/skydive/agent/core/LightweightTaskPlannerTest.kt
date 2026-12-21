package com.skydive.agent.core

import org.json.JSONObject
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
    fun preparesAlarmForExplicit24HourTime() {
        val plan = planner.createPlan("set alarm 18:45 for evening revision").getOrThrow()
        val step = plan.steps.single()
        assertEquals(CapabilityId.SET_ALARM, step.capability)
        assertEquals(RiskLevel.MEDIUM, step.risk)
        val payload = JSONObject(step.value!!)
        assertEquals(18, payload.getInt("hour"))
        assertEquals(45, payload.getInt("minute"))
        assertEquals("evening revision", payload.getString("message"))
    }

    @Test
    fun rejectsInvalidOrAmbiguousAlarmTime() {
        assertTrue(planner.createPlan("set alarm 24:00").isFailure)
        assertTrue(planner.createPlan("set alarm 07:60").isFailure)
        assertTrue(planner.createPlan("set alarm tomorrow morning").isFailure)
    }

    @Test
    fun rejectsAmbiguousOrUnsupportedRequests() {
        assertTrue(planner.createPlan("organize my whole day").isFailure)
        assertTrue(planner.createPlan("open http://example.com").isFailure)
    }
}
