package com.quicktext

import android.app.UiAutomation
import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class UiLifecycleTest {
    @Test fun editorSurvivesRotationAndDarkTheme() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val ui=inst.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        ui.serviceInfo=ui.serviceInfo.apply{flags=flags or 64}
        ui.adoptShellPermissionIdentity(android.Manifest.permission.WRITE_SECURE_SETTINGS)
        val resolver=inst.targetContext.contentResolver
        val serviceKey=android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val component="com.quicktext/com.quicktext.accessibility.QuickTextAccessibilityService"
        val services=android.provider.Settings.Secure.getString(resolver,serviceKey).orEmpty().split(':').filter{it.isNotBlank()}
        android.provider.Settings.Secure.putString(resolver,serviceKey,services.filter{it!=component}.joinToString(":"))
        SystemClock.sleep(300)
        android.provider.Settings.Secure.putString(resolver,serviceKey,(services+component).distinct().joinToString(":"))
        android.provider.Settings.Secure.putInt(resolver,"accessibility_enabled",1)
        ui.dropShellPermissionIdentity()
        SystemClock.sleep(1000)
        fun nodes():List<AccessibilityNodeInfo>{
            val result=mutableListOf<AccessibilityNodeInfo>()
            fun visit(n:AccessibilityNodeInfo?){if(n==null)return;result.add(n);for(i in 0 until n.childCount)visit(n.getChild(i))}
            ui.windows.filter{it.type==1 && (it.isFocused || it.isActive)}.forEach{visit(it.root)}
            return result
        }
        fun waitFor(check:()->Boolean){val end=SystemClock.uptimeMillis()+10000;while(!check()){if(SystemClock.uptimeMillis()>end)fail("界面恢复超时 nodes=${nodes().mapNotNull{it.text?.toString()?:it.contentDescription?.toString()}} windows=${ui.windows.map{it.type to it.isFocused}}");SystemClock.sleep(100)}}
        fun tap(text:String){waitFor{nodes().any{it.text?.toString()==text || it.contentDescription?.toString()==text}};val n=nodes().first{it.text?.toString()==text || it.contentDescription?.toString()==text};val r=android.graphics.Rect();n.getBoundsInScreen(r);val now=SystemClock.uptimeMillis();for(a in listOf(0,1)){val e=MotionEvent.obtain(now,SystemClock.uptimeMillis(),a,r.exactCenterX(),r.exactCenterY(),0);e.source=InputDevice.SOURCE_TOUCHSCREEN;ui.injectInputEvent(e,true);e.recycle()}}
        fun shell(command:String)=android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command)).bufferedReader().use{it.readText()}
        val previousState=shell("cmd uimode night")
        val previous=when { previousState.contains("yes")->"yes";previousState.contains("no")->"no";previousState.contains("custom")->"custom";else->"auto" }
        try {
            val main=inst.startActivitySync(Intent(inst.targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            inst.runOnMainSync {
                (main.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(main.window.decorView.windowToken,0)
            }
            SystemClock.sleep(400)
            tap(inst.targetContext.getString(R.string.add_phrase))
            waitFor{nodes().count{it.isEditable}==3}
            val fields=nodes().filter{it.isEditable}
            val title="旋转保留标题";val body="旋转后仍保留🙂\n第二行"
            fields[0].performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,title)})
            fields[2].performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,android.os.Bundle().apply{putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,body)})
            ui.setRotation(UiAutomation.ROTATION_FREEZE_90)
            waitFor{nodes().any{it.isEditable && it.text?.toString()==body} && nodes().any{it.isEditable && it.text?.toString()==title}}
            ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
            waitFor{nodes().any{it.isEditable && it.text?.toString()==body}}
            shell("cmd uimode night yes")
            SystemClock.sleep(700)
            waitFor{nodes().any{it.isEditable && it.text?.toString()==body}}
            waitFor {
                val bitmap=ui.takeScreenshot()!!
                val dark=android.graphics.Color.luminance(bitmap.getPixel(12,bitmap.height/2))<.3f
                bitmap.recycle();dark
            }
        } finally {
            shell("cmd uimode night $previous")
            ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }
}
