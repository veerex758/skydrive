package com.skydive.agent.core

import java.text.Normalizer
import java.util.Locale
import kotlin.math.ln
import kotlin.math.roundToInt

enum class MemoryCategory(val label: String) {
    PREFERENCE("Preference"),
    PROJECT("Project"),
    FACT("Fact"),
    INSTRUCTION("Instruction")
}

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
    private const val MAX_QUERY_TERMS = 20
    private const val MAX_TERM_FREQUENCY = 3

    fun search(query: String, records: List<LocalMemoryRecord>, limit: Int = 5): List<LocalMemoryHit> {
        require(limit in 1..20) { "Memory search limit must be between 1 and 20." }
        val terms = tokens(query).filterNot { it in ignoredTerms }.distinct().take(MAX_QUERY_TERMS)
        if (terms.isEmpty()) return emptyList()

        // Duplicate IDs cannot multiply a record's influence in the ranking.
        val documents = records.asSequence()
            .filter { it.id.isNotBlank() }
            .groupBy { it.id }
            .values
            .map { copies -> copies.maxBy { it.updatedAt } }
        if (documents.isEmpty()) return emptyList()

        val indexed = documents.map { record ->
            val titleTokens = tokens(record.title)
            val contentTokens = tokens(record.content)
            IndexedRecord(
                source = record,
                titleCounts = titleTokens.groupingBy { it }.eachCount(),
                contentCounts = contentTokens.groupingBy { it }.eachCount(),
                normalizedTitle = normalize(record.title)
            )
        }
        val documentFrequency = terms.associateWith { term ->
            indexed.count { doc ->
                (doc.titleCounts[term] ?: 0) > 0 || (doc.contentCounts[term] ?: 0) > 0
            }
        }
        val phrase = normalize(query)

        return indexed.mapNotNull { document ->
            var score = 0.0
            for (term in terms) {
                val titleFrequency = (document.titleCounts[term] ?: 0).coerceAtMost(MAX_TERM_FREQUENCY)
                val contentFrequency = (document.contentCounts[term] ?: 0).coerceAtMost(MAX_TERM_FREQUENCY)
                if (titleFrequency == 0 && contentFrequency == 0) continue
                val df = documentFrequency[term] ?: 0
                val idf = (1.0 + ln((indexed.size + 1.0) / (df + 1.0))).coerceIn(1.0, 4.0)
                score += idf * (titleFrequency * 5 + contentFrequency)
            }
            if (phrase.isNotBlank() && document.normalizedTitle.contains(phrase)) score += 8.0
            else if (phrase.isNotBlank() && normalize(document.source.content).contains(phrase)) score += 3.0
            if (score <= 0.0) return@mapNotNull null

            LocalMemoryHit(
                id = document.source.id,
                kind = document.source.kind.take(40),
                title = document.source.title.take(100),
                excerpt = excerpt(document.source.content, terms),
                updatedAt = document.source.updatedAt,
                score = score.roundToInt()
            )
        }.sortedWith(
            compareByDescending<LocalMemoryHit> { it.score }
                .thenByDescending { it.updatedAt }
                .thenBy { it.id }
        ).take(limit)
    }

    fun buildContext(query: String, records: List<LocalMemoryRecord>, limit: Int = 5, maxCharacters: Int = 2_000): String {
        require(maxCharacters in 256..4_000) { "Memory context must be between 256 and 4,000 characters." }
        return search(query, records, limit).joinToString("\n") { hit ->
            "[" + hit.kind + "] " + hit.title + ": " + hit.excerpt
        }.take(maxCharacters)
    }

    private data class IndexedRecord(
        val source: LocalMemoryRecord,
        val titleCounts: Map<String, Int>,
        val contentCounts: Map<String, Int>,
        val normalizedTitle: String
    )

    private fun normalize(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun tokens(value: String): List<String> =
        tokenPattern.findAll(normalize(value)).map { it.value }.toList()

    private fun excerpt(content: String, terms: List<String>): String {
        val clean = content.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= 420) return clean
        // Use offsets from the original string when slicing it. NFKC can expand
        // compatibility characters, so normalized-string indexes are not valid
        // UTF-16 offsets into the original note.
        val firstMatch = terms.map { clean.indexOf(it, ignoreCase = true) }
            .filter { it >= 0 }
            .minOrNull() ?: 0
        val start = (firstMatch - 120).coerceAtLeast(0)
        val end = (start + 420).coerceAtMost(clean.length)
        return (if (start > 0) "…" else "") + clean.substring(start, end) +
            if (end < clean.length) "…" else ""
    }
}
