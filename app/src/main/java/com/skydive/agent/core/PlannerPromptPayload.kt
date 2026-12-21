package com.skydive.agent.core

import org.json.JSONObject

/**
 * Encodes user-controlled and retrieved text as data for a planner prompt.
 * This reduces delimiter spoofing; deterministic validation and approval
 * remain the actual security boundary.
 */
object PlannerPromptPayload {
    fun encode(userRequest: String, privateLocalMemory: String = ""): String =
        JSONObject()
            .put("user_request", userRequest)
            .put("private_local_memory", privateLocalMemory)
            .toString()
}
