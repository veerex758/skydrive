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
import com.skydive.agent.data.KeystoreVault
import com.skydive.agent.data.NoteDao
import com.skydive.agent.data.NoteEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

data class ActionExecutionResult(
    val status: StepStatus,
    val message: String
)

/**
 * Executes only allow-listed Android intents and local storage operations.
 * No AccessibilityService, screen scraping, arbitrary taps, message sending,
 * call placement, purchases or credential entry are used.
 */
class ApprovedActionExecutor(
    context: Context,
    private val noteDao: NoteDao,
    private val vault: KeystoreVault
) {
    private val appContext = context.applicationContext

    suspend fun execute(step: PlanStep): ActionExecutionResult = try {
        when (step.capability) {
            CapabilityId.SAVE_LOCAL_NOTE -> {
                val text = requireNotNull(step.value) { "The note text is missing." }
                noteDao.insert(
                    NoteEntity(
                        id = UUID.randomUUID().toString(),
                        encryptedText = vault.encrypt(text),
                        createdAt = System.currentTimeMillis()
                    )
                )
                ActionExecutionResult(StepStatus.VERIFIED, "Private note saved on this device.")
            }

            CapabilityId.OPEN_SETTINGS -> openIntent(
                Intent(Settings.ACTION_SETTINGS),
                "Android Settings handoff opened."
            )

            CapabilityId.OPEN_DIALER -> {
                val number = requireNotNull(step.value) { "The phone number is missing." }
                require(number.matches(Regex("^[+0-9() .-]{3,30}$"))) {
                    "The dialer number is not valid."
                }
                openIntent(
                    Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)),
                    "Dialer opened. No call was placed."
                )
            }

            CapabilityId.OPEN_WEB_LINK -> {
                val url = requireNotNull(step.value) { "The web link is missing." }
                val uri = Uri.parse(url)
                require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null) {
                    "Only HTTPS links are supported."
                }
                openIntent(Intent(Intent.ACTION_VIEW, uri), "Browser handoff opened.")
            }

            CapabilityId.OPEN_SUPPORTED_APP -> {
                val payload = JSONObject(requireNotNull(step.value))
                val packageName = payload.getString("package_name")
                val app = SupportedAppCatalog.find(packageName)
                    ?: throw IllegalArgumentException("That app is not in SpaceDrive's supported app list.")
                val launchIntent = appContext.packageManager.getLaunchIntentForPackage(app.packageName)
                    ?: throw ActivityNotFoundException("The selected app is not installed.")
                openIntent(launchIntent, app.displayName + " handoff opened.")
            }

            CapabilityId.COMPOSE_EMAIL -> {
                val payload = JSONObject(requireNotNull(step.value))
                val address = payload.getString("to")
                val intent = Intent(Intent.ACTION_SENDTO).apply {
                    data = Uri.parse("mailto:" + Uri.encode(address, "@."))
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(address))
                    putExtra(Intent.EXTRA_SUBJECT, payload.optString("subject"))
                    putExtra(Intent.EXTRA_TEXT, payload.optString("body"))
                }
                openIntent(Intent.createChooser(intent, "Choose an email app"), "Email draft handoff opened. Nothing was sent.")
            }

            CapabilityId.CREATE_CALENDAR_EVENT -> {
                val payload = JSONObject(requireNotNull(step.value))
                val intent = Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(CalendarContract.Events.TITLE, payload.getString("title"))
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, payload.getLong("start_at_ms"))
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, payload.getLong("end_at_ms"))
                    putExtra(CalendarContract.Events.EVENT_LOCATION, payload.optString("location"))
                    putExtra(CalendarContract.Events.DESCRIPTION, payload.optString("description"))
                }
                openIntent(intent, "Calendar event draft opened. Save it in your calendar app to create the event.")
            }

            CapabilityId.SET_ALARM -> {
                val payload = JSONObject(requireNotNull(step.value))
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, payload.getInt("hour"))
                    putExtra(AlarmClock.EXTRA_MINUTES, payload.getInt("minute"))
                    putExtra(AlarmClock.EXTRA_MESSAGE, payload.optString("message"))
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                }
                openIntent(intent, "Clock app received the alarm request. Verify the resulting alarm in Clock; behavior varies by installed Clock app.")
            }

            CapabilityId.OPEN_MAPS_SEARCH -> {
                val payload = JSONObject(requireNotNull(step.value))
                val query = payload.getString("query")
                val uri = Uri.parse("geo:0,0?q=" + Uri.encode(query))
                openIntent(Intent(Intent.ACTION_VIEW, uri), "Maps search handoff opened. No location was shared by SpaceDrive.")
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (exception: Exception) {
        ActionExecutionResult(StepStatus.FAILED, exception.message ?: "Action failed.")
    }

    private suspend fun openIntent(intent: Intent, message: String): ActionExecutionResult =
        withContext(Dispatchers.Main) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
                // The receipt reports only an Android handoff, not completion in another app.
                ActionExecutionResult(StepStatus.HANDOFF_OPENED, message)
            } catch (_: ActivityNotFoundException) {
                ActionExecutionResult(StepStatus.FAILED, "No installed app can handle this action.")
            }
        }
}
