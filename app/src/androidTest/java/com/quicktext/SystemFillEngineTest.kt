package com.quicktext

import android.app.UiAutomation
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.fill.SystemFillEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class SystemFillEngineTest {
    @Test
    fun systemFrameworkPastesIntoFocusedEditor() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("system") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.getUiAutomation(
            UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        )
        // reuseEditor=true exercises an editor left focused across an APK replacement.
        // Do not launch, tap or refocus it: the reloaded bridge must recover existing service state.
        if (InstrumentationRegistry.getArguments().getString("reuseEditor") != "true") {
            context.startActivity(
                Intent()
                    .setClassName("com.quicktext.test", "com.quicktext.ExternalEditorActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        }
        val deadline = SystemClock.uptimeMillis() + 4_000
        while (focusedEditor(ui.rootInActiveWindow) == null &&
            SystemClock.uptimeMillis() < deadline
        ) delay(100)
        delay(600)

        assertEquals(SystemFillEngine.ModuleStatus.READY, SystemFillEngine.moduleStatus(context))
        assertEquals("甲乙", focusedEditor(ui.rootInActiveWindow)?.text?.toString())
        val inserted = "中文🙂\n第二行"
        assertTrue(SystemFillEngine.fill(context, inserted))
        var editor: AccessibilityNodeInfo? = null
        for (attempt in 0 until 20) {
            editor = focusedEditor(ui.rootInActiveWindow)
            if (editor?.text?.toString() == "甲${inserted}乙") break
            delay(100)
        }
        assertEquals("甲${inserted}乙", editor?.text?.toString())
        assertEquals(1 + inserted.length, editor?.textSelectionStart)
    }

    private fun focusedEditor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isFocused &&
            node.packageName?.toString() == "com.quicktext.test"
        ) return node
        for (index in 0 until node.childCount) {
            focusedEditor(node.getChild(index))?.let { return it }
        }
        return null
    }
}
