package com.quicktext.fill

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends text to the system_server bridge. The bridge temporarily puts the text on the clipboard
 * and injects KEYCODE_PASTE into the current focused input connection.
 */
internal object SystemFillEngine {
    private const val ACTION = "com.quicktext.LSPOSED_SYSTEM_FILL"
    private const val SYSTEM_PACKAGE = "android"
    private const val PREFS = "system_fill"
    private const val SELECTED = "selected"
    private const val MAX_TEXT_LENGTH = 32_768

    fun selected(context: Context): Boolean =
        context.getSharedPreferences(PREFS, 0).getBoolean(SELECTED, false)

    fun select(context: Context, selected: Boolean) {
        context.getSharedPreferences(PREFS, 0).edit().putBoolean(SELECTED, selected).apply()
    }

    suspend fun fill(context: Context, text: String): Boolean {
        if (text.isEmpty() || text.length > MAX_TEXT_LENGTH) return false
        return withTimeoutOrNull(6_000) {
            suspendCancellableCoroutine { reply ->
                val request = Intent(ACTION)
                    .setPackage(SYSTEM_PACKAGE)
                    .putExtra("text", text)
                    .putExtra("expires", SystemClock.elapsedRealtime() + 5_000)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                val result = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (!reply.isActive) return
                        val data = if (resultCode == Activity.RESULT_OK) resultData else null
                        reply.resume(data == "ok")
                    }
                }
                try {
                    context.sendOrderedBroadcast(
                        request,
                        null,
                        result,
                        Handler(Looper.getMainLooper()),
                        Activity.RESULT_CANCELED,
                        null,
                        null
                    )
                } catch (_: RuntimeException) {
                    if (reply.isActive) reply.resume(false)
                }
            }
        } ?: false
    }
}
