package com.quicktext.data

import androidx.annotation.StringRes
import com.quicktext.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Callable

internal class InvalidBackupException(@param:StringRes val messageRes: Int) : IllegalArgumentException()

internal class PhraseBackup(private val db: QuickTextDatabase) {
    data class ImportResult(val added: Int, val skipped: Int)
    private data class Key(val title: String, val content: String, val category: String)

    fun exportTo(output: OutputStream): Int {
        val dao = db.phraseDao()
        val (categories, phrases) = db.runInTransaction(Callable {
            dao.backupCategories() to dao.backupPhrases()
        })
        val records = JSONArray()
        for (phrase in phrases) records.put(JSONObject().apply {
            put("title", phrase.title)
            put("content", phrase.content)
            put("category", phrase.category)
            put("favorite", phrase.favorite)
            put("useCount", phrase.useCount)
            put("updatedAt", phrase.updatedAt)
        })
        val backup = JSONObject()
            .put("format", "QuickText")
            .put("version", 1)
            .put("categories", JSONArray(categories))
            .put("phrases", records)
        val bytes = backup.toString(2).toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { throw InvalidBackupException(R.string.backup_export_too_large) }
        output.write(bytes)
        return phrases.size
    }

    fun importFrom(input: InputStream): ImportResult {
        val json = JSONObject(readBounded(input))
        require(json.opt("format") == "QuickText" && json.opt("version") == 1) { throw InvalidBackupException(R.string.backup_unsupported) }
        val categoryArray = json.getJSONArray("categories")
        val categoryOrder = List(categoryArray.length()) { i -> categoryArray.get(i) as? String ?: invalid() }
        require(categoryOrder.none { it.isBlank() || it in RESERVED }) { throw InvalidBackupException(R.string.backup_invalid_category) }
        val array = json.getJSONArray("phrases")
        val incoming = List(array.length()) { i ->
            val item = array.getJSONObject(i)
            val title = item.opt("title") as? String ?: invalid()
            val content = item.opt("content") as? String ?: invalid()
            val category = item.opt("category") as? String ?: invalid()
            val favorite = item.opt("favorite") as? Boolean ?: invalid()
            val useCount = item.opt("useCount") as? Int ?: invalid()
            val updatedAt = when (val value = item.opt("updatedAt")) {
                is Long -> value
                is Int -> value.toLong()
                else -> invalid()
            }
            require(content.isNotBlank() && category != PhraseDao.CLIPBOARD && category != "收藏" &&
                useCount >= 0 && updatedAt >= 0) { throw InvalidBackupException(R.string.backup_invalid_phrase) }
            Phrase(0, title, content, category, favorite, useCount, updatedAt)
        }
        val dao = db.phraseDao()
        return db.runInTransaction(Callable {
            val existing = dao.backupPhrases()
            val existingCategories = dao.backupCategories()
            val seen = existing.mapTo(HashSet()) { Key(it.title, it.content, it.category) }
            val newPhrases = incoming.filter { seen.add(Key(it.title, it.content, it.category)) }
            if (newPhrases.isNotEmpty()) {
                existing.forEachIndexed { i, phrase ->
                    if (phrase.sortOrder != i.toLong()) dao.setOrder(phrase.id, i.toLong())
                }
                newPhrases.forEachIndexed { i, phrase ->
                    phrase.sortOrder = existing.size.toLong() + i
                    dao.insert(phrase)
                }
                val actual = dao.backupCategories()
                dao.reorderCategories((existingCategories + categoryOrder + actual).distinct().filter { it in actual })
            }
            ImportResult(newPhrases.size, incoming.size - newPhrases.size)
        })
    }

    private fun readBounded(input: InputStream): String {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            require(bytes.size() + size <= MAX_BYTES) { throw InvalidBackupException(R.string.backup_too_large) }
            bytes.write(buffer, 0, size)
        }
        return bytes.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
    }

    private fun invalid(): Nothing = throw InvalidBackupException(R.string.backup_invalid_format)

    private companion object {
        const val MAX_BYTES = 20 * 1024 * 1024
        val RESERVED = setOf("全部", "收藏", PhraseDao.CLIPBOARD)
    }
}
