package com.quicktext

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.data.Phrase
import com.quicktext.data.PhraseBackup
import com.quicktext.data.PhraseDao
import com.quicktext.data.QuickTextDatabase
import java.io.ByteArrayOutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhraseBackupTest {
    @Test fun exportsAndMergesWithoutLosingOrderOrContent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = Room.inMemoryDatabaseBuilder(context, QuickTextDatabase::class.java).build()
        val restored = Room.inMemoryDatabaseBuilder(context, QuickTextDatabase::class.java).build()
        try {
            val dao = original.phraseDao()
            val first = dao.insert(Phrase(0, "报价", "第一行🙂\n第二行 %_\u0022", "客户", true, 8, 200))
            val second = dao.insert(Phrase("收到", "谢谢", "售后", false))
            dao.insert(Phrase("剪贴板历史", "不进入备份", PhraseDao.CLIPBOARD, false))
            dao.reorder(listOf(second, first))
            dao.reorderCategories(listOf("客户", "售后"))
            val output = ByteArrayOutputStream()
            assertEquals(2, PhraseBackup(original).exportTo(output))
            val backup = PhraseBackup(restored)
            assertEquals(PhraseBackup.ImportResult(2, 0), backup.importFrom(output.toByteArray().inputStream()))
            assertEquals(listOf("客户", "售后"), restored.phraseDao().backupCategories())
            val phrases = restored.phraseDao().backupPhrases()
            assertEquals(listOf("收到", "报价"), phrases.map { it.title })
            assertEquals("第一行🙂\n第二行 %_\u0022", phrases[1].content)
            assertTrue(phrases[1].favorite)
            assertEquals(8, phrases[1].useCount)
            assertEquals(200L, phrases[1].updatedAt)
            assertEquals(PhraseBackup.ImportResult(0, 2), backup.importFrom(output.toByteArray().inputStream()))
            val invalid = JSONObject(output.toString("UTF-8"))
            val records = invalid.getJSONArray("phrases")
            records.getJSONObject(0).put("title", "不应导入")
            records.getJSONObject(1).put("content", "")
            try {
                backup.importFrom(invalid.toString().byteInputStream())
                fail("无效备份应当整体拒绝")
            } catch (_: IllegalArgumentException) {
                assertEquals(listOf("收到", "报价"), restored.phraseDao().backupPhrases().map { it.title })
            }

            dao.insert(Phrase("新词条", "追加", "客户", false))
            val replacement = ByteArrayOutputStream()
            PhraseBackup(original).exportTo(replacement)
            assertEquals(PhraseBackup.ImportResult(1, 2), backup.importFrom(replacement.toByteArray().inputStream()))
            assertEquals(listOf("收到", "报价", "新词条"), restored.phraseDao().backupPhrases().map { it.title })
        } finally {
            original.close()
            restored.close()
        }
    }
}
