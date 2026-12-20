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
    fun rejectsUnexpectedRootFieldsInsteadOfIgnoringPossibleToolDirectives() {
        PlanParser.parse(
            """{"summary":"Open settings","steps":[{"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"Open settings"}],"limitations":[],"tool_call":{"name":"send_message"}}"""
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnexpectedStepFieldsInsteadOfIgnoringPossibleToolDirectives() {
        PlanParser.parse(
            """{"summary":"Open settings","steps":[{"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"Open settings","execute_immediately":true}],"limitations":[]}"""
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNestedObjectValuesOutsideTheSharedPlanContract() {
        PlanParser.parse(
            """{"summary":"Open Maps","steps":[{"capability":"OPEN_SUPPORTED_APP","target":null,"value":{"package_name":"com.google.android.apps.maps"},"rationale":"Open the selected app"}],"limitations":[]}"""
        )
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
    fun resolvesEarlierStepDependenciesAndRoundTripsThem() {
        val plan = PlanParser.parse(
            """{"summary":"Prepare and save","steps":[
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"Open settings"},
              {"capability":"SAVE_LOCAL_NOTE","target":null,"value":"Save after settings are checked","rationale":"Save the note","depends_on":[0]}
            ],"limitations":[]}"""
        )
        assertEquals(plan.steps[0].id, plan.steps[1].dependsOn.single())
        val restored = PlanParser.decode(PlanParser.encode(plan))
        assertEquals(plan.steps[1].dependsOn, restored.steps[1].dependsOn)
        assertEquals(PlanParser.approvalHash(plan), PlanParser.approvalHash(restored))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsForwardStepDependencies() {
        PlanParser.parse(
            """{"summary":"Invalid order","steps":[
              {"capability":"SAVE_LOCAL_NOTE","target":null,"value":"Save","rationale":"First but depends on next","depends_on":[1]},
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"Later"}
            ],"limitations":[]}"""
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateStepDependencies() {
        PlanParser.parse(
            """{"summary":"Duplicate dependency","steps":[
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"First"},
              {"capability":"SAVE_LOCAL_NOTE","target":null,"value":"Save","rationale":"Second","depends_on":[0,0]}
            ],"limitations":[]}"""
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonIntegerDependencyIndexes() {
        PlanParser.parse(
            """{"summary":"Invalid dependency","steps":[
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"First"},
              {"capability":"SAVE_LOCAL_NOTE","target":null,"value":"Save","rationale":"Second","depends_on":[0.5]}
            ],"limitations":[]}"""
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOverflowedDependencyIndexes() {
        PlanParser.parse(
            """{"summary":"Invalid dependency","steps":[
              {"capability":"OPEN_SETTINGS","target":null,"value":null,"rationale":"First"},
              {"capability":"SAVE_LOCAL_NOTE","target":null,"value":"Save","rationale":"Second","depends_on":[4294967296]}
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

    @Test
    fun opensOnlyAnExplicitlySupportedAndroidApp() {
        val plan = PlanParser.parse(
            """{"summary":"Open Maps","steps":[{"capability":"OPEN_SUPPORTED_APP","target":null,"value":"{\"package_name\":\"com.google.android.apps.maps\"}","rationale":"Open the selected app"}],"limitations":[]}"""
        )
        assertEquals("Open Google Maps", plan.steps.single().target)
        assertEquals(RiskLevel.LOW, plan.steps.single().risk)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsArbitraryPackageLaunch() {
        PlanParser.parse(
            """{"summary":"Open a package","steps":[{"capability":"OPEN_SUPPORTED_APP","target":null,"value":"{\"package_name\":\"com.example.unknown\"}","rationale":"Open app"}],"limitations":[]}"""
        )
    }

    @Test
    fun preparesAnEmailDraftWithoutSendingIt() {
        val plan = PlanParser.parse(
            """{"summary":"Prepare email","steps":[{"capability":"COMPOSE_EMAIL","target":null,"value":"{\"to\":\"person@example.com\",\"subject\":\"Meeting\",\"body\":\"See you soon\"}","rationale":"Prepare a draft"}],"limitations":[]}"""
        )
        assertEquals(RiskLevel.MEDIUM, plan.steps.single().risk)
        assertTrue(PlanParser.displayValue(plan.steps.single()).contains("person@example.com"))
        assertTrue(PlanParser.displayValue(plan.steps.single()).contains("Meeting"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidEmailAddress() {
        PlanParser.parse(
            """{"summary":"Prepare email","steps":[{"capability":"COMPOSE_EMAIL","target":null,"value":"{\"to\":\"not-an-email\",\"subject\":\"Hi\",\"body\":\"Hello\"}","rationale":"Prepare draft"}],"limitations":[]}"""
        )
    }

    @Test
    fun createsCalendarEventDraftWithValidatedTimes() {
        val start = System.currentTimeMillis() + 60L * 60L * 1000L
        val end = start + 30L * 60L * 1000L
        val plan = PlanParser.parse(
            """{"summary":"Create event","steps":[{"capability":"CREATE_CALENDAR_EVENT","target":null,"value":"{\"title\":\"Project meeting\",\"start_at_ms\":$start,\"end_at_ms\":$end,\"location\":\"Office\",\"description\":\"Planning\"}","rationale":"Prepare event"}],"limitations":[]}"""
        )
        assertEquals(RiskLevel.MEDIUM, plan.steps.single().risk)
        assertTrue(PlanParser.displayValue(plan.steps.single()).contains("Project meeting"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsCalendarEventWithEndBeforeStart() {
        val start = System.currentTimeMillis() + 60L * 60L * 1000L
        val end = start - 60_000L
        PlanParser.parse(
            """{"summary":"Create event","steps":[{"capability":"CREATE_CALENDAR_EVENT","target":null,"value":"{\"title\":\"Invalid event\",\"start_at_ms\":$start,\"end_at_ms\":$end}","rationale":"Prepare event"}],"limitations":[]}"""
        )
    }

    @Test
    fun preparesAlarmInTheClockApp() {
        val plan = PlanParser.parse(
            """{"summary":"Set alarm","steps":[{"capability":"SET_ALARM","target":null,"value":"{\"hour\":7,\"minute\":30,\"message\":\"Wake up\"}","rationale":"Prepare alarm"}],"limitations":[]}"""
        )
        assertEquals(RiskLevel.MEDIUM, plan.steps.single().risk)
        assertTrue(PlanParser.displayValue(plan.steps.single()).contains("07:30"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidAlarmTime() {
        PlanParser.parse(
            """{"summary":"Set alarm","steps":[{"capability":"SET_ALARM","target":null,"value":"{\"hour\":25,\"minute\":90,\"message\":\"Wake up\"}","rationale":"Prepare alarm"}],"limitations":[]}"""
        )
    }

    @Test
    fun preparesMapsSearchHandoff() {
        val plan = PlanParser.parse(
            """{"summary":"Find a location","steps":[{"capability":"OPEN_MAPS_SEARCH","target":null,"value":"{\"query\":\"Lagos airport\"}","rationale":"Find the place"}],"limitations":[]}"""
        )
        assertEquals("Search Maps for: Lagos airport", plan.steps.single().target)
        assertEquals(RiskLevel.MEDIUM, plan.steps.single().risk)
    }
}
