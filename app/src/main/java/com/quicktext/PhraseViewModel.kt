package com.quicktext

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.quicktext.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@OptIn(ExperimentalCoroutinesApi::class)
class PhraseViewModel(app: Application) : AndroidViewModel(app) {
    private val dao = QuickTextDatabase.get(app).phraseDao()
    internal val categoryDisplay = CategoryDisplay.get(app)
    private val backup = PhraseBackup(QuickTextDatabase.get(app))
    private val resolver = app.contentResolver
    val backupBusy = MutableStateFlow(false)
    val backupFeedback = MutableStateFlow<String?>(null)
    internal val rootStatus = MutableStateFlow(RootStatus.UNCHECKED)

    internal fun requestRoot() {
        if (rootStatus.value == RootStatus.CHECKING) return
        rootStatus.value = RootStatus.CHECKING
        viewModelScope.launch { rootStatus.value = RootAccess.request() }
    }

    fun exportBackup(uri: Uri) = runBackup("导出") {
        val count = resolver.openOutputStream(uri, "wt")?.use(backup::exportTo)
            ?: throw java.io.IOException("无法打开导出文件")
        "已导出 $count 条常用语"
    }

    fun importBackup(uri: Uri) = runBackup("导入") {
        val result = resolver.openInputStream(uri)?.use(backup::importFrom)
            ?: throw java.io.IOException("无法打开备份文件")
        "已导入 ${result.added} 条，跳过 ${result.skipped} 条重复记录"
    }

    private fun runBackup(action: String, work: () -> String) {
        if (backupBusy.value) return
        backupBusy.value = true
        viewModelScope.launch {
            try {
                backupFeedback.value = withContext(Dispatchers.IO) { work() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                backupFeedback.value = "${action}失败：${e.message ?: "数据格式不正确"}"
            } catch (_: org.json.JSONException) {
                backupFeedback.value = "${action}失败：请选择有效的 QuickText JSON 备份"
            } catch (_: Exception) {
                backupFeedback.value = "${action}失败：无法读写文件或访问词条数据"
            } finally {
                backupBusy.value = false
            }
        }
    }
    private val clipboardPrefs = app.getSharedPreferences("clipboard_history", 0)
    private val clipboardLock = Mutex()
    val clipboardLimit = MutableStateFlow(clipboardPrefs.getInt("limit", 100).coerceIn(1, 1000))

    fun updateClipboardLimit(limit: Int) {
        require(limit in 1..1000)
        clipboardLimit.value = limit
        clipboardPrefs.edit().putInt("limit", limit).apply()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                clipboardLock.withLock { dao.trimClips(clipboardLimit.value) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error.value = "清理剪贴板历史失败" }
        }
    }

    fun recordClipboard(content: String) {
        if (content.isBlank() || content.length > 100_000) return
        val title = content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
        val end = title.offsetByCodePoints(0, minOf(40, title.codePointCount(0, title.length)))
        viewModelScope.launch(Dispatchers.IO) {
            try {
                clipboardLock.withLock {
                    dao.recordClip(Phrase(title.substring(0, end), content, PhraseDao.CLIPBOARD, false), clipboardLimit.value)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error.value = "保存剪贴板历史失败" }
        }
    }
    val query = MutableStateFlow("")
    val category = MutableStateFlow("全部")
    val saving = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val categories = dao.categories()
        .catch { error.value = "读取分类失败，请重试"; emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val phrases = combine(query, category) { q, c -> q to c }.flatMapLatest { dao.observe(it.first, it.second) }
        .catch { error.value = "读取常用语失败，请重试"; emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun save(id: Long, title: String, content: String, category: String, favorite: Boolean, onSaved: () -> Unit = {}) {
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val preview = content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
                    val end = preview.offsetByCodePoints(0, minOf(24, preview.codePointCount(0, preview.length)))
                    val value = Phrase(id, title.trim().ifEmpty { preview.substring(0, end) }, content, category, favorite, 0, System.currentTimeMillis())
                    if (id == 0L) { value.sortOrder = dao.nextOrder(); dao.insert(value) } else dao.edit(id, value.title, content, category, favorite, value.updatedAt)
                }
                onSaved()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error.value = "保存失败，内容仍保留在编辑页，请重试" }
            finally { saving.value = false }
        }
    }
    private fun change(onSuccess: () -> Unit = {}, block: () -> Unit) = viewModelScope.launch {
        try { withContext(Dispatchers.IO) { block() }; onSuccess() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error.value = "操作失败，请重试" }
    }
    fun toggleFavorite(p: Phrase) = change { dao.favorite(p.id, !p.favorite) }
    fun delete(p: Phrase, onSuccess: () -> Unit) = change(onSuccess) { dao.delete(p) }
    fun deleteMany(ids: List<Long>, onSuccess: () -> Unit) = change(onSuccess) { dao.deleteMany(ids) }
    fun moveMany(ids: List<Long>, name: String, onSuccess: () -> Unit) =
        change(onSuccess) { dao.moveMany(ids, name, System.currentTimeMillis()) }

    fun removeCategory(name: String, onSuccess: () -> Unit) = change(onSuccess = {
        categoryDisplay.replace(name)
        if (category.value == name) category.value = "全部"
        onSuccess()
    }) { dao.removeCategory(name, System.currentTimeMillis()) }

    fun reorderCategories(names: List<String>, onFailure: () -> Unit) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { dao.reorderCategories(names - CategoryDisplay.builtIn.toSet()) }
            categoryDisplay.reorder(names)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFailure()
            error.value = "分类顺序保存失败，请重试"
        }
    }

    fun renameCategory(oldName: String, name: String, onSuccess: () -> Unit) = viewModelScope.launch {
        try {
            withContext(Dispatchers.IO) { dao.renameCategory(oldName, name, System.currentTimeMillis()) }
            categoryDisplay.replace(oldName, name)
            if (category.value == oldName) category.value = name
            onSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            error.value = e.message ?: "重命名失败"
        } catch (e: Exception) {
            error.value = "重命名失败，请重试"
        }
    }
    fun reorder(ids: List<Long>, onFailure: () -> Unit = {}) = viewModelScope.launch {
        try { withContext(Dispatchers.IO) { dao.reorder(ids) } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            onFailure()
            error.value = "排序保存失败，请重试"
        }
    }
}
