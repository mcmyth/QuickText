package com.quicktext

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ServiceState(val connected: Boolean = false, val handleVisible: Boolean = false)
object ServiceRuntime {
    internal fun selectedMode(context: android.content.Context): String =
        when (val saved = context.getSharedPreferences("fill_mode", 0).getString("mode", null)) {
            "LSPosed", "无障碍" -> saved
            null -> if (com.quicktext.fill.SystemFillEngine.selected(context)) "LSPosed" else ""
            else -> ""
        }

    private val mutable = MutableStateFlow(ServiceState())
    val state = mutable.asStateFlow()
    fun connected(value: Boolean) { mutable.value = mutable.value.copy(connected = value) }
    fun handle(value: Boolean) { mutable.value = mutable.value.copy(handleVisible = value) }
}
