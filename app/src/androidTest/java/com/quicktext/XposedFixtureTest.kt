package com.quicktext

import android.content.Intent
import android.os.SystemClock
import android.app.UiAutomation
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.fill.XposedFixtureEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class XposedFixtureTest {
    @Test fun directInsertionAndStaleTargetRejection() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("xposed") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        assertFalse("测试前必须关闭 QuickText 无障碍", enabled.orEmpty().split(':').any { it.startsWith("com.quicktext/") })
        val wasEnabled = XposedFixtureEngine.enabled(context)
        XposedFixtureEngine.enable(context, true)
        try {
            context.startActivity(Intent().setClassName("com.quicktext.test", "com.quicktext.ExternalEditorActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            var session: String? = null
            val deadline = SystemClock.uptimeMillis() + 8000
            while (session == null && SystemClock.uptimeMillis() < deadline) {
                session = XposedFixtureEngine.capture(context)
                if (session == null) kotlinx.coroutines.delay(250)
            }
            assertNotNull("LSPosed 测试作用域未返回有效输入框", session)
            val token = checkNotNull(session)
            assertTrue(XposedFixtureEngine.fill(context, token, "中文🙂\n第二行"))
            fun focusedEditor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null) return null
                if (node.isEditable && node.isFocused && node.packageName?.toString() == "com.quicktext.test") return node
                for (i in 0 until node.childCount) focusedEditor(node.getChild(i))?.let { return it }
                return null
            }
            val inserted = "中文🙂\n第二行"
            val editor = checkNotNull(focusedEditor(ui.rootInActiveWindow))
            assertEquals("甲${inserted}乙", editor.text.toString())
            assertEquals(1 + inserted.length, editor.textSelectionStart)
            assertFalse("一次性请求不得重放", XposedFixtureEngine.fill(context, token, "不应写入"))
            val next = checkNotNull(XposedFixtureEngine.capture(context))
            context.startActivity(Intent(context, FillTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            instrumentation.waitForIdleSync()
            kotlinx.coroutines.delay(350)
            assertFalse("切换窗口后不得填充旧输入框", XposedFixtureEngine.fill(context, next, "不应写入"))
        } finally {
            XposedFixtureEngine.enable(context, wasEnabled)
        }
    }
}
