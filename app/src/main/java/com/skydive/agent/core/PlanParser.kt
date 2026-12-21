package com.skydive.agent.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date
import java.util.UUID

object PlanParser {
    private const val MAX_STEPS = 5
    private const val MAX_TEXT = 4_000

    private data class ValidatedOperation(
        val target: String,
        val value: String?,
        val risk: RiskLevel
    )

    fun parse(modelText: String): TaskPlan {
        val root = JSONObject(extractJson(modelText))
        requireOnlyKeys(root, setOf("summary", "steps", "limitations"))
        val rawSummary = root.opt("summary")
        require(rawSummary is String) { "Plan summary is invalid." }
        val summary = rawSummary.trim()
        require(summary.isNotBlank() && summary.length <= 240) { "Plan summary is invalid." }

        val rawSteps = root.optJSONArray("steps")
            ?: throw IllegalArgumentException("The model did not return a steps array.")
        require(rawSteps.length() in 1..MAX_STEPS) { "Plans must contain between 1 and 5 steps." }

        val steps = ArrayList<PlanStep>(rawSteps.length())
        val stepIds = List(rawSteps.length()) { UUID.randomUUID().toString() }
        for (index in 0 until rawSteps.length()) {
            val raw = rawSteps.optJSONObject(index)
                ?: throw IllegalArgumentException("Plan step " + (index + 1) + " is not an object.")
            requireOnlyKeys(raw, setOf("capability", "target", "value", "rationale", "depends_on"))
            require(raw.has("capability") && raw.has("target") && raw.has("value") && raw.has("rationale")) {
                "Plan step " + (index + 1) + " is missing a required field."
            }
            val rawCapability = raw.opt("capability")
            require(rawCapability is String) { "Plan step capability is invalid." }
            val rawTarget = raw.opt("target")
            require(rawTarget == null || rawTarget === JSONObject.NULL || rawTarget is String) {
                "Plan step target must be text or null."
            }
            val rawValue = raw.opt("value")
            require(rawValue == null || rawValue === JSONObject.NULL || rawValue is String) {
                "Plan step value must be text or null."
            }
            val rawRationale = raw.opt("rationale")
            require(rawRationale is String && rawRationale.isNotBlank() && rawRationale.length <= 240) {
                "Plan step rationale is invalid."
            }
            val capabilityName = rawCapability
            val capability = try {
                CapabilityId.valueOf(capabilityName)
            } catch (_: Exception) {
                throw IllegalArgumentException("Unsupported capability: " + capabilityName)
            }
            val rationale = rawRationale.trim()
            val value = when (rawValue) {
                null, JSONObject.NULL -> null
                is String -> rawValue
                else -> throw IllegalArgumentException("Plan step value must be text or null.")
            }.takeIf { !it.isNullOrBlank() }
            val validated = validateOperation(capability, value)
            val rawDependencies = when {
                !raw.has("depends_on") -> JSONArray()
                raw.opt("depends_on") is JSONArray -> raw.getJSONArray("depends_on")
                else -> throw IllegalArgumentException("Step dependencies must be an array of earlier step indexes.")
            }
            require(rawDependencies.length() <= index) {
                "A step can depend only on earlier steps in the plan."
            }
            val dependencyIndexes = (0 until rawDependencies.length()).map { dependencyIndex ->
                val rawIndex = rawDependencies.opt(dependencyIndex)
                require(rawIndex is Number && rawIndex.toDouble() % 1.0 == 0.0) {
                    "A step dependency must be a whole-number index."
                }
                val resolvedLong = rawIndex.toLong()
                require(rawIndex.toDouble() == resolvedLong.toDouble() &&
                    resolvedLong >= 0L && resolvedLong < index.toLong()
                ) {
                    "A step can depend only on earlier steps in the plan."
                }
                resolvedLong.toInt()
            }
            require(dependencyIndexes.distinct().size == dependencyIndexes.size) {
                "A step cannot list the same dependency more than once."
            }

            steps += PlanStep(
                id = stepIds[index],
                capability = capability,
                target = validated.target,
                value = validated.value,
                rationale = rationale.ifBlank { "Requested operation." },
                risk = validated.risk,
                dependsOn = dependencyIndexes.map { stepIds[it] }
            )
        }

        val rawLimits = when {
            !root.has("limitations") -> JSONArray()
            root.opt("limitations") is JSONArray -> root.getJSONArray("limitations")
            else -> throw IllegalArgumentException("Plan limitations must be an array.")
        }
        require(rawLimits.length() <= 5) { "A plan may contain no more than five limitations." }
        val limitations = buildList {
            for (i in 0 until rawLimits.length()) {
                val rawItem = rawLimits.opt(i)
                require(rawItem is String && rawItem.length <= 200) {
                    "Plan limitation " + (i + 1) + " is invalid."
                }
                val item = rawItem.trim()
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

    private fun validateOperation(capability: CapabilityId, value: String?): ValidatedOperation {
        val descriptor = CapabilityRegistry.require(capability)
        val operation = when (capability) {
            CapabilityId.OPEN_SETTINGS -> {
                require(value == null) { "Android Settings does not accept a model-supplied target." }
                ValidatedOperation("Android system settings", null, RiskLevel.LOW)
            }

            CapabilityId.OPEN_DIALER -> {
                require(!value.isNullOrBlank() && value.length <= 30 &&
                    value.matches(Regex("^[+0-9() .-]{3,30}$"))) {
                    "The dialer target must be a valid phone number."
                }
                ValidatedOperation("Open the phone dialer", value.trim(), RiskLevel.MEDIUM)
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
                ValidatedOperation("Open this HTTPS link", uri.toASCIIString(), RiskLevel.LOW)
            }

            CapabilityId.SAVE_LOCAL_NOTE -> {
                require(!value.isNullOrBlank() && value.length <= MAX_TEXT) {
                    "A local note must contain between 1 and 4000 characters."
                }
                // The model cannot disguise the actual local destination.
                ValidatedOperation("Save a private note", value.trim(), RiskLevel.LOW)
            }

            CapabilityId.OPEN_SUPPORTED_APP -> {
                val payload = parsePayload(value, "The supported app request is invalid.")
                requireOnlyKeys(payload, setOf("package_name"))
                val packageName = requiredString(payload, "package_name", 180)
                val app = SupportedAppCatalog.find(packageName)
                    ?: throw IllegalArgumentException("That app is not in SpaceDrive's supported app list.")
                ValidatedOperation(
                    "Open " + app.displayName,
                    JSONObject().put("package_name", app.packageName).toString(),
                    RiskLevel.LOW
                )
            }

            CapabilityId.COMPOSE_EMAIL -> {
                val payload = parsePayload(value, "The email draft request is invalid.")
                requireOnlyKeys(payload, setOf("to", "subject", "body"))
                val address = requiredString(payload, "to", 254)
                require(EMAIL_PATTERN.matches(address)) { "Enter one valid email address for the draft." }
                val subject = optionalString(payload, "subject", 160)
                val body = optionalString(payload, "body", 3_000)
                ValidatedOperation(
                    "Prepare an email draft",
                    JSONObject().put("to", address)
                        .put("subject", subject)
                        .put("body", body)
                        .toString(),
                    RiskLevel.MEDIUM
                )
            }

            CapabilityId.CREATE_CALENDAR_EVENT -> {
                val payload = parsePayload(value, "The calendar event request is invalid.")
                requireOnlyKeys(payload, setOf("title", "start_at_ms", "end_at_ms", "location", "description"))
                val title = requiredString(payload, "title", 120)
                val startAt = requiredLong(payload, "start_at_ms")
                val endAt = requiredLong(payload, "end_at_ms")
                val now = System.currentTimeMillis()
                require(startAt >= now - 60_000L) { "Calendar events must be in the future." }
                require(endAt > startAt) { "The calendar event end must be after its start." }
                require(endAt - startAt <= 24L * 60L * 60L * 1000L) {
                    "Calendar event duration cannot exceed 24 hours."
                }
                val location = optionalString(payload, "location", 200)
                val description = optionalString(payload, "description", 1_000)
                ValidatedOperation(
                    "Create a calendar event draft",
                    JSONObject().put("title", title)
                        .put("start_at_ms", startAt)
                        .put("end_at_ms", endAt)
                        .put("location", location)
                        .put("description", description)
                        .toString(),
                    RiskLevel.MEDIUM
                )
            }

            CapabilityId.SET_ALARM -> {
                val payload = parsePayload(value, "The alarm request is invalid.")
                requireOnlyKeys(payload, setOf("hour", "minute", "message"))
                val hour = requiredInt(payload, "hour")
                val minute = requiredInt(payload, "minute")
                require(hour in 0..23) { "Alarm hour must be between 0 and 23." }
                require(minute in 0..59) { "Alarm minute must be between 0 and 59." }
                val message = optionalString(payload, "message", 80)
                ValidatedOperation(
                    "Prepare an alarm in the Clock app",
                    JSONObject().put("hour", hour).put("minute", minute).put("message", message).toString(),
                    RiskLevel.MEDIUM
                )
            }

            CapabilityId.OPEN_MAPS_SEARCH -> {
                val payload = parsePayload(value, "The map search request is invalid.")
                requireOnlyKeys(payload, setOf("query"))
                val query = requiredString(payload, "query", 160)
                ValidatedOperation(
                    "Search Maps for: " + query,
                    JSONObject().put("query", query).toString(),
                    RiskLevel.MEDIUM
                )
            }
        }
        require(operation.risk == descriptor.risk) {
            "The plan parser risk assignment does not match the capability registry."
        }
        return operation
    }

    private fun parsePayload(value: String?, message: String): JSONObject {
        require(!value.isNullOrBlank() && value.length <= MAX_TEXT) { message }
        return try {
            JSONObject(value)
        } catch (_: Exception) {
            throw IllegalArgumentException(message)
        }
    }

    private fun requireOnlyKeys(payload: JSONObject, allowed: Set<String>) {
        val keys = payload.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            require(key in allowed) { "Unexpected field: " + key }
        }
    }

    private fun requiredString(payload: JSONObject, key: String, maxLength: Int): String {
        val value = payload.opt(key)
        require(value is String && value.isNotBlank() && value.length <= maxLength) {
            "The " + key + " value is invalid."
        }
        return value.trim()
    }

    private fun optionalString(payload: JSONObject, key: String, maxLength: Int): String {
        if (!payload.has(key) || payload.isNull(key)) return ""
        val value = payload.opt(key)
        require(value is String && value.length <= maxLength) {
            "The " + key + " value is invalid."
        }
        return value.trim()
    }

    private fun requiredLong(payload: JSONObject, key: String): Long {
        val value = payload.opt(key)
        require(value is Number) { "The " + key + " timestamp is invalid." }
        return value.toLong()
    }

    private fun requiredInt(payload: JSONObject, key: String): Int {
        val value = payload.opt(key)
        require(value is Number) { "The " + key + " value is invalid." }
        val number = value.toDouble()
        require(number % 1.0 == 0.0) { "The " + key + " value must be a whole number." }
        return number.toInt()
    }

    fun displayValue(step: PlanStep): String {
        val value = step.value ?: return ""
        return runCatching {
            when (step.capability) {
                CapabilityId.OPEN_SETTINGS -> "Open Android Settings"
                CapabilityId.OPEN_DIALER,
                CapabilityId.OPEN_WEB_LINK,
                CapabilityId.SAVE_LOCAL_NOTE -> value

                CapabilityId.OPEN_SUPPORTED_APP ->
                    SupportedAppCatalog.find(JSONObject(value).getString("package_name"))?.displayName
                        ?: "Open supported app"

                CapabilityId.COMPOSE_EMAIL -> {
                    val payload = JSONObject(value)
                    buildString {
                        append("To: ").append(payload.getString("to"))
                        payload.optString("subject").takeIf { it.isNotBlank() }?.let {
                            append("\nSubject: ").append(it)
                        }
                        payload.optString("body").takeIf { it.isNotBlank() }?.let {
                            append("\n\n").append(it)
                        }
                    }
                }

                CapabilityId.CREATE_CALENDAR_EVENT -> {
                    val payload = JSONObject(value)
                    val dateFormat = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    buildString {
                        append(payload.getString("title"))
                        append("\nStarts: ").append(dateFormat.format(Date(payload.getLong("start_at_ms"))))
                        append("\nEnds: ").append(dateFormat.format(Date(payload.getLong("end_at_ms"))))
                        payload.optString("location").takeIf { it.isNotBlank() }?.let {
                            append("\nLocation: ").append(it)
                        }
                        payload.optString("description").takeIf { it.isNotBlank() }?.let {
                            append("\n").append(it)
                        }
                    }
                }

                CapabilityId.SET_ALARM -> {
                    val payload = JSONObject(value)
                    val time = "%02d:%02d".format(payload.getInt("hour"), payload.getInt("minute"))
                    val message = payload.optString("message")
                    if (message.isBlank()) time else "$time · $message"
                }

                CapabilityId.OPEN_MAPS_SEARCH -> JSONObject(value).getString("query")
            }
        }.getOrDefault(value)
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
                    .put("dependsOn", JSONArray().also { dependencies ->
                        step.dependsOn.forEach { dependencies.put(it) }
                    })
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
                resultMessage = item.optString("resultMessage").takeIf { it.isNotBlank() && it != "null" },
                dependsOn = item.optJSONArray("dependsOn")?.let { dependencies ->
                    (0 until dependencies.length()).map { dependencies.getString(it) }
                }.orEmpty()
            )
        }
        val rawLimits = root.optJSONArray("limitations") ?: JSONArray()
        val limitations = (0 until rawLimits.length()).map { rawLimits.optString(it) }
        return TaskPlan(root.getString("summary"), steps, limitations)
    }

