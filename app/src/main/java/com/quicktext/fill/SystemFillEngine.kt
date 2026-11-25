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
 * Sends text to the system_server bridge, which commits it through the current focused input
 * connection without using the clipboard or key events for text insertion.
 * Back navigation is forwarded separately after the overlay releases its window.
 */
internal object SystemFillEngine {
    private const val ACTION = "com.quicktext.LSPOSED_SYSTEM_FILL"
    private const val SYSTEM_PACKAGE = "android"
    const val MAX_TEXT_LENGTH = 32_768

    enum class ModuleStatus { READY, WAITING_INPUT, RESTART_REQUIRED, UNAVAILABLE }

    internal fun decodeModuleStatus(reply: String?): ModuleStatus = when (reply) {
        "ready" -> ModuleStatus.READY
        "waiting_input" -> ModuleStatus.WAITING_INPUT
        // Older modules only acknowledged the receiver; they did not check their input hooks.
        "restart_required", "ok" -> ModuleStatus.RESTART_REQUIRED
        else -> ModuleStatus.UNAVAILABLE
    }

    suspend fun moduleStatus(context: Context): ModuleStatus = decodeModuleStatus(exchange(context, null))

    suspend fun isModuleActive(context: Context): Boolean =
        moduleStatus(context) in setOf(ModuleStatus.READY, ModuleStatus.WAITING_INPUT)

    suspend fun fill(context: Context, text: String): Boolean {
        if (text.isEmpty() || text.length > MAX_TEXT_LENGTH) return false
        return exchange(context, text) == "ok"
    }

    suspend fun pressBack(context: Context): Boolean = exchange(context, null, back = true) == "ok"

    private suspend fun exchange(context: Context, text: String?, back: Boolean = false): String? {
        return withTimeoutOrNull(if (text == null) 1_500L else 6_000L) {
            suspendCancellableCoroutine { reply ->
                val request = Intent(ACTION)
                    .setPackage(SYSTEM_PACKAGE)
                    .apply {
                        if (back) putExtra("back", true)
                        else if (text == null) putExtra("status_only", true)
                        else putExtra("text", text)
                    }
                    .putExtra("expires", SystemClock.elapsedRealtime() + if (back) 1_000 else 5_000)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                val result = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (!reply.isActive) return
                        val data = if (resultCode == Activity.RESULT_OK) resultData else null
                        reply.resume(data)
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
                    if (reply.isActive) reply.resume(null)
                }
            }
        }
    }
}
