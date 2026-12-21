package com.skydive.agent.core

/** Where a capability is allowed to execute. */
enum class CapabilityExecutionMode {
    LOCAL_DATABASE,
    ANDROID_HANDOFF
}

/** What constitutes evidence that a capability completed. */
enum class CapabilityVerificationMode {
    LOCAL_RECEIPT,
    USER_CONFIRMED_HANDOFF
}

data class CapabilityDescriptor(
    val id: CapabilityId,
    val displayName: String,
    val description: String,
    val risk: RiskLevel,
    val executionMode: CapabilityExecutionMode,
    val verificationMode: CapabilityVerificationMode,
    val requiresExplicitApproval: Boolean = true,
    val requiresCapabilityConfirmation: Boolean = risk == RiskLevel.MEDIUM,
    val backgroundAllowed: Boolean = false
)

/**
 * The single source of truth for capabilities exposed to the planner and
 * executable by the device. Unknown capabilities fail closed.
 */
object CapabilityRegistry {
    private val descriptors = listOf(
        CapabilityDescriptor(
            CapabilityId.SAVE_LOCAL_NOTE,
            "Save private note",
            "Encrypt and save text in SpaceDrive's private local database.",
            RiskLevel.LOW,
            CapabilityExecutionMode.LOCAL_DATABASE,
            CapabilityVerificationMode.LOCAL_RECEIPT,
            backgroundAllowed = true
        ),
        CapabilityDescriptor(
            CapabilityId.OPEN_SETTINGS,
            "Open Android Settings",
            "Open the system Settings app as a user-visible handoff.",
            RiskLevel.LOW,
            CapabilityExecutionMode.ANDROID_HANDOFF,
            CapabilityVerificationMode.USER_CONFIRMED_HANDOFF
        ),
        CapabilityDescriptor(
            CapabilityId.OPEN_DIALER,
            "Prepare phone dialer",
            "Open the dialer with a number prepared; never place a call.",
            RiskLevel.MEDIUM,
            CapabilityExecutionMode.ANDROID_HANDOFF,
            CapabilityVerificationMode.USER_CONFIRMED_HANDOFF
        ),
        CapabilityDescriptor(
            CapabilityId.OPEN_WEB_LINK,
            "Open HTTPS link",
            "Open a validated HTTPS URL in a browser.",
            RiskLevel.LOW,
            CapabilityExecutionMode.ANDROID_HANDOFF,
            CapabilityVerificationMode.USER_CONFIRMED_HANDOFF
        ),
        CapabilityDescriptor(
            CapabilityId.OPEN_SUPPORTED_APP,
            "Open supported app",
            "Launch only a package from the fixed supported-app catalog.",
            RiskLevel.LOW,
            CapabilityExecutionMode.ANDROID_HANDOFF,
            CapabilityVerificationMode.USER_CONFIRMED_HANDOFF
        ),
        CapabilityDescriptor(
            CapabilityId.COMPOSE_EMAIL,
            "Prepare email draft",
            "Open a draft in an email app; never send the email.",
            RiskLevel.MEDIUM,
            CapabilityExecutionMode.ANDROID_HANDOFF,
            CapabilityVerificationMode.USER_CONFIRMED_HANDOFF
        ),
        CapabilityDescriptor(
            CapabilityId.CREATE_CALENDAR_EVENT,
            "Prepare calendar event",
            "Open an event draft for the user to review and save.",
            RiskLevel.MEDIUM,
            CapabilityExecutionMode.ANDROID_HANDOFF,
            CapabilityVerificationMode.USER_CONFIRMED_HANDOFF
        ),
        CapabilityDescriptor(
            CapabilityId.SET_ALARM,
            "Prepare alarm",
            "Open the Clock app with an alarm request for user confirmation.",
            RiskLevel.MEDIUM,
            CapabilityExecutionMode.ANDROID_HANDOFF,
            CapabilityVerificationMode.USER_CONFIRMED_HANDOFF
        ),
        CapabilityDescriptor(
            CapabilityId.OPEN_MAPS_SEARCH,
            "Search Maps",
            "Open a Maps search handoff without sharing device location.",
            RiskLevel.MEDIUM,
            CapabilityExecutionMode.ANDROID_HANDOFF,
            CapabilityVerificationMode.USER_CONFIRMED_HANDOFF
        )
    )

    private val byId = descriptors.associateBy(CapabilityDescriptor::id)

    val all: List<CapabilityDescriptor> = descriptors.toList()

    fun find(id: CapabilityId): CapabilityDescriptor? = byId[id]

    fun require(id: CapabilityId): CapabilityDescriptor =
        requireNotNull(find(id)) { "This capability is not registered." }

    fun validateCoverage() {
        require(byId.size == descriptors.size) { "The capability registry contains duplicate identifiers." }
        require(byId.keys == CapabilityId.values().toSet()) {
            "Every declared capability must have exactly one registry descriptor."
        }
        require(
            descriptors.filter { it.executionMode == CapabilityExecutionMode.LOCAL_DATABASE }
                .all { it.verificationMode == CapabilityVerificationMode.LOCAL_RECEIPT }
        ) { "Local database capabilities require a local verification receipt." }
        require(
            descriptors.filter { it.executionMode == CapabilityExecutionMode.ANDROID_HANDOFF }
                .all { it.verificationMode == CapabilityVerificationMode.USER_CONFIRMED_HANDOFF }
        ) { "Android handoffs require user-confirmed verification." }
        require(
            descriptors.filter { it.backgroundAllowed }
                .all { it.id == CapabilityId.SAVE_LOCAL_NOTE && it.executionMode == CapabilityExecutionMode.LOCAL_DATABASE }
        ) { "Only the idempotent local-note capability may run in the background." }
    }
}
