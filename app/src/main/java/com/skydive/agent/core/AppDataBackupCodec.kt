package com.skydive.agent.core

import java.nio.charset.StandardCharsets
import org.json.JSONArray
import org.json.JSONObject

/** Versioned allowlist codec. It intentionally excludes account, device-key, audit and model data. */
object AppDataBackupCodec {
    const val SCHEMA_VERSION = 1
    const val MAX_TASKS = 1_000
    const val MAX_NOTES = 2_000
    const val MAX_MEMORIES = 500
    const val MAX_PLAINTEXT_BYTES = 20L * 1024L * 1024L
    private const val MAX_REQUEST_CHARS = 4_000
    private const val MAX_ENCODED_PLAN_CHARS = 32_000
    private const val MAX_NOTE_CHARS = 4_000
    private const val MAX_MEMORY_TITLE_CHARS = 100
    private const val MAX_MEMORY_CONTENT_CHARS = 2_000

    fun validateSnapshot(snapshot: AppDataBackupSnapshot) {
        validate(snapshot)
    }

    fun encode(snapshot: AppDataBackupSnapshot): ByteArray {
        validate(snapshot)
        val json = JSONObject()
            .put("schema", "spacedrive.app-data-backup.v1")
            .put("schema_version", SCHEMA_VERSION)
            .put("exported_at", snapshot.exportedAt)
            .put("tasks", JSONArray().also { array ->
                snapshot.tasks.forEach { task ->
                    array.put(
                        JSONObject()
                            .put("request", task.request)
                            .put("plan", task.encodedPlan)
                            .put("state", task.state)
                            .put("created_at", task.createdAt)
                            .put("updated_at", task.updatedAt)
                    )
                }
            })
            .put("notes", JSONArray().also { array ->
                snapshot.notes.forEach { note ->
                    array.put(
                        JSONObject()
                            .put("text", note.text)
                            .put("created_at", note.createdAt)
                    )
                }
            })
            .put("memories", JSONArray().also { array ->
                snapshot.memories.forEach { memory ->
                    array.put(
                        JSONObject()
                            .put("category", memory.category)
                            .put("title", memory.title)
                            .put("content", memory.content)
                            .put("created_at", memory.createdAt)
                            .put("updated_at", memory.updatedAt)
                    )
                }
            })
        val bytes = json.toString().toByteArray(StandardCharsets.UTF_8)
        require(bytes.size.toLong() <= MAX_PLAINTEXT_BYTES) {
            "Application data backup exceeds the 20 MB limit."
        }
        return bytes
    }

    private fun requireExactKeys(value: JSONObject, expected: Set<String>) {
        val actual = value.keys().asSequence().toSet()
        require(actual == expected) {
            "The application-data backup contains unsupported fields."
        }
    }

    fun decode(bytes: ByteArray): AppDataBackupSnapshot {
        require(bytes.isNotEmpty() && bytes.size.toLong() <= MAX_PLAINTEXT_BYTES) {
            "Application data backup is empty or exceeds the 20 MB limit."
        }
        val root = JSONObject(String(bytes, StandardCharsets.UTF_8))
        requireExactKeys(root, setOf("schema", "schema_version", "exported_at", "tasks", "notes", "memories"))
        require(root.getString("schema") == "spacedrive.app-data-backup.v1" &&
            root.getInt("schema_version") == SCHEMA_VERSION
        ) {
            "This SpaceDrive application-data backup version is not supported."
        }
        val tasksJson = root.getJSONArray("tasks")
        val notesJson = root.getJSONArray("notes")
        val memoriesJson = root.getJSONArray("memories")
        require(tasksJson.length() <= MAX_TASKS &&
            notesJson.length() <= MAX_NOTES &&
            memoriesJson.length() <= MAX_MEMORIES
        ) {
            "The application-data backup contains too many records."
        }
        val snapshot = AppDataBackupSnapshot(
            exportedAt = root.getLong("exported_at"),
            tasks = List(tasksJson.length()) { index ->
                val item = tasksJson.getJSONObject(index)
                requireExactKeys(item, setOf("request", "plan", "state", "created_at", "updated_at"))
                PortableTaskRecord(
                    request = item.getString("request"),
                    encodedPlan = item.getString("plan"),
                    state = item.getString("state"),
                    createdAt = item.getLong("created_at"),
                    updatedAt = item.getLong("updated_at")
                )
            },
            notes = List(notesJson.length()) { index ->
                val item = notesJson.getJSONObject(index)
                requireExactKeys(item, setOf("text", "created_at"))
                PortableNoteRecord(
                    text = item.getString("text"),
                    createdAt = item.getLong("created_at")
                )
            },
            memories = List(memoriesJson.length()) { index ->
                val item = memoriesJson.getJSONObject(index)
                requireExactKeys(item, setOf("category", "title", "content", "created_at", "updated_at"))
                PortableMemoryRecord(
                    category = item.getString("category"),
                    title = item.getString("title"),
                    content = item.getString("content"),
                    createdAt = item.getLong("created_at"),
                    updatedAt = item.getLong("updated_at")
                )
            }
        )
        validate(snapshot)
        return snapshot
    }

