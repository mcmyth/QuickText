package com.quicktext

import android.app.UiAutomation
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.overlay.OverlayController
import org.junit.Assert.*
import org.junit.Test

class OverlayWindowLifecycleTest {
    private val inst = InstrumentationRegistry.getInstrumentation()

    @Test fun hideBeforeFirstTraversalRemovesEveryWindow() {
        val removed = mutableListOf<View>()
        val field = OverlayController::class.java.getDeclaredField("handle").apply { isAccessible = true }
        inst.runOnMainSync {
            val overlay = OverlayController(inst.targetContext, independent = true)
            try {
                repeat(8) {
                    overlay.showHandle()
                    removed += field.get(overlay) as View
                    overlay.hideHandle()
                }
            } finally { overlay.removeAll() }
        }
        inst.waitForIdleSync()
        inst.runOnMainSync { assertTrue(removed.all { it.parent == null && !it.isAttachedToWindow }) }
    }

    @Test fun keyboardOnlyHandleTracksExternalImeAfterPanelSearch() {
        val context = inst.targetContext
        val prefs = context.getSharedPreferences("overlay_settings", 0)
        val positionPrefs = context.getSharedPreferences("quicktext_overlay", 0)
        val savedHeight = positionPrefs.all["height_ratio"] as? Float
        val savedEdge = positionPrefs.all["left_edge"] as? Boolean
        val originalKeyboard = prefs.all["keyboard_only"] as? Boolean
        val originalEdge = prefs.all["edge_handle"] as? Boolean
        val activity = inst.startActivitySync(android.content.Intent(context, FillTestActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as FillTestActivity
        val ime = activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        lateinit var controller: OverlayController
        val handle = OverlayController::class.java.getDeclaredField("handle").apply { isAccessible = true }
        val panel = OverlayController::class.java.getDeclaredField("panel").apply { isAccessible = true }
        fun waitFor(label: String, check: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 8000
            while (true) {
                var ok = false
                inst.runOnMainSync { ok = check() }
                if (ok) return
                assertTrue(label, SystemClock.uptimeMillis() < deadline)
                SystemClock.sleep(60)
            }
        }
        fun openIme() {
            inst.runOnMainSync { activity.editor.requestFocus(); ime.showSoftInput(activity.editor, 0) }
            var visibleSince = 0L
            waitFor("外部键盘显示后白条没有稳定出现") {
                val now = SystemClock.uptimeMillis()
                val visible = activity.editor.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true &&
                    (handle.get(controller) as? View)?.isAttachedToWindow == true
                if (!visible) visibleSince = 0L else if (visibleSince == 0L) visibleSince = now
                visible && now - visibleSince >= 500
            }
        }
        try {
            inst.runOnMainSync {
                prefs.edit().putBoolean("edge_handle",true).putBoolean("keyboard_only",true).apply()
                controller = OverlayController(context, true)
                controller.refreshHandleVisibility()
            }
            openIme()
            inst.runOnMainSync { controller.showPanel() }
            fun find(v: View, label: String): View? {
                if (v.contentDescription == label) return v
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i),label)?.let { return it }
                return null
            }
            waitFor("面板没有打开") { (panel.get(controller) as? View)?.hasWindowFocus() == true }
            inst.runOnMainSync { find(panel.get(controller) as View,inst.targetContext.getString(R.string.search_phrases))!!.performClick() }
            waitFor("搜索没有获取焦点") { find(panel.get(controller) as View,inst.targetContext.getString(R.string.search_field))?.isFocused == true }
            val t = SystemClock.uptimeMillis()
            val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            for (a in listOf(0,1)) {
                val e = android.view.MotionEvent.obtain(t,SystemClock.uptimeMillis(),a,activity.resources.displayMetrics.widthPixels/2f,100f,0)
                e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(ui.injectInputEvent(e,true)) } finally { e.recycle() }
            }
            waitFor("点外部后面板没有关闭") { panel.get(controller) == null }
            inst.runOnMainSync { ime.hideSoftInputFromWindow(activity.editor.windowToken,0) }
            waitFor("输入法收起后白条残留") { handle.get(controller) == null }
            openIme()
            lateinit var bar: View
            val start = IntArray(2)
            inst.runOnMainSync {
                bar = handle.get(controller) as View
                bar.getLocationOnScreen(start)
            }
            val x = start[0] + bar.width / 2f
            val y = start[1] + bar.height / 2f
            val shift = if (y > activity.resources.displayMetrics.heightPixels / 2f) -130f else 130f
            val down = SystemClock.uptimeMillis()
            fun move(action: Int, pos: Float) {
                val e = android.view.MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,pos,0)
                e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(ui.injectInputEvent(e,true)) } finally { e.recycle() }
            }
            move(0,y)
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout().toLong() + 120)
            move(2,y+shift)
            move(1,y+shift)
            waitFor("键盘再次弹出后白条无法长按拖动") {
                val end = IntArray(2)
                bar.getLocationOnScreen(end)
                bar.isAttachedToWindow && kotlin.math.abs(end[1]-start[1]) > 50
            }
        } finally {
            inst.runOnMainSync {
                controller.removeAll()
                prefs.edit().apply {
                    if (originalKeyboard == null) remove("keyboard_only") else putBoolean("keyboard_only",originalKeyboard)
                    if (originalEdge == null) remove("edge_handle") else putBoolean("edge_handle",originalEdge)
                }.apply()
                positionPrefs.edit().apply {
                    if (savedHeight == null) remove("height_ratio") else putFloat("height_ratio",savedHeight)
                    if (savedEdge == null) remove("left_edge") else putBoolean("left_edge",savedEdge)
                }.apply()
                activity.finish()
            }
        }
    }

    @Test fun outsideTapClosesSearchAndReleasesShellHandle() {
        val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.serviceInfo = ui.serviceInfo.apply { flags = flags or 64 }
        lateinit var controller: OverlayController
        val panelField = OverlayController::class.java.getDeclaredField("panel").apply { isAccessible = true }
        val handleField = OverlayController::class.java.getDeclaredField("handle").apply { isAccessible = true }
        val foreground = inst.startActivitySync(android.content.Intent(inst.targetContext, FillTestActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        inst.runOnMainSync { controller = OverlayController(inst.targetContext, true); controller.showPanelFromShell() }
        fun waitFor(check: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 8000
            while (!check()) { assertTrue("等待窗口状态超时", SystemClock.uptimeMillis() < deadline); SystemClock.sleep(60) }
        }
        fun find(n: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (n == null || n.contentDescription == label) return n
            for (i in 0 until n.childCount) find(n.getChild(i), label)?.let { return it }
            return null
        }
        fun node(label: String) = ui.windows.firstNotNullOfOrNull { find(it.root, label) }
        fun tap(x: Float, y: Float) {
            val t = SystemClock.uptimeMillis()
            for (action in listOf(0, 1)) {
                val e = android.view.MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, x, y, 0)
                e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(ui.injectInputEvent(e, true)) } finally { e.recycle() }
            }
        }
        try {
            waitFor {
                var ready = false
                inst.runOnMainSync {
                    val view = panelField.get(controller) as? View
                    val flags = (view?.layoutParams as? android.view.WindowManager.LayoutParams)?.flags
                    ready = view?.hasWindowFocus() == true && flags != null &&
                        (flags and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
                }
                ready && node(inst.targetContext.getString(R.string.search_phrases)) != null
            }
            val button = android.graphics.Rect()
            node(inst.targetContext.getString(R.string.search_phrases))!!.getBoundsInScreen(button)
            tap(button.exactCenterX(), button.exactCenterY())
            waitFor { node(inst.targetContext.getString(R.string.search_field))?.isFocused == true }
            lateinit var panel: View
            lateinit var bar: View
            inst.runOnMainSync { panel = panelField.get(controller) as View; bar = handleField.get(controller) as View }
            tap(foreground.resources.displayMetrics.widthPixels / 2f, 100f)
            waitFor {
                var detached = false
                inst.runOnMainSync { detached = panel.parent == null && bar.parent == null }
                detached
            }
        } finally { inst.runOnMainSync { controller.removeAll(); foreground.finish() } }
    }
}




