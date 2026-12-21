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
    fun duplicateIdsCannotMultiplyMemoryInfluence() {
        val older = LocalMemoryRecord("same", "fact", "Project Alpha", "A private project note", 10)
        val newer = LocalMemoryRecord("same", "fact", "Project Alpha updated", "Latest project note", 20)
        val hits = LocalMemorySearch.search("project alpha", listOf(older, newer, newer))
        assertEquals(1, hits.size)
        assertEquals("Project Alpha updated", hits.single().title)
    }

    @Test
    fun normalizationAndPhraseMatchAreStableAcrossUnicodeAndCase() {
        val records = listOf(
            LocalMemoryRecord("one", "project", "Ａｌｐｈａ Project", "Planning context", 1),
            LocalMemoryRecord("two", "fact", "Other", "An unrelated entry", 2)
        )
        val hits = LocalMemorySearch.search("alpha project", records)
        assertEquals("one", hits.single().id)
    }

    @Test
    fun excerptUsesOriginalOffsetsWhenNfkcExpandsCompatibilityCharacters() {
        val content = "ﬃ".repeat(400) + " target " + "z".repeat(500)
        val hit = LocalMemorySearch.search(
            "target",
            listOf(LocalMemoryRecord("unicode", "note", "Long Unicode note", content, 1))
        ).single()

        assertTrue(hit.excerpt.contains("target"))
        assertTrue(hit.excerpt.length <= 422)
    }

    @Test
    fun repeatedTermFrequencyIsBoundedAndRareMatchingTermsStillCount() {
        val records = listOf(
            LocalMemoryRecord("repeated", "note", "General", ("common ".repeat(200)) + " unrelated detail", 1),
            LocalMemoryRecord("exact", "project", "RareToken project", "common context", 2)
        )
        val hits = LocalMemorySearch.search("common raretoken", records)
        assertEquals("exact", hits.first().id)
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
