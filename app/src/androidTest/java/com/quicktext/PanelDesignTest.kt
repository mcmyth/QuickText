package com.quicktext

import android.app.UiAutomation
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.accessibility.QuickTextAccessibilityService
import com.quicktext.data.*
import org.junit.Assert.*
import org.junit.Test

class PanelDesignTest {
    @Test fun previewThemesFiltersAndClose() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val ui=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.serviceInfo=ui.serviceInfo.apply{flags=flags or 64}
        fun find(n:AccessibilityNodeInfo?,text:String):AccessibilityNodeInfo?{
            if(n==null)return null
            if(n.text?.toString()==text || n.contentDescription?.toString()==text)return n
            for(i in 0 until n.childCount)find(n.getChild(i),text)?.let{return it};return null
        }
        fun node(text:String)=ui.windows.firstNotNullOfOrNull{find(it.root,text)}
        fun waitFor(check:()->Boolean){val end=SystemClock.uptimeMillis()+10000;while(!check()){if(SystemClock.uptimeMillis()>end)fail("面板状态未更新");SystemClock.sleep(80)}}
        fun tap(text:String){waitFor{node(text)!=null};val r=android.graphics.Rect();node(text)!!.getBoundsInScreen(r);val now=SystemClock.uptimeMillis();for(action in listOf(0,1)){val event=android.view.MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,r.exactCenterX(),r.exactCenterY(),0);event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN;assertTrue(ui.injectInputEvent(event,true));event.recycle()}}
        fun shell(command:String)=android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command)).bufferedReader().use{it.readText()}
        val oldMode=shell("cmd uimode night")
        val night=when{oldMode.contains("yes")->"yes";oldMode.contains("no")->"no";oldMode.contains("custom")->"custom";else->"auto"}
        ui.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
        val resolver=inst.targetContext.contentResolver;val key=Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val component="com.quicktext/com.quicktext.accessibility.QuickTextAccessibilityService"
        val original=Settings.Secure.getString(resolver,key).orEmpty().split(':').filter{it.isNotBlank()}
        Settings.Secure.putString(resolver,key,original.filter{it!=component}.joinToString(":"));SystemClock.sleep(300)
        Settings.Secure.putString(resolver,key,(original+component).distinct().joinToString(":"));Settings.Secure.putInt(resolver,"accessibility_enabled",1)
        ui.dropShellPermissionIdentity();waitFor{QuickTextAccessibilityService.instance!=null}
        val dao=QuickTextDatabase.get(inst.targetContext).phraseDao()
        val samples=listOf("收到，稍后回复","产品报价","确认收货信息","感谢您的支持").mapIndexed{i,title->Phrase(title,"$title：这是演示内容。","界面预览",i==0).also{it.id=dao.insert(it)}}
        val clip = Phrase("剪贴板测试词条", "剪贴板测试内容", PhraseDao.CLIPBOARD, false).also { it.id = dao.insert(it) }
        val overflow = (1..8).map { index ->
            Phrase("分类测试 $index", "测试", "滚动测试分类 $index", false).also {
                it.sortOrder = Long.MAX_VALUE
                it.id = dao.insert(it)
            }
        }
        val activity=inst.startActivitySync(Intent(inst.targetContext,FillTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as FillTestActivity
        try{
            shell("cmd uimode night no");SystemClock.sleep(500)
            inst.runOnMainSync{QuickTextAccessibilityService.overlay!!.showPanel()}
            val panelField=com.quicktext.overlay.OverlayController::class.java.getDeclaredField("panel").apply{isAccessible=true}
            var frame:android.widget.FrameLayout?=null
            waitFor{inst.runOnMainSync{frame=panelField.get(QuickTextAccessibilityService.overlay) as? android.widget.FrameLayout};frame!=null}
            val animatedCard=frame!!.getChildAt(0)
            val enterSamples=mutableListOf<Float>()
            repeat(18){inst.runOnMainSync{enterSamples.add(animatedCard.alpha)};SystemClock.sleep(16)}
            assertTrue("展开有中间动画帧",enterSamples.any{it>0f && it<1f})
            assertEquals(1f,enterSamples.last(),.01f)
            android.util.Log.i("QTPanelMotion","enter alpha=$enterSamples")
            waitFor{node(inst.targetContext.getString(R.string.search_phrases))!=null && node("产品报价")!=null}
            SystemClock.sleep(300)
            ui.takeScreenshot()!!.let{image->java.io.File(inst.targetContext.cacheDir,"panel-light.png").outputStream().use{image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};image.recycle()}
            val clipboardFilter = inst.targetContext.getString(
                R.string.filter_category, inst.targetContext.getString(R.string.clipboard)
            )
            tap(clipboardFilter)
            waitFor { node(inst.targetContext.getString(R.string.clipboard_unavailable_in_accessibility)) != null }
            assertNull(node(clip.title))
            tap(inst.targetContext.getString(R.string.filter_category, inst.targetContext.getString(R.string.all_categories)))
            waitFor { node("产品报价") != null }
            waitFor { node(inst.targetContext.getString(R.string.filter_category, "界面预览")) != null }
            val card = frame!!.getChildAt(0) as android.widget.LinearLayout
            val toolbar = card.getChildAt(0) as android.widget.LinearLayout
            val slot = toolbar.getChildAt(0) as android.widget.FrameLayout
            val strip = slot.getChildAt(0) as android.widget.HorizontalScrollView
            val stripLocation = IntArray(2)
            fun swipeCategories(left: Boolean) {
                inst.waitForIdleSync()
                SystemClock.sleep(180)
                inst.runOnMainSync { strip.getLocationOnScreen(stripLocation) }
                val down = SystemClock.uptimeMillis()
                // 从可点击的分类标签开始，避开边缘和标签间的空隙。
                val start = if (left) {
                    val chip = android.graphics.Rect()
                    node(inst.targetContext.getString(R.string.filter_category, "界面预览"))?.getBoundsInScreen(chip)
                    if (chip.isEmpty) .7f else ((chip.exactCenterX() - stripLocation[0]) / strip.width).coerceIn(.4f, .85f)
                } else .22f
                val end = if (left) .08f else .88f
                for (step in 0..9) {
                    val x = stripLocation[0] + strip.width * (start + (end - start) * step / 9)
                    val event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(),
                        when (step) { 0 -> 0; 9 -> 1; else -> 2 }, x, stripLocation[1] + strip.height / 2f, 0)
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    assertTrue(ui.injectInputEvent(event, true))
                    event.recycle()
                    SystemClock.sleep(20)
                }
            }
            swipeCategories(left = true)
            var offset = 0
            var geometry = ""
            inst.runOnMainSync {
                offset = strip.scrollX
                geometry = "location=${stripLocation.toList()} size=${strip.width}x${strip.height} content=${strip.getChildAt(0).width}"
            }
            assertTrue("分类未滚动: $geometry offset=$offset", offset > 0)
            assertNotNull("左滑分类不会关闭面板", node(inst.targetContext.getString(R.string.search_phrases)))
            swipeCategories(left = false)
            assertNotNull("右滑分类不会关闭面板", node(inst.targetContext.getString(R.string.search_phrases)))
            tap(inst.targetContext.getString(R.string.overlay_handle_description))
            val exitSamples=mutableListOf<Float>()
            repeat(12){inst.runOnMainSync{exitSamples.add(animatedCard.alpha)};SystemClock.sleep(16)}
            assertTrue("收起有中间动画帧",exitSamples.any{it>0f && it<1f})
            assertEquals(0f,exitSamples.last(),.01f)
            android.util.Log.i("QTPanelMotion","exit alpha=$exitSamples")
            waitFor{node(inst.targetContext.getString(R.string.search_phrases))==null};SystemClock.sleep(100)
            // 反复开关，覆盖旧退出动画尚未结束时再次打开的情况。
            repeat(3){inst.runOnMainSync{QuickTextAccessibilityService.overlay!!.showPanel()};waitFor{node(inst.targetContext.getString(R.string.search_phrases))!=null};tap(inst.targetContext.getString(R.string.overlay_handle_description))}
            for (fling in listOf(false, true)) {
                inst.runOnMainSync { QuickTextAccessibilityService.overlay!!.showPanel() }
                waitFor { node(inst.targetContext.getString(R.string.search_phrases)) != null }
                val title = android.graphics.Rect().also { node(inst.targetContext.getString(R.string.search_phrases))!!.getBoundsInScreen(it) }
                val startX = title.exactCenterX()
                val y = title.exactCenterY()
                val density = inst.targetContext.resources.displayMetrics.density
                val left = inst.targetContext.getSharedPreferences("quicktext_overlay", 0).getBoolean("left_edge", false)
                val distance = (if (left) -1 else 1) * density * if (fling) 48 else 95
                val down = SystemClock.uptimeMillis()
                var eventIndex = 0
                fun send(action: Int, x: Float) {
                    val eventTime = if (fling) down + eventIndex++ * 7 else SystemClock.uptimeMillis()
                    val event = android.view.MotionEvent.obtain(down, eventTime, action, x, y, 0)
                    event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
                    assertTrue(ui.injectInputEvent(event, true))
                    event.recycle()
                }
                send(0, startX)
                for (step in 1..6) {
                    send(2, startX + distance * step / 6)
                    if (!fling) SystemClock.sleep(35)
                }
                send(1, startX + distance)
                waitFor { node(inst.targetContext.getString(R.string.search_phrases)) == null }
            }
            shell("cmd uimode night yes");SystemClock.sleep(600)
            inst.runOnMainSync{QuickTextAccessibilityService.overlay!!.showPanel()}
            waitFor{node(inst.targetContext.getString(R.string.search_phrases))!=null && node("产品报价")!=null};SystemClock.sleep(300)
            ui.takeScreenshot()!!.let{image->java.io.File(inst.targetContext.cacheDir,"panel-dark.png").outputStream().use{image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};image.recycle()}
            tap(inst.targetContext.getString(R.string.overlay_handle_description));waitFor{node(inst.targetContext.getString(R.string.search_phrases))==null}
        }finally{
            inst.runOnMainSync{QuickTextAccessibilityService.overlay?.hidePanel(true);activity.finish()}
            (samples + overflow + clip).forEach{dao.delete(it)};shell("cmd uimode night $night")
        }
    }
}
