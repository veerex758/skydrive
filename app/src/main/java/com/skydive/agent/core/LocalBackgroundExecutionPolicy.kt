package com.skydive.agent.core

/**
 * Restricts unattended execution to a bounded, local, database-only action.
 * Every action that launches another app or communicates externally remains foreground-only.
 */
object LocalBackgroundExecutionPolicy {
    const val MAX_NOTE_CHARS = 4_000

    fun isAllowed(capability: CapabilityId): Boolean =
        capability == CapabilityId.SAVE_LOCAL_NOTE

    fun deterministicNoteId(taskId: String, stepId: String): String =
        "agent-note:$taskId:$stepId"

    fun isValidNote(value: String?): Boolean =
        !value.isNullOrBlank() && value.length <= MAX_NOTE_CHARS
}
