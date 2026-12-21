package com.skydive.agent.actions

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import com.skydive.agent.core.CapabilityId
import com.skydive.agent.core.PlanStep
import com.skydive.agent.core.StepStatus
import com.skydive.agent.core.SupportedAppCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Foreground-only Android intents. These are handoffs, never evidence that a
 * message was sent, call placed, event saved, alarm created or external task
 * completed. SpaceDrive deliberately has no arbitrary tap/accessibility path.
 */
class AndroidHandoffExecutionAdapter(context: Context) : CapabilityExecutionAdapter {
    private val appContext = context.applicationContext

    override suspend fun execute(step: PlanStep): ActionExecutionResult = try {
        val (intent, message) = when (step.capability) {
            CapabilityId.OPEN_SETTINGS -> Intent(Settings.ACTION_SETTINGS) to
                "Android Settings handoff opened."

            CapabilityId.OPEN_DIALER -> {
                val number = requireNotNull(step.value) { "The phone number is missing." }
                require(number.matches(Regex("^[+0-9() .-]{3,30}$"))) {
                    "The dialer number is not valid."
                }
                Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)) to
                    "Dialer opened. No call was placed."
            }

            CapabilityId.OPEN_WEB_LINK -> {
                val url = requireNotNull(step.value) { "The web link is missing." }
                val uri = Uri.parse(url)
                require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                    "Only HTTPS links are supported."
                }
                Intent(Intent.ACTION_VIEW, uri) to "Browser handoff opened."
            }

            CapabilityId.OPEN_SUPPORTED_APP -> {
                val payload = JSONObject(requireNotNull(step.value))
                require(payload.length() == 1 && payload.has("package_name")) {
                    "The supported app payload is invalid."
                }
                val packageName = payload.getString("package_name")
                val app = SupportedAppCatalog.find(packageName)
                    ?: throw IllegalArgumentException("That app is not in SpaceDrive's supported app list.")
                val launchIntent = appContext.packageManager.getLaunchIntentForPackage(app.packageName)
                    ?: throw ActivityNotFoundException("The selected app is not installed.")
                launchIntent to (app.displayName + " handoff opened.")
            }

            CapabilityId.COMPOSE_EMAIL -> {
                val payload = JSONObject(requireNotNull(step.value))
                require(payload.keys().asSequence().all { it in setOf("to", "subject", "body") }) {
                    "The email draft payload contains unsupported fields."
                }
                val address = payload.getString("to")
                require(Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$").matches(address)) {
                    "The email draft address is invalid."
                }
                val intent = Intent(Intent.ACTION_SENDTO).apply {
                    data = Uri.parse("mailto:" + Uri.encode(address, "@."))
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(address))
                    putExtra(Intent.EXTRA_SUBJECT, payload.optString("subject"))
                    putExtra(Intent.EXTRA_TEXT, payload.optString("body"))
                }
                Intent.createChooser(intent, "Choose an email app") to
                    "Email draft handoff opened. Nothing was sent."
            }

            CapabilityId.CREATE_CALENDAR_EVENT -> {
                val payload = JSONObject(requireNotNull(step.value))
                require(payload.keys().asSequence().all {
                    it in setOf("title", "start_at_ms", "end_at_ms", "location", "description")
                }) { "The calendar event payload contains unsupported fields." }
                val startAt = payload.getLong("start_at_ms")
                val endAt = payload.getLong("end_at_ms")
                require(startAt > 0L && endAt > startAt && endAt - startAt <= 24L * 60L * 60L * 1000L) {
                    "The calendar event time range is invalid."
                }
                val intent = Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(CalendarContract.Events.TITLE, payload.getString("title"))
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startAt)
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endAt)
                    putExtra(CalendarContract.Events.EVENT_LOCATION, payload.optString("location"))
                    putExtra(CalendarContract.Events.DESCRIPTION, payload.optString("description"))
                }
                intent to "Calendar event draft opened. Save it in your calendar app to create the event."
            }

            CapabilityId.SET_ALARM -> {
                val payload = JSONObject(requireNotNull(step.value))
                require(payload.keys().asSequence().all { it in setOf("hour", "minute", "message") }) {
                    "The alarm payload contains unsupported fields."
                }
                val hour = payload.getInt("hour")
                val minute = payload.getInt("minute")
                require(hour in 0..23 && minute in 0..59) { "The alarm time is invalid." }
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    putExtra(AlarmClock.EXTRA_MESSAGE, payload.optString("message"))
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                }
                intent to "Clock app received the alarm request. Verify the resulting alarm in Clock; behavior varies by installed Clock app."
            }

            CapabilityId.OPEN_MAPS_SEARCH -> {
                val payload = JSONObject(requireNotNull(step.value))
                require(payload.length() == 1 && payload.has("query")) {
                    "The Maps search payload is invalid."
                }
                val query = payload.getString("query")
                require(query.isNotBlank() && query.length <= 160) { "The Maps search query is invalid." }
                Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query))) to
                    "Maps search handoff opened. No location was shared by SpaceDrive."
            }

            CapabilityId.SAVE_LOCAL_NOTE -> throw IllegalArgumentException(
                "Private notes must use the local database adapter."
            )
        }
        openIntent(intent, message)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (exception: Exception) {
        ActionExecutionResult(StepStatus.FAILED, exception.message ?: "Action failed.")
    }

    private suspend fun openIntent(intent: Intent, message: String): ActionExecutionResult =
        withContext(Dispatchers.Main) {
            try {
                // The emergency stop is synchronously committed to this
                // SharedPreferences latch on the UI thread. Checking it here,
                // immediately before startActivity on the same dispatcher,
                // closes the gap between permit issuance and external handoff.
                val stopActive = appContext.getSharedPreferences(
                    "spacedrive_safety",
                    Context.MODE_PRIVATE
                ).getBoolean("emergency_stop_active", false)
                if (stopActive) {
                    return@withContext ActionExecutionResult(
                        StepStatus.FAILED,
                        "Emergency stop is active; the Android handoff was blocked."
                    )
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
                ActionExecutionResult(StepStatus.HANDOFF_OPENED, message)
            } catch (_: ActivityNotFoundException) {
                ActionExecutionResult(StepStatus.FAILED, "No installed app can handle this action.")
            }
        }
}
