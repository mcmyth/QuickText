package com.quicktext.overlay

import com.quicktext.AppLanguage
import com.quicktext.R
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import com.quicktext.MainActivity
import com.quicktext.BackgroundSettings
import kotlinx.coroutines.flow.MutableStateFlow

class IndependentOverlayService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val mode = com.quicktext.ServiceRuntime.selectedMode(this)
        if (intent?.action == STOP || !BackgroundSettings.needsService(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val languageContext = AppLanguage.localizedContext(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, languageContext.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val overlayMode = mode == "LSPosed"
        startForeground(41, Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle(if (overlayMode) languageContext.getString(R.string.notification_channel) else languageContext.getString(R.string.notification_running))
            .setContentText(if (overlayMode) languageContext.getString(R.string.notification_lsposed) else languageContext.getString(R.string.notification_accessibility))
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, languageContext.getString(R.string.close), stop).build())
            .build())
        if (!overlayMode) clearPanel()
        if (overlayMode && controller == null) {
            val overlay = OverlayController(this, independent = true)
            try {
                overlay.refreshHandleVisibility()
                controller = overlay
                running.value = true
            } catch (_: SecurityException) {
                overlay.removeAll()
                stopSelf()
            }
        }
        return if (BackgroundSettings.keepAlive(this)) START_STICKY else START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        controller?.onConfigurationChanged()
    }

    override fun onDestroy() {
        clearPanel()
        super.onDestroy()
    }

    companion object {
        internal fun clearPanel() {
            controller?.removeAll()
            controller = null
            running.value = false
        }

        internal fun edgeHandleEnabled(context: android.content.Context): Boolean =
            context.getSharedPreferences("overlay_settings", MODE_PRIVATE).getBoolean("edge_handle", true)

        internal fun setEdgeHandleEnabled(context: android.content.Context, enabled: Boolean) {
            context.getSharedPreferences("overlay_settings", MODE_PRIVATE).edit()
                .putBoolean("edge_handle", enabled).apply()
        }

        internal fun keyboardOnly(context: android.content.Context): Boolean =
            context.getSharedPreferences("overlay_settings", MODE_PRIVATE).getBoolean("keyboard_only", false)

        internal fun setKeyboardOnly(context: android.content.Context, enabled: Boolean) {
            context.getSharedPreferences("overlay_settings", MODE_PRIVATE).edit()
                .putBoolean("keyboard_only", enabled).apply()
        }

        private const val CHANNEL = "quicktext_independent"
        private const val STOP = "com.quicktext.STOP_INDEPENDENT"
        internal val running = MutableStateFlow(false)
        internal var controller: OverlayController? = null
            private set
    }
}
