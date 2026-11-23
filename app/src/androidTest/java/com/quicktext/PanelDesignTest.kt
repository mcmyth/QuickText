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
            waitFor{node("关闭面板")!=null && node("产品报价")!=null}
            SystemClock.sleep(300)
            ui.takeScreenshot()!!.let{image->java.io.File(inst.targetContext.cacheDir,"panel-light.png").outputStream().use{image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};image.recycle()}
            tap("筛选收藏");waitFor{node("收到，稍后回复")!=null && node("产品报价")==null}
            tap("筛选全部");waitFor{node("产品报价")!=null}
            tap("关闭面板")
            val exitSamples=mutableListOf<Float>()
            repeat(12){inst.runOnMainSync{exitSamples.add(animatedCard.alpha)};SystemClock.sleep(16)}
            assertTrue("收起有中间动画帧",exitSamples.any{it>0f && it<1f})
            assertEquals(0f,exitSamples.last(),.01f)
            android.util.Log.i("QTPanelMotion","exit alpha=$exitSamples")
            waitFor{node("关闭面板")==null};SystemClock.sleep(100)
            // 反复开关，覆盖旧退出动画尚未结束时再次打开的情况。
            repeat(3){inst.runOnMainSync{QuickTextAccessibilityService.overlay!!.showPanel()};waitFor{node("关闭面板")!=null};tap("关闭面板")}
            shell("cmd uimode night yes");SystemClock.sleep(600)
            inst.runOnMainSync{QuickTextAccessibilityService.overlay!!.showPanel()}
            waitFor{node("关闭面板")!=null && node("产品报价")!=null};SystemClock.sleep(300)
            ui.takeScreenshot()!!.let{image->java.io.File(inst.targetContext.cacheDir,"panel-dark.png").outputStream().use{image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)};image.recycle()}
            tap("关闭面板");waitFor{node("关闭面板")==null}
        }finally{
            inst.runOnMainSync{QuickTextAccessibilityService.overlay?.hidePanel(true);activity.finish()}
            samples.forEach{dao.delete(it)};shell("cmd uimode night $night")
        }
    }
}
