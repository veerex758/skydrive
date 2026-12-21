package com.skydive.agent.core

import org.json.JSONObject
import java.util.UUID

/**
 * A deterministic, no-model fallback for low-memory/offline devices.
 * It supports only simple, unambiguous requests and never invents multi-step actions.
 */
class LightweightTaskPlanner {
    fun createPlan(request: String): Result<TaskPlan> = runCatching {
        val clean = request.trim()
        require(clean.isNotBlank() && clean.length <= 4_000) { "Enter a task first." }
        val lower = clean.lowercase()

        val capability: CapabilityId
        val value: String?
        val target: String
        val summary: String
        val risk: RiskLevel

        when {
            lower == "open settings" || lower.contains("open android settings") ||
                lower.contains("open phone settings") -> {
                capability = CapabilityId.OPEN_SETTINGS
                value = null
                target = "Android system settings"
                summary = "Open Android Settings"
                risk = RiskLevel.LOW
            }
            lower.startsWith("save note ") || lower.startsWith("remember ") ||
                lower.startsWith("save this note ") -> {
                capability = CapabilityId.SAVE_LOCAL_NOTE
                value = clean.substringAfter(' ').trim().let {
                    if (lower.startsWith("save this note ")) clean.substring(15).trim()
                    else if (lower.startsWith("save note ")) clean.substring(10).trim()
                    else clean.substring(9).trim()
                }
                require(value.isNotBlank() && value.length <= 4_000) { "Add the note text after 'save note'." }
                target = "Save a private note"
                summary = "Save a private note"
                risk = RiskLevel.LOW
            }
            lower.startsWith("search maps for ") || lower.startsWith("find on maps ") -> {
                capability = CapabilityId.OPEN_MAPS_SEARCH
                val query = if (lower.startsWith("search maps for ")) clean.substring(16).trim()
                    else clean.substring(13).trim()
                require(query.isNotBlank() && query.length <= 160) { "Add a place to search for." }
                value = JSONObject().put("query", query).toString()
                target = "Search Maps for: " + query
                summary = "Prepare a Maps search"
                risk = RiskLevel.MEDIUM
            }
            lower.startsWith("set alarm ") || lower.startsWith("set reminder ") -> {
                val expression = Regex(
                    "^(?:set alarm|set reminder)\\s+(\\d{1,2}):(\\d{2})(?:\\s+(?:for|label)\\s+(.+))?$",
                    RegexOption.IGNORE_CASE
                )
                val match = expression.matchEntire(clean)
                    ?: throw IllegalArgumentException(
                        "Use 'set alarm HH:mm' and optionally add 'for a label'."
                    )
                val hour = match.groupValues[1].toInt()
                val minute = match.groupValues[2].toInt()
                require(hour in 0..23 && minute in 0..59) {
                    "Alarm time must use a valid 24-hour HH:mm time."
                }
                val label = match.groupValues[3].trim()
                require(label.length <= 80) { "The alarm label is too long." }
                capability = CapabilityId.SET_ALARM
                value = JSONObject()
                    .put("hour", hour)
                    .put("minute", minute)
                    .put("message", label)
                    .toString()
                target = "Prepare an alarm in Clock"
                summary = "Set an alarm"
                risk = RiskLevel.MEDIUM
            }
            lower.startsWith("open https://") -> {
                capability = CapabilityId.OPEN_WEB_LINK
                val url = clean.substringAfter("open ").trim()
                val uri = java.net.URI(url)
                require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() && uri.rawUserInfo == null) {
                    "Only valid HTTPS links are supported."
                }
                value = uri.toASCIIString()
                target = "Open this HTTPS link"
                summary = "Open a web link"
                risk = RiskLevel.LOW
            }
            lower.startsWith("open dialer ") || lower.startsWith("dial ") -> {
                capability = CapabilityId.OPEN_DIALER
                val number = if (lower.startsWith("open dialer ")) clean.substring(12).trim()
                    else clean.substring(5).trim()
                require(number.matches(Regex("^[+0-9() .-]{3,30}$"))) { "Provide a valid phone number." }
                value = number
                target = "Open the phone dialer"
                summary = "Prepare the phone dialer"
                risk = RiskLevel.MEDIUM
            }
            else -> throw IllegalArgumentException(
                "The lightweight offline assistant supports simple requests only: open settings, save note, search Maps, prepare an alarm, open an HTTPS link, or prepare the dialer. Load a compatible model or enable cloud AI for other tasks."
            )
        }

        TaskPlan(
            summary = summary,
            steps = listOf(
                PlanStep(
                    id = UUID.randomUUID().toString(),
                    capability = capability,
                    target = target,
                    value = value,
                    rationale = "Prepared by SpaceDrive's deterministic lightweight fallback; review before approval.",
                    risk = risk
                )
            ),
            limitations = listOf("Lightweight mode uses fixed rules, not generative AI. Only one explicitly recognized action is supported.")
        )
    }
}
