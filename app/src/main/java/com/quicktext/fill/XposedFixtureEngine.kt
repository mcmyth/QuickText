package com.quicktext.fill

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal object XposedFixtureEngine {
    private const val TARGET = "com.quicktext.test"
    private const val ACTION = "com.quicktext.XPOSED_FIXTURE_FILL"
    private const val PREFS = "xposed_fixture"

    fun available(context: Context): Boolean =
        android.os.Build.VERSION.SDK_INT >= 33 && context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    fun enabled(context: Context): Boolean =
        available(context) && context.getSharedPreferences(PREFS, 0).getBoolean("enabled", false)

    fun enable(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, 0).edit().putBoolean("enabled", value).apply()
    }

    suspend fun capture(context: Context): String? = exchange(context, "probe")

    suspend fun fill(context: Context, token: String, text: String): Boolean =
        exchange(context, "fill", token, text) != null

    private suspend fun exchange(context: Context, op: String, token: String? = null, text: String? = null): String? {
        if (!enabled(context) || context.packageManager.checkSignatures(context.packageName, TARGET) != PackageManager.SIGNATURE_MATCH)
            return null
        return withTimeoutOrNull(800) {
            suspendCancellableCoroutine { reply ->
                val request = Intent(ACTION).setPackage(TARGET)
                    .putExtra("op", op)
                    .putExtra("token", token)
                    .putExtra("text", text)
                    .putExtra("expires", SystemClock.elapsedRealtime() + 650)
                context.sendOrderedBroadcast(request, null, object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        if (reply.isActive) reply.resume(if (resultCode == Activity.RESULT_OK) resultData ?: "" else null)
                    }
                }, null, Activity.RESULT_CANCELED, null, null)
            }
        }
    }
}