    private fun validate(snapshot: AppDataBackupSnapshot) {
        require(snapshot.exportedAt > 0L) { "Backup timestamp is invalid." }
        require(snapshot.tasks.size <= MAX_TASKS) { "The backup contains too many tasks." }
        require(snapshot.notes.size <= MAX_NOTES) { "The backup contains too many private notes." }
        require(snapshot.memories.size <= MAX_MEMORIES) { "The backup contains too many saved memories." }

        snapshot.tasks.forEach { task ->
            require(task.request.isNotBlank() && task.request.length <= MAX_REQUEST_CHARS) {
                "A task request in the backup is invalid."
            }
            require(task.encodedPlan.isNotBlank() && task.encodedPlan.length <= MAX_ENCODED_PLAN_CHARS) {
                "A task plan in the backup is invalid."
            }
            TaskState.valueOf(task.state)
            val plan = PlanParser.validateBackupPlan(task.encodedPlan)
            require(
                plan.summary.isNotBlank() &&
                    plan.summary.length <= 240 &&
                    plan.steps.size in 1..5 &&
                    plan.limitations.size <= 5
            ) {
                "A task plan in the backup is outside the supported bounds."
            }
            require(plan.steps.map { it.id }.distinct().size == plan.steps.size) {
                "A task in the backup contains duplicate step IDs."
            }
            plan.steps.forEachIndexed { index, step ->
                require(
                    step.id.isNotBlank() &&
                        step.id.length <= 80 &&
                        step.target.isNotBlank() &&
                        step.target.length <= 512 &&
                        step.rationale.isNotBlank() &&
                        step.rationale.length <= 500 &&
                        (step.value?.length ?: 0) <= 4_000 &&
                        (step.resultMessage?.length ?: 0) <= 240
                ) {
                    "A task step in the backup contains invalid content."
                }
                require(step.dependsOn.distinct().size == step.dependsOn.size &&
                    step.dependsOn.all { dependencyId ->
                        plan.steps.indexOfFirst { it.id == dependencyId } in 0 until index
                    }
                ) {
                    "A task in the backup contains an invalid step dependency."
                }
            }
            require(task.createdAt > 0L && task.updatedAt >= task.createdAt) {
                "A task timestamp in the backup is invalid."
            }
        }
        snapshot.notes.forEach { note ->
            require(note.text.isNotBlank() && note.text.length <= MAX_NOTE_CHARS) {
                "A private note in the backup is invalid."
            }
            require(note.createdAt > 0L) { "A private note timestamp is invalid." }
        }
        snapshot.memories.forEach { memory ->
            MemoryCategory.valueOf(memory.category)
            require(memory.title.isNotBlank() && memory.title.length <= MAX_MEMORY_TITLE_CHARS) {
                "A saved-memory title in the backup is invalid."
            }
            require(memory.content.isNotBlank() && memory.content.length <= MAX_MEMORY_CONTENT_CHARS) {
                "Saved-memory content in the backup is invalid."
            }
            require(memory.createdAt > 0L && memory.updatedAt >= memory.createdAt) {
                "A saved-memory timestamp in the backup is invalid."
            }
        }
    }
}
