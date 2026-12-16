package com.skydive.agent.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.util.UUID

object PlanParser {
    private const val MAX_STEPS = 5
    private const val MAX_TEXT = 4000

    fun parse(modelText: String): TaskPlan {
        val root = JSONObject(extractJson(modelText))
        val summary = root.optString("summary").trim()
        require(summary.isNotBlank() && summary.length <= 240) { "Plan summary is invalid." }

        val rawSteps = root.optJSONArray("steps")
            ?: throw IllegalArgumentException("The model did not return a steps array.")
        require(rawSteps.length() in 1..MAX_STEPS) { "Plans must contain between 1 and 5 steps." }

        val steps = ArrayList<PlanStep>(rawSteps.length())
        for (index in 0 until rawSteps.length()) {
            val raw = rawSteps.optJSONObject(index)
                ?: throw IllegalArgumentException("Plan step " + (index + 1) + " is not an object.")
            val capabilityName = raw.optString("capability")
            val capability = try {
                CapabilityId.valueOf(capabilityName)
            } catch (_: Exception) {
                throw IllegalArgumentException("Unsupported capability: " + capabilityName)
            }
            val rationale = raw.optString("rationale").trim().take(240)
            val value = raw.optString("value").takeIf { it.isNotBlank() && it != "null" }
            val target = validateTarget(capability, raw.optString("target"), value)
            val risk = if (capability == CapabilityId.OPEN_DIALER) RiskLevel.MEDIUM else RiskLevel.LOW

            steps += PlanStep(
                id = UUID.randomUUID().toString(),
                capability = capability,
                target = target,
                value = validateValue(capability, value),
                rationale = rationale.ifBlank { "Requested operation." },
                risk = risk
            )
        }

        val rawLimits = root.optJSONArray("limitations") ?: JSONArray()
        val limitations = buildList {
            for (i in 0 until minOf(rawLimits.length(), 5)) {
                val item = rawLimits.optString(i).trim().take(200)
                if (item.isNotBlank()) add(item)
            }
        }
        return TaskPlan(summary, steps, limitations)
    }

    private fun extractJson(text: String): String {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        require(start >= 0 && end > start) { "The model response did not contain JSON." }
        return text.substring(start, end + 1)
    }

    private fun validateTarget(capability: CapabilityId, modelTarget: String, value: String?): String =
        when (capability) {
            CapabilityId.OPEN_SETTINGS -> "Android system settings"
            CapabilityId.OPEN_DIALER -> {
                require(!value.isNullOrBlank() && value.length <= 30 &&
                    value.matches(Regex("^[+0-9() .-]{3,30}$"))) {
                    "The dialer target must be a valid phone number."
                }
                "Open the phone dialer"
            }
            CapabilityId.OPEN_WEB_LINK -> {
                val uri = try {
                    URI(value ?: "")
                } catch (_: Exception) {
                    throw IllegalArgumentException("The web link is invalid.")
                }
                require(uri.scheme.equals("https", ignoreCase = true) &&
                    !uri.host.isNullOrBlank() && uri.rawUserInfo == null
                ) {
                    "Only HTTPS web links are supported."
                }
                require((value ?: "").length <= MAX_TEXT) { "The web link is too long." }
                uri.toASCIIString()
            }
            CapabilityId.SAVE_LOCAL_NOTE -> {
                require(!value.isNullOrBlank() && value.length <= MAX_TEXT) {
                    "A local note must contain between 1 and 4000 characters."
                }
                modelTarget.takeIf { it.isNotBlank() && it != "null" }
                    ?.take(100) ?: "Save a private note"
            }
        }

    private fun validateValue(capability: CapabilityId, value: String?): String? =
        when (capability) {
            CapabilityId.OPEN_SETTINGS -> null
            CapabilityId.OPEN_DIALER,
            CapabilityId.OPEN_WEB_LINK,
            CapabilityId.SAVE_LOCAL_NOTE -> value?.trim()
        }

    fun encode(plan: TaskPlan): String {
        val root = JSONObject().put("summary", plan.summary)
        val steps = JSONArray()
        plan.steps.forEach { step ->
            steps.put(
                JSONObject()
                    .put("id", step.id)
                    .put("capability", step.capability.name)
                    .put("target", step.target)
                    .put("value", step.value)
                    .put("rationale", step.rationale)
                    .put("risk", step.risk.name)
                    .put("status", step.status.name)
                    .put("resultMessage", step.resultMessage)
            )
        }
        root.put("steps", steps)
        val limitations = JSONArray()
        plan.limitations.forEach { limitations.put(it) }
        root.put("limitations", limitations)
        return root.toString()
    }

    fun decode(encoded: String): TaskPlan {
        val root = JSONObject(encoded)
        val rawSteps = root.getJSONArray("steps")
        val steps = (0 until rawSteps.length()).map { index ->
            val item = rawSteps.getJSONObject(index)
            PlanStep(
                id = item.getString("id"),
                capability = CapabilityId.valueOf(item.getString("capability")),
                target = item.getString("target"),
                value = item.optString("value").takeIf { it.isNotBlank() && it != "null" },
                rationale = item.optString("rationale"),
                risk = RiskLevel.valueOf(item.getString("risk")),
                status = StepStatus.valueOf(item.optString("status", StepStatus.AWAITING_APPROVAL.name)),
                resultMessage = item.optString("resultMessage").takeIf { it.isNotBlank() && it != "null" }
            )
        }
        val rawLimits = root.optJSONArray("limitations") ?: JSONArray()
        val limitations = (0 until rawLimits.length()).map { rawLimits.optString(it) }
        return TaskPlan(root.getString("summary"), steps, limitations)
    }

    fun approvalHash(plan: TaskPlan): String {
        val canonical = JSONObject().put("summary", plan.summary)
        val steps = JSONArray()
        plan.steps.forEach { step ->
            steps.put(
                JSONObject()
                    .put("id", step.id)
                    .put("capability", step.capability.name)
                    .put("target", step.target)
                    .put("value", step.value)
                    .put("risk", step.risk.name)
            )
        }
        canonical.put("steps", steps)
        return sha256(canonical.toString())
    }

    fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
