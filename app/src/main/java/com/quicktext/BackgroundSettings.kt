package com.quicktext

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.quicktext.overlay.IndependentOverlayService

internal object BackgroundSettings {
    enum class Option(val key: String) {
        HideRecents("hide_recents"), KeepAlive("keep_alive"), StartOnBoot("start_on_boot")
    }

    private fun prefs(context: Context) = context.getSharedPreferences("background_options", Context.MODE_PRIVATE)

    fun enabled(context: Context, option: Option): Boolean = prefs(context).getBoolean(option.key, false)

    fun set(context: Context, option: Option, enabled: Boolean) {
        prefs(context).edit().putBoolean(option.key, enabled).apply()
    }

    fun applyRecents(context: Context) {
        val exclude = enabled(context, Option.HideRecents)
        context.getSystemService(ActivityManager::class.java).appTasks.forEach { task ->
            try {
                task.setExcludeFromRecents(exclude)
            } catch (_: IllegalArgumentException) {
                // The task may have been removed since appTasks was read.
            }
        }
    }

    fun keepAlive(context: Context): Boolean =
        enabled(context, Option.KeepAlive) &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun needsService(context: Context): Boolean = when (ServiceRuntime.selectedMode(context)) {
        "LSPosed" -> Settings.canDrawOverlays(context)
        "无障碍" -> keepAlive(context) &&
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                .orEmpty().split(':').any {
                    android.content.ComponentName.unflattenFromString(it) ==
                        android.content.ComponentName(context, com.quicktext.accessibility.QuickTextAccessibilityService::class.java)
                }
        else -> false
    }

    fun syncService(context: Context) {
        val intent = Intent(context, IndependentOverlayService::class.java)
        try {
            if (needsService(context)) context.startForegroundService(intent) else context.stopService(intent)
        } catch (_: IllegalStateException) {
            // Android may restrict foreground service starts on this device.
        } catch (_: SecurityException) {
            // Required permission may have changed since checking.
        }
    }
}
