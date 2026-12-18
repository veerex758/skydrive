package com.skydive.agent.files

import java.nio.charset.StandardCharsets

/** Bounds editable documents before touching private storage. */
object PrivateTextDocumentPolicy {
    private val editableExtensions = setOf("txt", "md", "csv")
    const val MAX_DOCUMENT_BYTES = 1L * 1024L * 1024L

    fun isEditableName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in editableExtensions

    fun normalizeName(rawName: String): String {
        val clean = rawName.trim().ifBlank { "document" }
        val withExtension = if (clean.substringAfterLast('.', "").isBlank()) "$clean.txt" else clean
        require(isEditableName(withExtension)) {
            "Editable documents must use a .txt, .md or .csv extension."
        }
        return withExtension
    }

    fun encode(content: String): ByteArray {
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size.toLong() <= MAX_DOCUMENT_BYTES) {
            "Text documents are limited to 1 MB."
        }
        return bytes
    }
}
