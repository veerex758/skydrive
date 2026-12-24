package com.skydive.agent

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.service.voice.VoiceInteractionSession
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A small, visible assistant surface for Android system invocation.
 *
 * The user deliberately chooses to continue into the app before starting
 * microphone capture. This session does not request audio or assist content.
 */
class SpaceDriveVoiceInteractionSession(private val appContext: Context) : VoiceInteractionSession(appContext) {

    override fun onCreateContentView(): View {
        val density = appContext.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val root = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(24), dp(24), dp(20))
            setBackgroundColor(0xFF071321.toInt())
        }

        val title = TextView(appContext).apply {
            text = "SpaceDrive"
            textSize = 24f
            setTextColor(0xFFEAF3FF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        root.addView(
            title,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val message = TextView(context).apply {
            text = "Your on-device assistant is ready. Open SpaceDrive to speak or type a request. Nothing is listening yet."
            textSize = 15f
            setTextColor(0xFFB8C8DA.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(18))
        }
        root.addView(
            message,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val openButton = Button(appContext).apply {
            text = "Open SpaceDrive"
            contentDescription = "Open SpaceDrive to start a visible assistant session"
            setOnClickListener {
                val launch = Intent(appContext, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                val launched = runCatching { startVoiceActivity(launch) }.isSuccess
                if (launched) {
                    finish()
                } else {
                    message.text = "SpaceDrive could not open. You can use the app icon or Quick Settings tile."
                }
            }
        }
        root.addView(
            openButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val closeButton = Button(context).apply {
            text = "Close"
            setOnClickListener { finish() }
        }
        root.addView(
            closeButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        return root
    }
}
