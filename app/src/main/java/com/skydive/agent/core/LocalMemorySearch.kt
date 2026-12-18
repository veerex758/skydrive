package com.skydive.agent.core

import java.util.Locale

enum class MemoryCategory(val label: String) {
    PREFERENCE("Preference"),
    PROJECT("Project"),
    FACT("Fact"),
    INSTRUCTION("Instruction")
}

/** A local-only record used to build relevant context without uploading private memory. */
data class LocalMemoryRecord(
    val id: String,
    val kind: String,
    val title: String,
    val content: String,
    val updatedAt: Long
)

data class LocalMemoryHit(
    val id: String,
    val kind: String,
    val title: String,
    val excerpt: String,
    val updatedAt: Long,
    val score: Int
)

object LocalMemorySearch {
    private val tokenPattern = Regex("[\\p{L}\\p{N}]{2,}")
    private val ignoredTerms = setOf(
        "about", "after", "again", "also", "and", "are", "but", "for", "from",
        "have", "help", "how", "into", "just", "make", "need", "please", "that",
        "the", "their", "them", "there", "this", "want", "what", "when", "where",
        "with", "would", "you", "your"
    )

    fun search(
        query: String,
        records: List<LocalMemoryRecord>,
        limit: Int = 5
    ): List<LocalMemoryHit> {
        require(limit in 1..20) { "Memory search limit must be between 1 and 20." }
        val terms = tokens(query).filterNot { it in ignoredTerms }.distinct()
        if (terms.isEmpty()) return emptyList()

        return records.mapNotNull { record ->
            val titleTokens = tokens(record.title)
            val contentTokens = tokens(record.content)
            val titleCounts = titleTokens.groupingBy { it }.eachCount()
            val contentCounts = contentTokens.groupingBy { it }.eachCount()
            val score = terms.sumOf { term ->
                (titleCounts[term] ?: 0) * 5 + (contentCounts[term] ?: 0)
            }
            if (score == 0) return@mapNotNull null

            LocalMemoryHit(
                id = record.id,
                kind = record.kind,
                title = record.title.take(100),
                excerpt = excerpt(record.content, terms),
                updatedAt = record.updatedAt,
                score = score
            )
        }.sortedWith(
            compareByDescending<LocalMemoryHit> { it.score }
                .thenByDescending { it.updatedAt }
                .thenBy { it.id }
        ).take(limit)
    }

    fun buildContext(
        query: String,
        records: List<LocalMemoryRecord>,
        limit: Int = 5,
        maxCharacters: Int = 2_000
    ): String {
        require(maxCharacters in 256..4_000) { "Memory context must be between 256 and 4,000 characters." }
        val lines = search(query, records, limit).map { hit ->
            "[${hit.kind}] ${hit.title}: ${hit.excerpt}"
        }
        return lines.joinToString("\n").take(maxCharacters)
    }

    private fun tokens(value: String): List<String> =
        tokenPattern.findAll(value.lowercase(Locale.ROOT)).map { it.value }.toList()

    private fun excerpt(content: String, terms: List<String>): String {
        val clean = content.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= 420) return clean
        val lower = clean.lowercase(Locale.ROOT)
        val firstMatch = terms.map { lower.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: 0
        val start = (firstMatch - 120).coerceAtLeast(0)
        val end = (start + 420).coerceAtMost(clean.length)
        return (if (start > 0) "…" else "") + clean.substring(start, end) +
            if (end < clean.length) "…" else ""
    }
}
