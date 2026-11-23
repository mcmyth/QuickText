package com.quicktext

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.quicktext.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@OptIn(ExperimentalCoroutinesApi::class)
class PhraseViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = QuickTextDatabase.get(app).phraseDao()
    val query = MutableStateFlow("")
    val category = MutableStateFlow("全部")
    val saving = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val phrases = combine(query, category) { q, c -> q to c }.flatMapLatest { dao.observe(it.first, it.second) }
        .catch { error.value = "读取常用语失败，请重试"; emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun save(id: Long, title: String, content: String, category: String, favorite: Boolean, onSaved: () -> Unit = {}) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val value = Phrase(id, title.ifBlank { content.take(24) }, content, category, favorite, 0, System.currentTimeMillis())
                    if (id == 0L) dao.insert(value) else dao.update(value)
                }
                onSaved()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error.value = "保存失败，内容仍保留在编辑页，请重试" }
            finally { saving.value = false }
        }
    }
    private fun change(block: () -> Unit) = viewModelScope.launch {
        try { withContext(Dispatchers.IO) { block() } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error.value = "操作失败，请重试" }
    }
    fun toggleFavorite(p: Phrase) = change { dao.favorite(p.id, !p.favorite) }
    fun delete(p: Phrase) = change { dao.delete(p) }
}
