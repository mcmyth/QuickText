package com.quicktext

import android.app.UiAutomation
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.accessibility.QuickTextAccessibilityService
import com.quicktext.data.Phrase
import com.quicktext.data.QuickTextDatabase
import org.junit.Assert.*
import org.junit.Test

class OverlayRegressionTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private fun waitFor(check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 10000
        while (!check()) { if (SystemClock.uptimeMillis() > end) fail("条件等待超时"); SystemClock.sleep(100) }
    }
    private fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
        for (i in 0 until node.childCount) find(node.getChild(i), text)?.let { return it }
        return null
    }
    private fun locate(text: String) = ui.windows.firstNotNullOfOrNull { find(it.root, text) }
    private fun tap(text: String) {
        waitFor { locate(text) != null }
        val bounds = Rect(); locate(text)!!.getBoundsInScreen(bounds)
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(ui.injectInputEvent(event, true)); event.recycle()
        }
    }
    @Test fun actualTouchCloseAndInsert() {
        ui.serviceInfo = ui.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        // instrumentation 启动会停止原进程，重新绑定原本已启用的测试服务。
        ui.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
        val resolver = inst.targetContext.contentResolver
        val key = android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val previous = android.provider.Settings.Secure.getString(resolver, key).orEmpty()
        val component = "com.quicktext/com.quicktext.accessibility.QuickTextAccessibilityService"
        android.provider.Settings.Secure.putString(resolver, key, previous.split(':').filter { it != component }.joinToString(":"))
        SystemClock.sleep(500)
        android.provider.Settings.Secure.putString(resolver, key, (previous.split(':').filter { it.isNotBlank() } + component).distinct().joinToString(":"))
        android.provider.Settings.Secure.putInt(resolver, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        ui.dropShellPermissionIdentity()
        waitFor { QuickTextAccessibilityService.instance != null }
        val phrase = Phrase("回归测试词条", "中文🙂\nHello", "回归测试", false)
        val dao = QuickTextDatabase.get(inst.targetContext).phraseDao()
        phrase.id = dao.insert(phrase)
        val activity = inst.startActivitySync(Intent(inst.targetContext, FillTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as FillTestActivity
        val testRoot = InstrumentationRegistry.getArguments().getString("root") == "true"
        val oldRoot = RootAccess.enabled(inst.targetContext)
        val clipboard = activity.getSystemService(android.content.ClipboardManager::class.java)
        var originalClip: android.content.ClipData? = null
        try {
            RootAccess.setEnabled(inst.targetContext, testRoot)
            inst.runOnMainSync {
                activity.editor.requestFocus(); activity.editor.setSelection(1)
                val ime = activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                ime.showSoftInput(activity.editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
            waitFor { ui.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } }
            SystemClock.sleep(500)
            if (testRoot) inst.runOnMainSync {
                originalClip = clipboard.primaryClip
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Root regression", "原有剪贴板"))
            }
            inst.runOnMainSync { QuickTextAccessibilityService.overlay!!.showPanel("回归测试") }
            tap("QuickText 入口")
            waitFor { locate("搜索常用语") == null }
            inst.runOnMainSync { QuickTextAccessibilityService.overlay!!.showPanel("回归测试") }
            tap("回归测试词条")
            try {
                waitFor { locate("搜索常用语") == null }
            } catch (failure: AssertionError) {
                throw AssertionError("填充后面板未关闭，服务提示：${QuickTextAccessibilityService.instance?.lastFailure.orEmpty()}", failure)
            }
            inst.runOnMainSync {
                assertEquals("甲中文🙂\nHello乙", activity.editor.text.toString())
                assertEquals(1 + phrase.content.length, activity.editor.selectionStart)
                assertTrue(activity.editor.hasFocus())
            }
            assertTrue("填充后输入法仍可见", ui.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD })
            if (testRoot) {
                waitFor {
                    var restored = false
                    inst.runOnMainSync {
                        restored = activity.hasWindowFocus() && clipboard.primaryClip?.getItemAt(0)?.text?.toString() == "原有剪贴板"
                    }
                    restored
                }
                inst.runOnMainSync {
                    activity.editor.setText("甲乙丙")
                    activity.editor.setSelection(1, 2)
                    QuickTextAccessibilityService.overlay!!.showPanel("回归测试")
                }
                tap("回归测试词条")
                try {
                    waitFor { locate("搜索常用语") == null }
                } catch (failure: AssertionError) {
                    throw AssertionError("第二次 Root 填充后面板未关闭，服务提示：${QuickTextAccessibilityService.instance?.lastFailure.orEmpty()}", failure)
                }
                inst.runOnMainSync {
                    assertEquals("甲${phrase.content}丙", activity.editor.text.toString())
                    assertEquals(1 + phrase.content.length, activity.editor.selectionStart)
                    assertEquals("原有剪贴板", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
                }
                return
            }
            inst.runOnMainSync {
                activity.editor.setText("甲乙")
                activity.editor.setSelection(1)
                QuickTextAccessibilityService.overlay!!.showPanel("回归测试")
            }
            tap("搜索常用语")
            waitFor { locate("搜索常用语")?.isFocused == true }
            fun searchFor(query: String) {
                assertTrue(locate("搜索常用语")!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                    android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query) }))
            }
            searchFor("没有这样的词条")
            waitFor { locate("未找到匹配常用语") != null }
            searchFor("hello")
            tap("回归测试词条")
            waitFor { locate("搜索常用语") == null }
            inst.runOnMainSync {
                assertEquals("甲${phrase.content}乙", activity.editor.text.toString())
                assertTrue(activity.editor.hasFocus())
            }
            // 多次真实开关，检查旧窗口和任务是否残留。
            repeat(5) {
                inst.runOnMainSync { QuickTextAccessibilityService.overlay!!.showPanel("回归测试") }
                tap("QuickText 入口")
                waitFor { locate("搜索常用语") == null }
            }
            inst.runOnMainSync { activity.editor.setText("ABC"); activity.editor.setSelection(1,2) }
            inst.runOnMainSync { QuickTextAccessibilityService.overlay!!.showPanel("回归测试") }
            tap("回归测试词条")
            waitFor { locate("搜索常用语") == null }
            inst.runOnMainSync { assertEquals("A${phrase.content}C", activity.editor.text.toString()) }
            inst.runOnMainSync { QuickTextAccessibilityService.overlay!!.showPanel("回归测试") }
            waitFor { locate("搜索常用语") != null }
            inst.runOnMainSync { assertTrue(activity.focusSink.requestFocus()) }
            waitFor { locate("搜索常用语") == null }
            val outsideClicks = java.util.concurrent.atomic.AtomicInteger()
            inst.runOnMainSync {
                activity.editor.requestFocus()
                activity.editor.setOnClickListener { outsideClicks.incrementAndGet() }
                QuickTextAccessibilityService.overlay!!.showPanel("回归测试")
            }
            waitFor { locate("搜索常用语") != null }
            tap(activity.editor.text.toString())
            waitFor { locate("搜索常用语") == null && outsideClicks.get() == 1 }
            inst.runOnMainSync { assertTrue(activity.editor.hasFocus()) }
            // 面板先打开，随后回到原应用输入框：直接点击词条即可，无需关闭重开。
            inst.runOnMainSync {
                activity.editor.setText("甲乙")
                activity.focusSink.requestFocus()
                QuickTextAccessibilityService.overlay!!.showPanel("回归测试")
            }
            waitFor { locate("回归测试词条") != null }
            inst.runOnMainSync { activity.editor.requestFocus(); activity.editor.setSelection(1) }
            // 编辑框重新聚焦时系统可能调整窗口，等坐标稳定后再下注入触摸。
            ui.waitForIdle(250, 3000)
            tap("回归测试词条")
            waitFor { locate("搜索常用语") == null }
            inst.runOnMainSync { assertEquals("甲${phrase.content}乙", activity.editor.text.toString()) }
            // 密码框必须拒绝，拒绝后关闭按钮仍然能响应。
            inst.runOnMainSync {
                activity.editor.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                activity.editor.setText("secret"); activity.editor.setSelection(6)
                QuickTextAccessibilityService.overlay!!.showPanel("回归测试")
            }
            tap("回归测试词条")
            waitFor { locate("请点击原应用的普通输入框，再点词条即可") != null }
            tap("QuickText 入口")
            waitFor { locate("搜索常用语") == null }
            inst.runOnMainSync { assertEquals("secret", activity.editor.text.toString()) }
            // 跨包、跨进程的实际输入框，不通过 View 直接修改结果。
            inst.context.startActivity(Intent(inst.context, ExternalEditorActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            waitFor { locate("甲乙")?.packageName?.toString() == "com.quicktext.test" }
            tap("甲乙")
            locate("甲乙")!!.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, android.os.Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 1)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, 1)
            })
            waitFor { ui.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } }
            inst.runOnMainSync { QuickTextAccessibilityService.overlay!!.showPanel("回归测试") }
            tap("回归测试词条")
            waitFor { locate("搜索常用语") == null }
            waitFor { locate("甲${phrase.content}乙") != null }
            val external = locate("甲${phrase.content}乙")!!
            assertTrue(external.isFocused)
            assertEquals(1 + phrase.content.length, external.textSelectionStart)
            assertTrue(ui.windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD })
        } finally {
            RootAccess.setEnabled(inst.targetContext, oldRoot)
            dao.delete(phrase)
            inst.runOnMainSync {
                QuickTextAccessibilityService.overlay?.hidePanel()
                if (testRoot && activity.hasWindowFocus()) originalClip?.let(clipboard::setPrimaryClip) ?: clipboard.clearPrimaryClip()
                activity.finish()
            }
        }
    }
}
