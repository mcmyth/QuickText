package com.quicktext.receiver
import android.content.*
import com.quicktext.accessibility.QuickTextAccessibilityService
import com.quicktext.overlay.IndependentOverlayService
class CommandReceiver:BroadcastReceiver(){override fun onReceive(context:Context,intent:Intent){if(intent.action!="com.quicktext.COMMAND")return;val controller=when(com.quicktext.ServiceRuntime.selectedMode(context)){"无障碍"->QuickTextAccessibilityService.overlay;"Root","LSPosed"->IndependentOverlayService.controller;else->null}
 if(controller==null){resultCode=1;resultData="无障碍服务和独立面板都未运行";return}
 when(intent.getStringExtra("action")){"show"->controller.showPanel();"favorites"->controller.showPanel("收藏");"category"->controller.showPanel(intent.getStringExtra("name")?:"全部");"hide"->controller.hidePanel();"toggle"->controller.toggle();"handle_show"->controller.showHandle();"handle_hide"->controller.hideHandle();else->{resultCode=2;resultData="未知命令";return}}
 resultCode=0;resultData="已执行界面操作"
}}
