package com.quicktext

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ServiceState(val connected: Boolean = false, val handleVisible: Boolean = false)
object ServiceRuntime {
    private fun modePrefs(context: android.content.Context) =
        context.getSharedPreferences("fill_mode", 0)

    internal fun selectedMode(context: android.content.Context): String =
        when (val mode = modePrefs(context).getString("mode", null)) {
            "LSPosed", "无障碍" -> mode
            else -> ""
        }

    internal fun selectMode(context: android.content.Context, mode: String) {
        modePrefs(context).edit().putString("mode", mode).apply()
    }

    private val mutable = MutableStateFlow(ServiceState())
    val state = mutable.asStateFlow()
    fun connected(value: Boolean) { mutable.value = mutable.value.copy(connected = value) }
    fun handle(value: Boolean) { mutable.value = mutable.value.copy(handleVisible = value) }
}
