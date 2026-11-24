package com.quicktext.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.quicktext.data.Phrase
import com.quicktext.data.PhraseDao
import com.quicktext.data.QuickTextDatabase

/**
 * Receives text captured by the LSPosed ClipboardService hook and persists it outside the
 * Activity lifecycle so copies from other applications are retained.
 */
class ClipboardCaptureReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val content = intent.getStringExtra(EXTRA_TEXT)?.takeIf { it.isNotBlank() } ?: return
        android.util.Log.i("QuickTextClipboard", "Received clipboard length=${content.length}")
        val pending = goAsync()
        val appContext = context.applicationContext
        Thread({
            try {
                val dao = QuickTextDatabase.get(appContext).phraseDao()
                val limit = appContext.getSharedPreferences(PREFS, 0)
                    .getInt(LIMIT, DEFAULT_LIMIT)
                    .coerceIn(1, MAX_LIMIT)
                dao.recordClip(Phrase(title(content), content, PhraseDao.CLIPBOARD, false), limit)
                android.util.Log.i("QuickTextClipboard", "Clipboard history saved")
            } catch (_: Throwable) {
                // A failed history write must not affect the application that copied the text.
            } finally {
                pending.finish()
            }
        }, "QuickTextClipboardSave").start()
    }

    private fun title(content: String): String {
        val firstLine = content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
        val end = firstLine.offsetByCodePoints(
            0,
            minOf(40, firstLine.codePointCount(0, firstLine.length))
        )
        return firstLine.substring(0, end)
    }

    companion object {
        const val ACTION = "com.quicktext.CLIPBOARD_CAPTURED"
        const val EXTRA_TEXT = "text"
        private const val PREFS = "clipboard_history"
        private const val LIMIT = "limit"
        private const val DEFAULT_LIMIT = 100
        private const val MAX_LIMIT = 1000
    }
}
