package com.quicktext

import com.quicktext.fill.SystemFillEngine
import com.quicktext.fill.SystemFillEngine.ModuleStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class ModuleStatusTest {
    @Test fun receiverAcknowledgementDoesNotMeanInputHooksAreReady() {
        assertEquals(ModuleStatus.RESTART_REQUIRED, SystemFillEngine.decodeModuleStatus("ok"))
        assertEquals(ModuleStatus.RESTART_REQUIRED, SystemFillEngine.decodeModuleStatus("restart_required"))
        assertEquals(ModuleStatus.UNAVAILABLE, SystemFillEngine.decodeModuleStatus(null))
    }

    @Test fun waitingForAnEditorIsDifferentFromFailedInitialization() {
        assertEquals(ModuleStatus.WAITING_INPUT, SystemFillEngine.decodeModuleStatus("waiting_input"))
        assertEquals(ModuleStatus.READY, SystemFillEngine.decodeModuleStatus("ready"))
    }
}
