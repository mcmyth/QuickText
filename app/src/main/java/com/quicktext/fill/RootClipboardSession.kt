package com.quicktext.fill

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import java.util.UUID
import kotlinx.coroutines.delay

/** One user-initiated Root paste, with conditional clipboard restoration. */
internal class RootClipboardSession(
    context: Context,
    private val content: String,
    private val withFocus: suspend (suspend () -> Boolean) -> Boolean
) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private val label = "QuickText Root ${UUID.randomUUID()}"
    private var previous: ClipData? = null
    private var staged = false
    private var stagedAt = 0L

    suspend fun stage(canContinue: () -> Boolean): Boolean = withFocus {
        if (!canContinue()) return@withFocus false
        previous = clipboard.primaryClip
        if (previous == null && clipboard.hasPrimaryClip()) return@withFocus false
        if (previous?.let { clip ->
                (0 until clip.itemCount).any { index ->
                    val item = clip.getItemAt(index)
                    item.text == null || item.uri != null || item.intent != null
                }
            } == true) return@withFocus false
        val temporary = ClipData.newPlainText(label, content)
        temporary.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
            putString(NONCE, label)
        }
        clipboard.setPrimaryClip(temporary)
        staged = true
        stagedAt = installedTimestamp()
        // 模拟器可能立刻回写没有标签的纯文本，等系统时间戳稳定后再交还焦点。
        delay(65)
        if (!canContinue()) return@withFocus false
        val settledAt = installedTimestamp()
        if (settledAt == 0L) return@withFocus false
        stagedAt = settledAt
        true
    }

    suspend fun restore(): Boolean {
        if (!staged) return true
        return withFocus {
            val current = clipboard.primaryClip
            val isOurs = current?.description?.label?.toString() == label ||
                current?.description?.extras?.getString(NONCE) == label ||
                (stagedAt > 0 && current != null && current.description.timestamp == stagedAt && sameText(current))
            if (isOurs) previous?.let(clipboard::setPrimaryClip) ?: clipboard.clearPrimaryClip()
            true
        }
    }

    private fun sameText(clip: ClipData): Boolean =
        clip.itemCount == 1 && clip.getItemAt(0).text?.toString() == content

    private fun installedTimestamp(): Long =
        clipboard.primaryClip?.takeIf(::sameText)?.description?.timestamp ?: 0L

    private companion object { const val NONCE = "com.quicktext.root.clip_nonce" }
}
