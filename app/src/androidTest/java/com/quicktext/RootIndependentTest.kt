package com.quicktext

import android.app.UiAutomation
import android.content.ClipData
import android.content.Intent
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.accessibility.QuickTextAccessibilityService
import com.quicktext.fill.RootClipboardSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Opt-in emulator test for the Root-only path; it deliberately disables QuickText accessibility. */
class RootIndependentTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private fun waitFor(check: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 10_000
        while (!check()) { if (SystemClock.uptimeMillis() > until) fail("条件等待超时"); SystemClock.sleep(80) }
    }

    @Test fun rootPastesWithoutAccessibility() = runBlocking {
        val context = inst.targetContext
        val resolver = context.contentResolver
        val key = android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ui.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
        val previous = android.provider.Settings.Secure.getString(resolver, key).orEmpty()
        val component = "com.quicktext/com.quicktext.accessibility.QuickTextAccessibilityService"
        android.provider.Settings.Secure.putString(resolver, key, previous.split(':').filter { it != component }.joinToString(":"))
        ui.dropShellPermissionIdentity()
        try {
            waitFor { QuickTextAccessibilityService.instance == null }
            val activity = inst.startActivitySync(Intent(context, FillTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as FillTestActivity
            val clipboard = activity.getSystemService(android.content.ClipboardManager::class.java)
            inst.runOnMainSync {
                activity.editor.requestFocus(); activity.editor.setText("甲乙"); activity.editor.setSelection(1)
                clipboard.setPrimaryClip(ClipData.newPlainText("before", "原剪贴板"))
            }
            val insertion = "中文🙂\nRoot"
            val session = RootClipboardSession(context, insertion) { action -> action() }
            assertTrue(session.stage { activity.hasWindowFocus() && activity.editor.hasFocus() })
            assertTrue("Magisk 未授权 QuickText", RootAccess.paste())
            SystemClock.sleep(180)
            session.restore()
            inst.runOnMainSync {
                assertEquals("甲${insertion}乙", activity.editor.text.toString())
                assertEquals(1 + insertion.length, activity.editor.selectionStart)
                assertEquals("原剪贴板", clipboard.primaryClip!!.getItemAt(0).text)
            }
        } finally {
            ui.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
            android.provider.Settings.Secure.putString(resolver, key, previous)
            ui.dropShellPermissionIdentity()
        }
    }
}
