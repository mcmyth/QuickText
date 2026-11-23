package com.quicktext

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.quicktext.data.Phrase
import com.quicktext.data.PhraseDao
import com.quicktext.data.QuickTextDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PhraseManagementTest {
    @Test fun clipboardKeepsNewestAndNeverTrimsRegularPhrases() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, QuickTextDatabase::class.java).build()
        try {
            val dao = db.phraseDao()
            val regular = dao.insert(Phrase("普通词条", "保留", "客服", true))
            for (i in 1..102) dao.recordClip(Phrase("复制 $i", "内容 $i", PhraseDao.CLIPBOARD, false), 100)
            dao.recordClip(Phrase("重复", "内容 102", PhraseDao.CLIPBOARD, false), 100)
            val clips = dao.observe("", PhraseDao.CLIPBOARD).first()
            assertEquals(100, clips.size)
            assertEquals("内容 102", clips.first().content)
            assertEquals("内容 3", clips.last().content)
            dao.trimClips(2)
            assertEquals(listOf("内容 102", "内容 101"), dao.observe("", PhraseDao.CLIPBOARD).first().map { it.content })
            assertEquals(listOf(regular), dao.observe("", "全部").first().map { it.id })
            assertEquals(listOf("客服"), dao.categories().first())
        } finally { db.close() }
    }

    @Test fun batchMoveAndRenameUpdateOnlyTheirTargets() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, QuickTextDatabase::class.java).build()
        try {
            val dao = db.phraseDao()
            val first = dao.insert(Phrase("A", "甲", "客服", true))
            val second = dao.insert(Phrase("B", "乙", "全部", false))
            val third = dao.insert(Phrase("C", "丙", "其他", false))
            dao.moveMany(listOf(first, second), "客服", 100)
            assertEquals(listOf(first, second), dao.observe("", "客服").first().map { it.id })
            dao.reorderCategories(listOf("其他", "客服"))
            assertEquals(listOf("其他", "客服"), dao.categories().first())
            dao.reorderCategories(listOf("客服", "其他"))
            try {
                dao.renameCategory("客服", "其他", 150)
                org.junit.Assert.fail("不得合并到已有分类")
            } catch (_: IllegalArgumentException) {
                assertEquals(2, dao.observe("", "客服").first().size)
            }
            dao.renameCategory("客服", "售后", 200)
            assertEquals(listOf("售后", "其他"), dao.categories().first())
            assertEquals(listOf(first, second), dao.observe("", "售后").first().map { it.id })
            assertEquals(listOf(first), dao.observe("", "收藏").first().map { it.id })
            assertEquals(emptyList<Phrase>(), dao.observe("", "客服").first())
            assertEquals(listOf(third), dao.observe("", "其他").first().map { it.id })
            dao.moveMany(listOf(second), "全部", 300)
            assertEquals(listOf(first), dao.observe("", "售后").first().map { it.id })
            assertEquals(1, dao.removeCategory("售后", 400))
            assertEquals(emptyList<Phrase>(), dao.observe("", "售后").first())
            assertEquals(listOf("其他"), dao.categories().first())
            val retained = dao.observe("", "收藏").first().single()
            assertEquals(first, retained.id)
            assertEquals("甲", retained.content)
            assertEquals("全部", retained.category)
            assertEquals(listOf(first, second, third), dao.observe("", "全部").first().map { it.id })
        } finally { db.close() }
    }

    @Test fun reorderEditAndDeleteKeepUnselectedPhrases() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, QuickTextDatabase::class.java).build()
        try {
            val dao = db.phraseDao()
            val first = dao.insert(Phrase("Alpha", "甲🙂", "客服", true).apply { useCount = 3 })
            val second = dao.insert(Phrase("Beta", "乙", "客服", false))
            val third = dao.insert(Phrase("Gamma", "丙", "全部", false))
            dao.reorder(listOf(third, first, second))
            assertEquals(listOf(third, first, second), dao.observe("", "全部").first().map { it.id })
            dao.edit(first, "Updated", "甲🙂\n第二行", "客服", true, 10)
            val edited = dao.observe("updated", "收藏").first().single()
            assertEquals(3, edited.useCount)
            assertEquals("甲🙂\n第二行", edited.content)
            dao.deleteMany(listOf(second, third))
            assertEquals(listOf(first), dao.observe("", "全部").first().map { it.id })
        } finally { db.close() }
    }
}
