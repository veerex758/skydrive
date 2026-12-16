package com.skydive.agent.core

data class SupportedApp(
    val packageName: String,
    val displayName: String
)

/**
 * Small, explicit launch catalog. SpaceDrive does not enumerate installed apps
 * or launch arbitrary packages suggested by model output.
 */
object SupportedAppCatalog {
    val apps: List<SupportedApp> = listOf(
        SupportedApp("com.google.android.apps.maps", "Google Maps"),
        SupportedApp("com.google.android.gm", "Gmail"),
        SupportedApp("com.whatsapp", "WhatsApp"),
        SupportedApp("org.telegram.messenger", "Telegram"),
        SupportedApp("com.android.chrome", "Chrome"),
        SupportedApp("com.google.android.youtube", "YouTube"),
        SupportedApp("com.google.android.calendar", "Google Calendar")
    )

    private val byPackageName = apps.associateBy(SupportedApp::packageName)

    fun find(packageName: String): SupportedApp? = byPackageName[packageName]

    fun promptDescription(): String = apps.joinToString("\n") {
        "${it.displayName}: ${it.packageName}"
    }
}
