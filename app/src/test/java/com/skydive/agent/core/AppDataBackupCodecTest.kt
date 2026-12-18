package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.json.JSONObject

class AppDataBackupCodecTest {
    private fun snapshot() = AppDataBackupSnapshot(
        exportedAt = 100L,
        tasks = listOf(
            PortableTaskRecord(
                request = "Save a local note",
                encodedPlan = PlanParser.encode(
                    TaskPlan(
                        summary = "Save a local note",
                        steps = listOf(
                            PlanStep(
                                id = "step-1",
                                capability = CapabilityId.SAVE_LOCAL_NOTE,
                                target = "Private note",
                                value = "Backup-safe note",
                                rationale = "Save only after approval.",
                                risk = RiskLevel.LOW
                            )
                        ),
                        limitations = emptyList()
                    )
                ),
                state = TaskState.NEEDS_REVIEW.name,
                createdAt = 10L,
                updatedAt = 20L
            )
        ),
        notes = listOf(PortableNoteRecord("A private note", 30L)),
        memories = listOf(
            PortableMemoryRecord(
                MemoryCategory.PROJECT.name,
                "Current project",
                "Work on SpaceDrive.",
                40L,
                50L
            )
        )
    )

    @Test
    fun schemaRoundTripsTasksNotesAndMemories() {
        val original = snapshot()
        val decoded = AppDataBackupCodec.decode(AppDataBackupCodec.encode(original))

        assertEquals(original.exportedAt, decoded.exportedAt)
        assertEquals(original.tasks, decoded.tasks)
        assertEquals(original.notes, decoded.notes)
        assertEquals(original.memories, decoded.memories)
    }

    @Test
    fun payloadContainsOnlyTheExplicitPortableDataAllowlist() {
        val json = String(AppDataBackupCodec.encode(snapshot()), Charsets.UTF_8)

        assertTrue(json.contains("\"tasks\""))
        assertTrue(json.contains("\"notes\""))
        assertTrue(json.contains("\"memories\""))
        assertFalse(json.contains("access_token"))
        assertFalse(json.contains("refresh_token"))
        assertFalse(json.contains("secure_settings"))
        assertFalse(json.contains("audit_events"))
        assertFalse(json.contains("sync_key"))
        assertFalse(json.contains("device_id"))
        assertFalse(json.contains("keystore"))
    }

    @Test
    fun rejectsUnknownRootAndRecordFields() {
        val rootWithSecret = String(AppDataBackupCodec.encode(snapshot()), Charsets.UTF_8)
            .replace(
                "\"schema_version\":1",
                "\"schema_version\":1,\"access_token\":\"should-not-be-imported\""
            )
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.decode(rootWithSecret.toByteArray(Charsets.UTF_8))
        }

        val taskWithSecret = String(AppDataBackupCodec.encode(snapshot()), Charsets.UTF_8)
            .replace(
                "\"request\":\"Save a local note\"",
                "\"request\":\"Save a local note\",\"refresh_token\":\"secret\""
            )
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.decode(taskWithSecret.toByteArray(Charsets.UTF_8))
        }
    }

    @Test
    fun unsupportedSchemaVersionIsRejected() {
        val json = String(AppDataBackupCodec.encode(snapshot()), Charsets.UTF_8)
            .replace("\"schema_version\":1", "\"schema_version\":999")

        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.decode(json.toByteArray(Charsets.UTF_8))
        }
    }

    @Test
    fun invalidTaskStateAndPlanAreRejected() {
        val base = snapshot()
        val badState = base.copy(tasks = base.tasks.map { it.copy(state = "RUNNING_UNKNOWN") })
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.encode(badState)
        }

        val badPlan = base.copy(tasks = base.tasks.map { it.copy(encodedPlan = "{not-a-plan}") })
        assertThrows(Exception::class.java) {
            AppDataBackupCodec.encode(badPlan)
        }
    }

    @Test
    fun rejectsUnknownFieldsAndInvalidActionPayloadsInsideSavedPlans() {
        val originalPlan = snapshot().tasks.single().encodedPlan

        val unknownRootField = JSONObject(originalPlan)
            .put("untrusted", "field")
            .toString()
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.encode(
                snapshot().copy(tasks = snapshot().tasks.map {
                    it.copy(encodedPlan = unknownRootField)
                })
            )
        }

        val unknownStepField = JSONObject(originalPlan).apply {
            getJSONArray("steps").getJSONObject(0).put("untrusted", "field")
        }.toString()
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.encode(
                snapshot().copy(tasks = snapshot().tasks.map {
                    it.copy(encodedPlan = unknownStepField)
                })
            )
        }

        val invalidNotePayload = JSONObject(originalPlan).apply {
            getJSONArray("steps").getJSONObject(0).put("value", "")
        }.toString()
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.encode(
                snapshot().copy(tasks = snapshot().tasks.map {
                    it.copy(encodedPlan = invalidNotePayload)
                })
            )
        }
    }

    @Test
    fun invalidForwardOrDuplicateDependenciesAreRejected() {
        val validPlan = PlanParser.decode(snapshot().tasks.single().encodedPlan)
        val first = validPlan.steps.single()
        val second = first.copy(id = "step-2", dependsOn = listOf("step-1"))
        val forwardPlan = PlanParser.encode(validPlan.copy(steps = listOf(
            first.copy(dependsOn = listOf("step-2")),
            second
        )))
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.encode(
                snapshot().copy(tasks = snapshot().tasks.map { it.copy(encodedPlan = forwardPlan) })
            )
        }

        val duplicateDependencyPlan = PlanParser.encode(validPlan.copy(
            steps = listOf(first, second.copy(dependsOn = listOf("step-1", "step-1")))
        ))
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.encode(
                snapshot().copy(tasks = snapshot().tasks.map { it.copy(encodedPlan = duplicateDependencyPlan) })
            )
        }
    }

    @Test
    fun invalidMemoryCategoryAndOversizedNotesAreRejected() {
        val badCategory = snapshot().copy(
            memories = snapshot().memories.map { it.copy(category = "TOKEN") }
        )
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.encode(badCategory)
        }

        val oversizedNote = snapshot().copy(
            notes = listOf(PortableNoteRecord("x".repeat(4_001), 30L))
        )
        assertThrows(IllegalArgumentException::class.java) {
            AppDataBackupCodec.encode(oversizedNote)
        }
    }
}
