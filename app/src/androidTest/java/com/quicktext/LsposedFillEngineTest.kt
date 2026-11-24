package com.quicktext

import android.app.UiAutomation
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.fill.LsposedCapture
import com.quicktext.fill.LsposedFillEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LsposedFillEngineTest {
    @Test
    fun packageBoundTokenInsertsOnceAndRejectsStaleWindow() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("xposed") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.getUiAutomation(
            UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        )
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        assertFalse(
            "测试前必须关闭 QuickText 无障碍",
            enabled.orEmpty().split(':').any { it.startsWith("com.quicktext/") }
        )

        context.startActivity(
            Intent()
                .setClassName("com.quicktext.test", "com.quicktext.ExternalEditorActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        var capture: LsposedCapture? = null
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (capture == null && SystemClock.uptimeMillis() < deadline) {
            capture = LsposedFillEngine.capture(context)
            if (capture == null) delay(250)
        }
        val first = checkNotNull(capture) { "LSPosed 作用域中未发现测试输入框" }
        assertEquals("com.quicktext.test", first.packageName)
        assertNotNull(first.token)

        val inserted = "中文🙂\n第二行"
        assertTrue(LsposedFillEngine.fill(context, first, inserted))
        fun focusedEditor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isEditable && node.isFocused &&
                node.packageName?.toString() == "com.quicktext.test") return node
            for (index in 0 until node.childCount) {
                focusedEditor(node.getChild(index))?.let { return it }
            }
            return null
        }
        val editor = checkNotNull(focusedEditor(ui.rootInActiveWindow))
        assertEquals("甲${inserted}乙", editor.text.toString())
        assertEquals(1 + inserted.length, editor.textSelectionStart)
        assertFalse("一次性令牌不得重放", LsposedFillEngine.fill(context, first, "不应写入"))

        val next = checkNotNull(LsposedFillEngine.capture(context))
        assertNotEquals(first.token, next.token)
        context.startActivity(
            Intent(context, FillTestActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        instrumentation.waitForIdleSync()
        delay(350)
        assertFalse("切换窗口后不得填充旧输入框", LsposedFillEngine.fill(context, next, "不应写入"))

        context.startActivity(
            Intent()
                .setClassName("com.quicktext.test", "com.quicktext.ExternalEditorActivity")
                .putExtra("password", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        delay(350)
        assertNull("密码框不得暴露填充令牌", LsposedFillEngine.capture(context))
    }
}
