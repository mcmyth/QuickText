package com.quicktext.fill

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal data class LsposedCapture(val packageName: String, val token: String)

/**
 * Client side of the LSPosed bridge. A probe returns a package-bound, short-lived token for the
 * currently focused native EditText. The fill request is explicit to that package and consumes the
 * token exactly once.
 */
internal object LsposedFillEngine {
    private const val ACTION = "com.quicktext.LSPOSED_FILL"
    private const val PREFS = "lsposed_fill"
    private const val SELECTED = "selected"
    private const val MAX_TEXT_LENGTH = 32_768

    fun selected(context: Context): Boolean =
        context.getSharedPreferences(PREFS, 0).getBoolean(SELECTED, false)

    fun select(context: Context, selected: Boolean) {
        context.getSharedPreferences(PREFS, 0).edit().putBoolean(SELECTED, selected).apply()
    }

    suspend fun capture(context: Context): LsposedCapture? {
        val reply = exchange(context, "probe") ?: return null
        val separator = reply.indexOf('|')
        if (separator <= 0 || separator == reply.lastIndex) return null
        val packageName = reply.substring(0, separator)
        val token = reply.substring(separator + 1)
        if (packageName == context.packageName || token.length !in 16..80) return null
        return try {
            UUID.fromString(token)
            LsposedCapture(packageName, token)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    suspend fun fill(context: Context, capture: LsposedCapture, text: String): Boolean {
        if (text.isEmpty() || text.length > MAX_TEXT_LENGTH) return false
        return exchange(
            context,
            "fill",
            capture.token,
            text,
            capture.packageName
        ) != null
    }

    private suspend fun exchange(
        context: Context,
        op: String,
        token: String? = null,
        text: String? = null,
        packageName: String? = null
    ): String? = withTimeoutOrNull(900) {
        suspendCancellableCoroutine { reply ->
            val request = Intent(ACTION)
                .putExtra("op", op)
                .putExtra("token", token)
                .putExtra("text", text)
                .putExtra("expires", SystemClock.elapsedRealtime() + 700)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            packageName?.let(request::setPackage)
            val result = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (!reply.isActive) return
                    val data = if (resultCode == Activity.RESULT_OK) resultData else null
                    reply.resume(data?.takeIf { it.isNotEmpty() })
                }
            }
            try {
                // The module receiver requires this signature permission for the sender. The fill
                // broadcast itself is explicit to the captured package so phrase text is not sent
                // as a globally discoverable implicit broadcast.
                context.sendOrderedBroadcast(
                    request,
                    null,
                    result,
                    Handler(Looper.getMainLooper()),
                    Activity.RESULT_CANCELED,
                    null,
                    null
                )
            } catch (failure: RuntimeException) {
                if (reply.isActive) reply.resume(null)
            }
        }
    }
}
