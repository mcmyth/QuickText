package com.quicktext

import android.content.ClipData
import android.content.ClipboardManager
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.data.PhraseDao
import com.quicktext.data.QuickTextDatabase
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ClipboardCaptureTest {
    @Test
    fun lsposedBridgeRecordsTextCopiedOutsideQuickText() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("xposed") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val text = "剪贴板历史测试-${UUID.randomUUID()}"
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("ClipboardCaptureTest", text))

        val dao = QuickTextDatabase.get(context).phraseDao()
        var recorded = false
        for (attempt in 0 until 50) {
            recorded = withContext(Dispatchers.IO) { dao.clipExists(text) }
            if (recorded) break
            delay(100)
        }
        assertTrue("系统剪贴板内容未进入 QuickText 历史", recorded)
    }
}
