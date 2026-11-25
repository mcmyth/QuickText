package com.quicktext.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.quicktext.BackgroundSettings

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED &&
            BackgroundSettings.enabled(context, BackgroundSettings.Option.StartOnBoot) &&
            BackgroundSettings.needsService(context)
        ) {
            BackgroundSettings.syncService(context)
        }
    }
}
