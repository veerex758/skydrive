package com.skydive.agent.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EverydayWorkflowCatalogTest {
    private val planner = LightweightTaskPlanner()

    @Test
    fun initialSegmentHasExactlyFiveUniqueEverydayWorkflows() {
        val workflows = EverydayWorkflowCatalog.initial
        assertEquals(5, workflows.size)
        assertEquals(5, workflows.map { it.id }.toSet().size)
        assertEquals(5, workflows.map { it.capability }.toSet().size)
    }

    @Test
    fun exampleRequestsAreSupportedByTheDeterministicOfflinePlanner() {
        EverydayWorkflowCatalog.initial.forEach { workflow ->
            val plan = planner.createPlan(workflow.exampleRequest).getOrThrow()
            assertEquals(workflow.capability, plan.steps.single().capability)
        }
    }

    @Test
    fun selectingWorkflowOnlyProvidesAnEditablePromptPrefix() {
        EverydayWorkflowCatalog.initial.forEach { workflow ->
            assertTrue(workflow.promptPrefix.isNotBlank())
            assertTrue(workflow.promptPrefix.length < workflow.exampleRequest.length)
        }
    }

    @Test
    fun alarmWorkflowProducesAClockHandoffWithExplicit24HourTime() {
        val step = planner.createPlan("Set alarm 07:30 for morning study")
            .getOrThrow().steps.single()
        assertEquals(CapabilityId.SET_ALARM, step.capability)
        val payload = JSONObject(step.value!!)
        assertEquals(7, payload.getInt("hour"))
        assertEquals(30, payload.getInt("minute"))
        assertTrue(step.value!!.contains("morning study"))
        assertEquals(RiskLevel.MEDIUM, step.risk)
    }

    @Test
    fun invalidAlarmTimesAndAmbiguousNaturalLanguageAreRejected() {
        assertTrue(planner.createPlan("Set alarm 25:90").isFailure)
        assertTrue(planner.createPlan("Set alarm tomorrow morning").isFailure)
        assertTrue(planner.createPlan("Set reminder 8:60 for class").isFailure)
    }
}
