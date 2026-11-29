package com.quicktext

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.overlay.OverlayController
import org.junit.Assert.*
import org.junit.Test

class HandleVisibilityTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val handle = OverlayController::class.java.getDeclaredField("handle").apply { isAccessible = true }
    private val update = OverlayController::class.java.getDeclaredMethod("updateKeyboardHandle", Boolean::class.javaPrimitiveType).apply { isAccessible = true }

    private fun waitFor(check: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 3000
        while (true) {
            var done = false
            inst.runOnMainSync { done = check() }
            if (done) return
            assertTrue("Handle animation did not complete", SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(32)
        }
    }

    @Test fun transientImeHideKeepsTheSameHandleWindow() {
        lateinit var overlay: OverlayController
        lateinit var original: View
        inst.runOnMainSync {
            overlay = OverlayController(inst.targetContext, true)
            update.invoke(overlay, true)
        }
        try {
            waitFor { (handle.get(overlay) as? View)?.isAttachedToWindow == true }
            inst.runOnMainSync { original = handle.get(overlay) as View }
            repeat(4) {
                inst.runOnMainSync { update.invoke(overlay, false) }
                SystemClock.sleep(60)
                inst.runOnMainSync {
                    update.invoke(overlay, true)
                    assertSame(original, handle.get(overlay))
                    assertTrue(original.isAttachedToWindow)
                }
            }
            inst.runOnMainSync { update.invoke(overlay, false) }
            waitFor { handle.get(overlay) == null && original.parent == null }
        } finally { inst.runOnMainSync { overlay.removeAll() } }
    }

    @Test fun transientImeShowDoesNotInterruptHandleExitOrReopenIt() {
        lateinit var overlay: OverlayController
        lateinit var original: View
        inst.runOnMainSync {
            overlay = OverlayController(inst.targetContext, true)
            overlay.showHandle()
            original = handle.get(overlay) as View
        }
        try {
            waitFor { original.isAttachedToWindow }
            inst.runOnMainSync {
                overlay.hideHandle()
                update.invoke(overlay, true)
                assertTrue((original.layoutParams as WindowManager.LayoutParams).flags and
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
                update.invoke(overlay, false)
            }
            waitFor { handle.get(overlay) == null && original.parent == null }

            inst.runOnMainSync {
                update.invoke(overlay, true)
                assertNull(handle.get(overlay))
                update.invoke(overlay, false)
            }
            SystemClock.sleep(300)
            inst.runOnMainSync { assertNull(handle.get(overlay)) }

            inst.runOnMainSync { update.invoke(overlay, true) }
            waitFor { (handle.get(overlay) as? View)?.isAttachedToWindow == true }
        } finally { inst.runOnMainSync { overlay.removeAll() } }
    }

    @Test fun handleSlidesInFromEitherEdgeWithoutMovingItsWindow() {
        val prefs = inst.targetContext.getSharedPreferences("quicktext_overlay", 0)
        val saved = prefs.all["left_edge"] as? Boolean
        try {
            for (left in listOf(true, false)) {
                lateinit var overlay: OverlayController
                lateinit var window: ViewGroup
                lateinit var bar: View
                var initialX = 0
                inst.runOnMainSync {
                    prefs.edit().putBoolean("left_edge", left).apply()
                    overlay = OverlayController(inst.targetContext, true)
                    overlay.showHandle()
                    window = handle.get(overlay) as ViewGroup
                    bar = window.getChildAt(0)
                    initialX = (window.layoutParams as WindowManager.LayoutParams).x
                    assertTrue(if (left) bar.translationX < 0 else bar.translationX > 0)
                    if (left) assertEquals(0, initialX) else assertTrue(initialX > 0)
                }
                try {
                    val deadline = SystemClock.uptimeMillis() + 3000
                    while (true) {
                        var finished = false
                        inst.runOnMainSync { finished = window.isAttachedToWindow && kotlin.math.abs(bar.translationX) < 0.1f }
                        if (finished) break
                        assertTrue("Handle entrance did not finish", SystemClock.uptimeMillis() < deadline)
                        SystemClock.sleep(32)
                    }
                    inst.runOnMainSync {
                        assertEquals(0f, bar.translationX, 0.1f)
                        assertEquals(initialX, (window.layoutParams as WindowManager.LayoutParams).x)
                        overlay.showHandle()
                        assertSame(window, handle.get(overlay))
                        assertEquals(0f, bar.translationX, 0.1f)
                        overlay.hideHandle()
                        assertSame(window, handle.get(overlay))
                        assertTrue(window.isAttachedToWindow)
                        assertTrue((window.layoutParams as WindowManager.LayoutParams).flags and
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
                    }
                    waitFor { kotlin.math.abs(bar.translationX) > 0.1f }
                    inst.runOnMainSync {
                        assertTrue(if (left) bar.translationX < 0 else bar.translationX > 0)
                        overlay.showHandle()
                        assertSame(window, handle.get(overlay))
                        assertEquals(0, (window.layoutParams as WindowManager.LayoutParams).flags and
                            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
                    }
                    waitFor { window.isAttachedToWindow && kotlin.math.abs(bar.translationX) < 0.1f }
                    inst.runOnMainSync { overlay.hideHandle() }
                    waitFor { handle.get(overlay) == null && window.parent == null }
                } finally { inst.runOnMainSync { overlay.removeAll() } }
            }
        } finally {
            inst.runOnMainSync {
                prefs.edit().apply {
                    if (saved == null) remove("left_edge") else putBoolean("left_edge", saved)
                }.apply()
            }
        }
    }
}
