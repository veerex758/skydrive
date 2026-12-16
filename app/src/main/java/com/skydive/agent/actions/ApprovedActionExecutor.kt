package com.skydive.agent.actions

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.skydive.agent.core.CapabilityId
import com.skydive.agent.core.PlanStep
import com.skydive.agent.core.StepStatus
import com.skydive.agent.data.KeystoreVault
import com.skydive.agent.data.NoteDao
import com.skydive.agent.data.NoteEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

data class ActionExecutionResult(
    val status: StepStatus,
    val message: String
)

/**
 * Executes only the allow-listed actions below. No AccessibilityService,
 * screen scraping, arbitrary taps, dialing calls or credential entry are used.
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
                // This is a verified Android handoff, not a claim about the external app's result.
                ActionExecutionResult(StepStatus.HANDOFF_OPENED, message)
            } catch (_: ActivityNotFoundException) {
                ActionExecutionResult(StepStatus.FAILED, "No installed app can handle this action.")
            }
        }
}
