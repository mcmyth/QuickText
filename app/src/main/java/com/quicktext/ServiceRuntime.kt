package com.quicktext

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ServiceState(val connected: Boolean = false, val handleVisible: Boolean = false)
object ServiceRuntime {
    private val mutable = MutableStateFlow(ServiceState())
    val state = mutable.asStateFlow()
    fun connected(value: Boolean) { mutable.value = if (value) mutable.value.copy(connected = true) else ServiceState() }
    fun handle(value: Boolean) { mutable.value = mutable.value.copy(handleVisible = value) }
}
