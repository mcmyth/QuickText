package com.quicktext

import android.app.UiAutomation
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.accessibility.QuickTextAccessibilityService
import kotlinx.coroutines.runBlocking
import org.junit.Test

class RealAppsTest {
 @Test fun inspectChrome() {
  val inst=InstrumentationRegistry.getInstrumentation()
  val ui=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
  ui.serviceInfo=ui.serviceInfo.apply { flags=flags or 64 }
  ui.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
  val resolver=inst.targetContext.contentResolver; val key=android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
  val previous=android.provider.Settings.Secure.getString(resolver,key).orEmpty();val component="com.quicktext/com.quicktext.accessibility.QuickTextAccessibilityService"
  android.provider.Settings.Secure.putString(resolver,key,previous.split(':').filter{it!=component}.joinToString(":"));SystemClock.sleep(300)
  android.provider.Settings.Secure.putString(resolver,key,(previous.split(':').filter{it.isNotBlank()}+component).distinct().joinToString(":"));android.provider.Settings.Secure.putInt(resolver,"accessibility_enabled",1);ui.dropShellPermissionIdentity()
  SystemClock.sleep(1500)
  inst.runOnMainSync { QuickTextAccessibilityService.overlay!!.showHandle() }
  val pkg=InstrumentationRegistry.getArguments().getString("pkg") ?: "com.android.chrome"
  val web=InstrumentationRegistry.getArguments().getString("web")?.toInt()
  val complex = InstrumentationRegistry.getArguments().getString("complex") == "true"
  val webUrl = if (complex) "http://127.0.0.1:8881/?complex" else "http://127.0.0.1:8881/"
  val launch=if(pkg=="com.android.chrome")Intent(Intent.ACTION_VIEW,android.net.Uri.parse(if(web!=null) webUrl else "about:blank")).setPackage(pkg) else Intent(Intent.ACTION_SENDTO,android.net.Uri.parse("smsto:5550100")).setPackage(pkg)
  inst.targetContext.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
  SystemClock.sleep(2000)
  fun byId(id:String):AccessibilityNodeInfo? {
   if(web!=null){
    val nodes=mutableListOf<AccessibilityNodeInfo>()
    fun visit(n:AccessibilityNodeInfo?){if(n==null)return;if(n.isEditable && n.viewIdResourceName!="com.android.chrome:id/url_bar")nodes.add(n);for(i in 0 until n.childCount)visit(n.getChild(i))}
    ui.windows.filter{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION}.forEach{visit(it.root)}
    return nodes.getOrNull(web)
   }
   return ui.windows.firstNotNullOfOrNull { it.root?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull() }
  }
  if(pkg=="com.android.chrome") {
   if(web!=null){for(attempt in 0..59){if(byId("")!=null)break;SystemClock.sleep(200)}}
   val initial=byId("com.android.chrome:id/url_bar")!!
   if(web!=null){
    initial.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    SystemClock.sleep(200)
    val rect=android.graphics.Rect();byId("")!!.getBoundsInScreen(rect);val now=SystemClock.uptimeMillis()
    for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)){
     val event=android.view.MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,rect.exactCenterX(),rect.exactCenterY(),0);event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN;ui.injectInputEvent(event,true);event.recycle()
    }
   }else initial.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   SystemClock.sleep(700)
  } else {
   byId("com.google.android.apps.messaging:id/compose_message_text")!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
   SystemClock.sleep(700)
  }
  val inputId=if(pkg=="com.android.chrome")"com.android.chrome:id/url_bar" else "com.google.android.apps.messaging:id/compose_message_text"
  fun waitUntil(check:()->Boolean){val deadline=SystemClock.uptimeMillis()+6000;while(!check()){if(SystemClock.uptimeMillis()>deadline)org.junit.Assert.fail("$pkg：${QuickTextAccessibilityService.instance?.lastFailure}");SystemClock.sleep(100)}}
  fun textNode(n:AccessibilityNodeInfo?,text:String):AccessibilityNodeInfo?{if(n==null)return null;if(n.text?.toString()==text || n.contentDescription?.toString()==text)return n;for(i in 0 until n.childCount)textNode(n.getChild(i),text)?.let{return it};return null}
  fun findText(text:String)=ui.windows.firstNotNullOfOrNull{textNode(it.root,text)}
  val dao=com.quicktext.data.QuickTextDatabase.get(inst.targetContext).phraseDao()
  val phrase=com.quicktext.data.Phrase("真实应用验证词条",if(web==1 || web==2)"中文🙂\n下一行" else "QuickText测试🙂","真实应用验证",false);phrase.id=dao.insert(phrase)
  try {
   for(mode in 0..2){
    val old=if(mode==0)"" else "甲乙丙"
    val input=byId(inputId)!!
    org.junit.Assert.assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,old)}))
    SystemClock.sleep(200)
    if(mode>0)org.junit.Assert.assertTrue(byId(inputId)!!.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION,android.os.Bundle().apply{putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,1);putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,if(mode==1)1 else 2)}))
    SystemClock.sleep(200)
    inst.runOnMainSync{QuickTextAccessibilityService.overlay!!.showPanel("真实应用验证")}
    waitUntil{findText(phrase.title)!=null}
    waitUntil { findText("QuickText 入口") != null }
    val bar = checkNotNull(findText("QuickText 入口"))
    run {
     val barBounds = android.graphics.Rect().also(bar::getBoundsInScreen)
     val panelWindow = ui.windows.first { textNode(it.root, "搜索常用语") != null }
     val panelBounds = android.graphics.Rect().also(panelWindow::getBoundsInScreen)
     // 面板固定纵向锚点，加载词条后不会随实际高度重新居中。
     org.junit.Assert.assertTrue("面板偏离白条：bar=$barBounds panel=$panelBounds",
      barBounds.centerY() in panelBounds.top..panelBounds.bottom)
    }
    val rect=android.graphics.Rect();findText(phrase.title)!!.getBoundsInScreen(rect)
    val now=SystemClock.uptimeMillis()
    for(action in listOf(android.view.MotionEvent.ACTION_DOWN,android.view.MotionEvent.ACTION_UP)){
     val event=android.view.MotionEvent.obtain(now,SystemClock.uptimeMillis(),action,rect.exactCenterX(),rect.exactCenterY(),0);event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN;org.junit.Assert.assertTrue(ui.injectInputEvent(event,true));event.recycle()
    }
    val expected=when(mode){0->phrase.content;1->"甲${phrase.content}乙丙";else->"甲${phrase.content}丙"}
    waitUntil{findText("搜索常用语")==null}
    waitUntil{byId(inputId)?.text?.toString()==expected}
    org.junit.Assert.assertTrue(byId(inputId)!!.isFocused)
    val cursor=if(web==2)QuickTextAccessibilityService.instance!!.inputMethod!!.currentInputConnection!!.getSurroundingText(100000,100000,0)!!.selectionStart else byId(inputId)!!.textSelectionStart
    org.junit.Assert.assertEquals((if(mode==0)0 else 1)+phrase.content.length,cursor)
    if(web==2){
     org.junit.Assert.assertTrue(runBlocking{QuickTextAccessibilityService.instance!!.fill("尾")})
     val followup=when(mode){0->phrase.content+"尾";1->"甲${phrase.content}尾乙丙";else->"甲${phrase.content}尾丙"}
     waitUntil{byId(inputId)?.text?.toString()==followup}
    }
    org.junit.Assert.assertTrue(ui.windows.any{it.type==android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD})
   }
  } finally {
   inst.runOnMainSync{QuickTextAccessibilityService.overlay?.hidePanel()};dao.delete(phrase)
   // 清理本测试写入的草稿，不触碰发送按钮。
   byId(inputId)?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"")})
  }
 }
}
