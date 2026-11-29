package com.quicktext

import android.app.UiAutomation
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.fill.SystemFillEngine
import com.quicktext.overlay.OverlayController
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class OverlayBackTest {
    @Test fun backClosesPanelAndStillHidesKeyboardOrLeavesPage() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("system") == "true")
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        assumeTrue(Settings.canDrawOverlays(context))
        assertTrue("System bridge must be active", SystemFillEngine.isModuleActive(context))
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or 64 }
        fun waitFor(check: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 8000
            while (!check()) {
                if (SystemClock.uptimeMillis() > deadline) fail("Back navigation did not complete")
                SystemClock.sleep(50)
            }
        }
        fun hasPanel(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            if (node.contentDescription?.toString() == inst.targetContext.getString(R.string.search_phrases)) return true
            return (0 until node.childCount).any { hasPanel(node.getChild(it)) }
        }
        fun panelVisible() = ui.windows.any { hasPanel(it.root) }
        fun keyboardVisible() = ui.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        fun back() {
            val now = SystemClock.uptimeMillis()
            assertTrue(ui.injectInputEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0), true))
            assertTrue(ui.injectInputEvent(KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0), true))
        }
        val activity = inst.startActivitySync(Intent(context, FillTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as FillTestActivity
        lateinit var overlay: OverlayController
        inst.runOnMainSync { overlay = OverlayController(context, independent = true) }
        try {
            waitFor { activity.hasWindowFocus() }
            inst.runOnMainSync {
                activity.editor.requestFocus()
                activity.getSystemService(InputMethodManager::class.java)
                    .showSoftInput(activity.editor, InputMethodManager.SHOW_IMPLICIT)
            }
            waitFor { keyboardVisible() }
            inst.runOnMainSync { overlay.showPanel() }
            waitFor { panelVisible() }
            back()
            waitFor { !panelVisible() && !keyboardVisible() }
            inst.runOnMainSync { assertFalse("Back must hide only the keyboard", activity.isFinishing) }

            inst.runOnMainSync { overlay.showPanel() }
            waitFor { panelVisible() }
            back()
            waitFor { activity.isDestroyed && !panelVisible() }
        } finally {
            inst.runOnMainSync { overlay.removeAll(); activity.finish() }
        }
    }
}
