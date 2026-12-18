package com.skydive.agent.core

data class PortableTaskRecord(
    val request: String,
    val encodedPlan: String,
    val state: String,
    val createdAt: Long,
    val updatedAt: Long
)

data class PortableNoteRecord(
    val text: String,
    val createdAt: Long
)

data class PortableMemoryRecord(
    val category: String,
    val title: String,
    val content: String,
    val createdAt: Long,
    val updatedAt: Long
)

data class AppDataBackupSnapshot(
    val exportedAt: Long,
    val tasks: List<PortableTaskRecord>,
    val notes: List<PortableNoteRecord>,
    val memories: List<PortableMemoryRecord>
)

data class AppDataBackupResult(
    val taskCount: Int,
    val noteCount: Int,
    val memoryCount: Int,
    val totalPlaintextBytes: Long
)

data class RestoredAppDataCounts(
    val taskCount: Int,
    val noteCount: Int,
    val memoryCount: Int
)
