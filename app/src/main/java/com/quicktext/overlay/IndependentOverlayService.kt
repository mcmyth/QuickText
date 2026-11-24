package com.quicktext.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import android.provider.Settings
import com.quicktext.MainActivity
import com.quicktext.RootAccess
import com.quicktext.fill.SystemFillEngine
import kotlinx.coroutines.flow.MutableStateFlow

class IndependentOverlayService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val mode = com.quicktext.ServiceRuntime.selectedMode(this)
        if (intent?.action == STOP || !Settings.canDrawOverlays(this) || mode !in setOf("Root", "LSPosed")) {
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "QuickText 独立悬浮面板", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startForeground(41, Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentTitle("QuickText 独立悬浮面板")
            .setContentText(when {
                SystemFillEngine.selected(this) -> "点选词条，由系统框架直接填入原输入框"
                RootAccess.enabled(this) -> "点选词条，直接粘贴到原输入框"
                else -> "点击词条复制，在原应用中手动粘贴"
            })
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "关闭", stop).build())
            .build())
        if (controller == null) {
            val overlay = OverlayController(this, independent = true)
            try {
                if (!SystemFillEngine.selected(this) || edgeHandleEnabled(this)) overlay.showHandle()
                controller = overlay
                running.value = true
            } catch (_: SecurityException) {
                overlay.removeAll()
                stopSelf()
            }
        }
        return START_NOT_STICKY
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

        private const val CHANNEL = "quicktext_independent"
        private const val STOP = "com.quicktext.STOP_INDEPENDENT"
        internal val running = MutableStateFlow(false)
        internal var controller: OverlayController? = null
            private set
    }
}
