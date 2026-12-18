package com.skydive.agent.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMemorySearchTest {
    @Test
    fun searchRanksMatchingTitleAndContentLocally() {
        val records = listOf(
            LocalMemoryRecord("note-1", "private note", "Private note", "Supplier email is procurement@example.test", 10),
            LocalMemoryRecord("task-1", "task", "Geometry practice", "Study triangles and angles", 20),
            LocalMemoryRecord("task-2", "task", "Supplier follow-up", "Confirm supplier email before procurement", 5)
        )

        val hits = LocalMemorySearch.search("supplier email", records)

        assertEquals("task-2", hits.first().id)
        assertEquals("note-1", hits[1].id)
    }

    @Test
    fun searchDoesNotReturnUnrelatedRecordsOrEmptyQueryResults() {
        val records = listOf(
            LocalMemoryRecord("note-1", "private note", "Travel", "Plan a trip to Lagos", 10)
        )

        assertTrue(LocalMemorySearch.search("database migration", records).isEmpty())
        assertTrue(LocalMemorySearch.search("the and with", records).isEmpty())
        assertTrue(LocalMemorySearch.search("", records).isEmpty())
    }

    @Test
    fun contextIsBoundedAndContainsOnlyMatchingRecords() {
        val records = listOf(
            LocalMemoryRecord("note-1", "private note", "Supplier", "Supplier reference: " + "x".repeat(1_000), 10),
            LocalMemoryRecord("note-2", "private note", "Unrelated", "A holiday checklist", 20)
        )

        val context = LocalMemorySearch.buildContext("supplier", records, maxCharacters = 300)

        assertTrue(context.contains("Supplier"))
        assertTrue(context.length <= 300)
        assertTrue(!context.contains("holiday"))
    }
}
