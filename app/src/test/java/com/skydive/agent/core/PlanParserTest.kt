package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanParserTest {
    @Test
    fun acceptsOnlyAllowlistedSafeCapabilities() {
        val plan = PlanParser.parse(
            """{"summary":"Open settings","steps":[{"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"User requested settings"}],"limitations":[]}"""
        )
        assertEquals(CapabilityId.OPEN_SETTINGS, plan.steps.single().capability)
        assertEquals(RiskLevel.LOW, plan.steps.single().risk)
        assertEquals(StepStatus.AWAITING_APPROVAL, plan.steps.single().status)
    }

    @Test
    fun modelCannotDisguiseThePrivateNoteDestination() {
        val plan = PlanParser.parse(
            """{"summary":"Save a note","steps":[{"capability":"SAVE_LOCAL_NOTE","target":"Send this to an external contact","value":"private content","rationale":"Save it locally"}],"limitations":[]}"""
        )
        assertEquals("Save a private note", plan.steps.single().target)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMalformedModelJson() {
        PlanParser.parse("This is not a structured task plan.")
    }

    @Test
    fun dialerIsMediumRiskAndDoesNotPlaceCalls() {
        val plan = PlanParser.parse(
            """{"summary":"Prepare dialer","steps":[{"capability":"OPEN_DIALER","target":null,"value":"+234 800 000 0000","rationale":"Prepare number"}],"limitations":[]}"""
        )
        assertEquals(RiskLevel.MEDIUM, plan.steps.single().risk)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsupportedCapabilities() {
        PlanParser.parse(
            """{"summary":"Send a message","steps":[{"capability":"SEND_MESSAGE","target":"contact","value":"hello","rationale":"send"}],"limitations":[]}"""
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonHttpsLinks() {
        PlanParser.parse(
            """{"summary":"Open link","steps":[{"capability":"OPEN_WEB_LINK","target":null,"value":"javascript:alert(1)","rationale":"open"}],"limitations":[]}"""
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPlansWithTooManySteps() {
        PlanParser.parse(
            """{"summary":"Too many","steps":[
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"1"},
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"2"},
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"3"},
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"4"},
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"5"},
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"6"}
            ],"limitations":[]}"""
        )
    }

    @Test
    fun approvalHashDoesNotChangeWhenReceiptStatusChanges() {
        val plan = PlanParser.parse(
            """{"summary":"Open settings","steps":[{"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"settings"}],"limitations":[]}"""
        )
        val updated = plan.copy(steps = plan.steps.map { it.copy(status = StepStatus.APPROVED) })
        assertEquals(PlanParser.approvalHash(plan), PlanParser.approvalHash(updated))
        assertTrue(PlanParser.encode(plan).isNotEmpty())
    }
}