    /**
     * Re-validates a persisted plan before importing it from a portable backup.
     * Calendar events are checked structurally without rejecting events whose start
     * time has naturally passed since the original task was created.
     */
    fun validateBackupPlan(encoded: String): TaskPlan {
        val root = JSONObject(encoded)
        requireOnlyKeys(root, setOf("summary", "steps", "limitations"))
        require(root.has("summary") && root.has("steps") && root.has("limitations")) {
            "The saved task plan is incomplete."
        }

        val rawSteps = root.getJSONArray("steps")
        require(rawSteps.length() in 1..MAX_STEPS) {
            "Plans must contain between 1 and 5 steps."
        }
        val rawLimitations = root.getJSONArray("limitations")
        require(rawLimitations.length() <= 5) {
            "The task plan contains too many limitations."
        }
        for (index in 0 until rawSteps.length()) {
            val item = rawSteps.getJSONObject(index)
            requireOnlyKeys(
                item,
                setOf("id", "capability", "target", "value", "rationale", "risk",
                    "status", "resultMessage", "dependsOn")
            )
            require(
                listOf("id", "capability", "target", "rationale", "risk", "status", "dependsOn")
                    .all { key -> item.has(key) }
            ) { "A task step in the backup is incomplete." }
            if (item.has("value") && !item.isNull("value")) {
                require(item.opt("value") is String) { "A task step value must be text." }
            }
            if (item.has("resultMessage") && !item.isNull("resultMessage")) {
                require(item.opt("resultMessage") is String) {
                    "A task step result must be text."
                }
            }
            val dependencies = item.getJSONArray("dependsOn")
            require(dependencies.length() <= index) {
                "A step can depend only on earlier steps in the plan."
            }
        }
        for (index in 0 until rawLimitations.length()) {
            require(rawLimitations.get(index) is String) {
                "A task limitation must be text."
            }
        }

        val plan = decode(encoded)
        require(plan.summary.isNotBlank() && plan.summary.length <= 240)
        require(plan.limitations.all { it.isNotBlank() && it.length <= 200 }) {
            "A task limitation is outside the supported bounds."
        }
        plan.steps.forEach { step ->
            val descriptor = CapabilityRegistry.require(step.capability)
            val validated = if (step.capability == CapabilityId.CREATE_CALENDAR_EVENT) {
                validateArchivedCalendarEvent(step.value)
            } else {
                validateOperation(step.capability, step.value)
            }
            require(step.risk == descriptor.risk) {
                "A saved task risk does not match the capability registry."
            }
            require(step.value == validated.value && step.risk == validated.risk) {
                "A task step contains an unsupported or non-canonical action payload."
            }
        }
        return plan
    }

    private fun validateArchivedCalendarEvent(value: String?): ValidatedOperation {
        val payload = parsePayload(value, "The calendar event request is invalid.")
        requireOnlyKeys(
            payload,
            setOf("title", "start_at_ms", "end_at_ms", "location", "description")
        )
        val title = requiredString(payload, "title", 120)
        val startAt = requiredLong(payload, "start_at_ms")
        val endAt = requiredLong(payload, "end_at_ms")
        require(startAt > 0L && endAt > startAt) {
            "The archived calendar event time range is invalid."
        }
        require(endAt - startAt <= 24L * 60L * 60L * 1000L) {
            "Calendar event duration cannot exceed 24 hours."
        }
        val location = optionalString(payload, "location", 200)
        val description = optionalString(payload, "description", 1_000)
        val canonical = JSONObject()
            .put("title", title)
            .put("start_at_ms", startAt)
            .put("end_at_ms", endAt)
            .put("location", location)
            .put("description", description)
            .toString()
        return ValidatedOperation("Create a calendar event draft", canonical, RiskLevel.MEDIUM)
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
                    .put("dependsOn", JSONArray().also { dependencies ->
                        step.dependsOn.forEach { dependencies.put(it) }
                    })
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

    private val EMAIL_PATTERN = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
}
