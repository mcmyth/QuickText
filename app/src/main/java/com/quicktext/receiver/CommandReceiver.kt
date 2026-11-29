package com.quicktext.receiver
import com.quicktext.AppLanguage
import com.quicktext.R
import android.content.*
import com.quicktext.accessibility.QuickTextAccessibilityService
import com.quicktext.overlay.IndependentOverlayService
class CommandReceiver:BroadcastReceiver(){override fun onReceive(context:Context,intent:Intent){if(intent.action!="com.quicktext.COMMAND")return;val controller=when(com.quicktext.ServiceRuntime.selectedMode(context)){"无障碍"->QuickTextAccessibilityService.overlay;"LSPosed"->IndependentOverlayService.controller;else->null}
 if(controller==null){resultCode=1;resultData=AppLanguage.localizedContext(context).getString(R.string.command_service_unavailable);return}
 when(intent.getStringExtra("action")){"show"->controller.showPanelFromShell();"category"->controller.showPanelFromShell(intent.getStringExtra("name"));"hide"->controller.hidePanel();"toggle"->controller.toggle(fromShell = true);"handle_show"->controller.showHandle();"handle_hide"->controller.hideHandle();else->{resultCode=2;resultData=AppLanguage.localizedContext(context).getString(R.string.unknown_command);return}}
 resultCode=0;resultData=AppLanguage.localizedContext(context).getString(R.string.command_executed)
}}
