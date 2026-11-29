package com.quicktext

import android.app.UiAutomation
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.accessibility.QuickTextAccessibilityService
import org.junit.Assert.*
import org.junit.Test

class HandleGestureTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ui = inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    private fun waitFor(check: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis()+10000
        while(!check()) { if(SystemClock.uptimeMillis()>deadline) fail("状态或手势响应超时");SystemClock.sleep(100) }
    }
    private fun find(n: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if(n==null)return null
        if(n.text?.toString()==text || n.contentDescription?.toString()==text)return n
        for(i in 0 until n.childCount)find(n.getChild(i),text)?.let{return it}
        return null
    }
    private fun node(text: String)=ui.windows.firstNotNullOfOrNull{find(it.root,text)}
    private fun bounds(text: String): Rect { waitFor{node(text)!=null};return Rect().also{node(text)!!.getBoundsInScreen(it)} }
    private fun send(action: Int,x: Float,y: Float,down: Long) {
        val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0)
        event.source=InputDevice.SOURCE_TOUCHSCREEN;assertTrue(ui.injectInputEvent(event,true));event.recycle()
    }
    private fun gesture(x: Float,y: Float,toX: Float,toY: Float,hold: Boolean=false) {
        val down=SystemClock.uptimeMillis();send(MotionEvent.ACTION_DOWN,x,y,down)
        if(hold)SystemClock.sleep(650)
        for(step in 1..12){send(MotionEvent.ACTION_MOVE,x+(toX-x)*step/12,y+(toY-y)*step/12,down);SystemClock.sleep(16)}
        send(MotionEvent.ACTION_UP,toX,toY,down);SystemClock.sleep(250)
    }
    private fun tap(text: String){val r=bounds(text);val now=SystemClock.uptimeMillis();send(MotionEvent.ACTION_DOWN,r.exactCenterX(),r.exactCenterY(),now);send(MotionEvent.ACTION_UP,r.exactCenterX(),r.exactCenterY(),now)}
    @Test fun dragSnapSwipeAndLiveStatus() {
        ui.serviceInfo=ui.serviceInfo.apply{flags=flags or 64}
        ui.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
        val resolver=inst.targetContext.contentResolver
        val key=Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val component="com.quicktext/com.quicktext.accessibility.QuickTextAccessibilityService"
        val original=Settings.Secure.getString(resolver,key).orEmpty().split(':').filter{it.isNotBlank()}
        val other=original.filter{it!=component}.joinToString(":")
        val enabled=(original+component).distinct().joinToString(":")
        try {
            Settings.Secure.putString(resolver,key,other);SystemClock.sleep(300)
            Settings.Secure.putString(resolver,key,enabled);Settings.Secure.putInt(resolver,"accessibility_enabled",1)
            waitFor{ServiceRuntime.state.value.connected}
            val main=inst.startActivitySync(Intent(inst.targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            waitFor{node(inst.targetContext.getString(R.string.accessibility_active))!=null}
            Settings.Secure.putString(resolver,key,other)
            waitFor{!ServiceRuntime.state.value.connected && node(inst.targetContext.getString(R.string.accessibility_inactive))!=null}
            Settings.Secure.putString(resolver,key,enabled)
            waitFor{ServiceRuntime.state.value.connected && node(inst.targetContext.getString(R.string.accessibility_active))!=null}
            val activity=inst.startActivitySync(Intent(inst.targetContext,FillTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as FillTestActivity
            inst.runOnMainSync{activity.editor.requestFocus()}
            val displaySize = android.graphics.Point()
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay.getRealSize(displaySize)
            val size = Rect(0, 0, displaySize.x, displaySize.y)
            var bar=bounds(inst.targetContext.getString(R.string.overlay_handle_description))
            gesture(bar.exactCenterX(),bar.exactCenterY(),size.left+bar.width()/2f,size.top+size.height()*.35f,true)
            waitFor{bounds(inst.targetContext.getString(R.string.overlay_handle_description)).left<=size.left+5}
            assertTrue(inst.targetContext.getSharedPreferences("quicktext_overlay",0).getBoolean("left_edge",false))
            bar=bounds(inst.targetContext.getString(R.string.overlay_handle_description))
            // 左边缘向外滑出，仍然可以唤出面板。
            gesture(bar.exactCenterX(),bar.exactCenterY(),1f,bar.exactCenterY())
            waitFor{node(inst.targetContext.getString(R.string.search_phrases))!=null};inst.runOnMainSync{assertTrue(activity.editor.hasFocus())};tap(inst.targetContext.getString(R.string.overlay_handle_description))
            bar=bounds(inst.targetContext.getString(R.string.overlay_handle_description))
            gesture(bar.exactCenterX(),bar.exactCenterY(),size.right-bar.width()/2f,size.top+size.height()*.55f,true)
            waitFor{bounds(inst.targetContext.getString(R.string.overlay_handle_description)).right>=size.right-5}
            assertFalse(inst.targetContext.getSharedPreferences("quicktext_overlay",0).getBoolean("left_edge",true))
            bar=bounds(inst.targetContext.getString(R.string.overlay_handle_description))
            val down = SystemClock.uptimeMillis()
            val x = bar.exactCenterX()
            val y = bar.exactCenterY()
            val panelField = com.quicktext.overlay.OverlayController::class.java.getDeclaredField("panel").apply { isAccessible = true }
            fun panelY(): Int {
                var result = 0
                inst.runOnMainSync {
                    val frame = panelField.get(QuickTextAccessibilityService.overlay) as android.widget.FrameLayout
                    result = (frame.layoutParams as android.view.WindowManager.LayoutParams).y
                }
                return result
            }
            fun previewX(): Float? {
                var result: Float? = null
                inst.runOnMainSync {
                    val frame = panelField.get(QuickTextAccessibilityService.overlay) as? android.widget.FrameLayout
                    val card = frame?.getChildAt(0)
                    if (card != null && card.width > 0 && card.alpha > 0f) {
                        result = (frame.layoutParams as android.view.WindowManager.LayoutParams).x.toFloat()
                    }
                }
                return result
            }
            send(MotionEvent.ACTION_DOWN, x, y, down)
            send(MotionEvent.ACTION_MOVE, x - bar.width() / 3f, y, down)
            waitFor { (previewX() ?: 0f) > 0f }
            val startOffset = checkNotNull(previewX())
            val startY = panelY()
            send(MotionEvent.ACTION_MOVE, x - bar.width(), y, down)
            waitFor { (previewX() ?: startOffset) < startOffset }
            send(MotionEvent.ACTION_UP, x - bar.width() * 2, y, down)
            waitFor{node(inst.targetContext.getString(R.string.search_phrases))!=null}
            assertEquals("面板从跟手到落位不应改变高度坐标", startY, panelY())
            tap(inst.targetContext.getString(R.string.overlay_handle_description))
            bar=bounds(inst.targetContext.getString(R.string.overlay_handle_description))
            gesture(bar.exactCenterX(),bar.exactCenterY(),size.right-1f,bar.exactCenterY())
            waitFor{node(inst.targetContext.getString(R.string.search_phrases))!=null};tap(inst.targetContext.getString(R.string.overlay_handle_description))
            val saved=bounds(inst.targetContext.getString(R.string.overlay_handle_description))
            // 新建控制器模拟服务重连，验证持久化位置恢复。
            inst.runOnMainSync{
                QuickTextAccessibilityService.overlay!!.removeAll()
                QuickTextAccessibilityService.overlay=com.quicktext.overlay.OverlayController(QuickTextAccessibilityService.instance!!).also{it.showHandle()}
            }
            val restored=bounds(inst.targetContext.getString(R.string.overlay_handle_description))
            assertEquals(saved.left,restored.left);assertEquals(saved.top,restored.top)
            inst.runOnMainSync{activity.finish();main.finish()}
        } finally { Settings.Secure.putString(resolver,key,enabled);ui.dropShellPermissionIdentity() }
    }
}
