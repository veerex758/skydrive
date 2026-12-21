package com.skydive.agent.core

/**
 * The initial segment is Nigerian students and early-career workers using
 * affordable Android phones who need dependable daily utilities rather than
 * broad, unreliable phone automation.
 *
 * Selecting a workflow only edits the request field. It never approves or runs.
 */
data class EverydayWorkflow(
    val id: String,
    val title: String,
    val description: String,
    val promptPrefix: String,
    val exampleRequest: String,
    val capability: CapabilityId
)

object EverydayWorkflowCatalog {
    val initial: List<EverydayWorkflow> = listOf(
        EverydayWorkflow(
            id = "private-note",
            title = "Save a note",
            description = "Keep a private reminder on this phone.",
            promptPrefix = "Save note ",
            exampleRequest = "Save note Revise algebra before Friday",
            capability = CapabilityId.SAVE_LOCAL_NOTE
        ),
        EverydayWorkflow(
            id = "find-a-place",
            title = "Find a place",
            description = "Prepare a Maps search without sharing device location.",
            promptPrefix = "Search Maps for ",
            exampleRequest = "Search Maps for a pharmacy in Wuse 2",
            capability = CapabilityId.OPEN_MAPS_SEARCH
        ),
        EverydayWorkflow(
            id = "prepare-a-call",
            title = "Prepare a call",
            description = "Open the dialer with a number; SpaceDrive never places the call.",
            promptPrefix = "Open dialer ",
            exampleRequest = "Open dialer 08012345678",
            capability = CapabilityId.OPEN_DIALER
        ),
        EverydayWorkflow(
            id = "set-an-alarm",
            title = "Set an alarm",
            description = "Prepare an alarm in Clock for you to confirm.",
            promptPrefix = "Set alarm ",
            exampleRequest = "Set alarm 07:30 for morning study",
            capability = CapabilityId.SET_ALARM
        ),
        EverydayWorkflow(
            id = "open-a-link",
            title = "Open a link",
            description = "Open an HTTPS address in your browser.",
            promptPrefix = "Open https://",
            exampleRequest = "Open https://example.com",
            capability = CapabilityId.OPEN_WEB_LINK
        )
    )

    fun find(id: String): EverydayWorkflow? = initial.firstOrNull { it.id == id }
}
