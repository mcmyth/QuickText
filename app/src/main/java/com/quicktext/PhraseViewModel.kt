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
    private val languageContext get() = AppLanguage.localizedContext(getApplication<Application>())
    private val resolver = app.contentResolver
    val backupBusy = MutableStateFlow(false)
    val backupFeedback = MutableStateFlow<String?>(null)

    fun exportBackup(uri: Uri) = runBackup(languageContext.getString(R.string.export_action)) {
        val count = resolver.openOutputStream(uri, "wt")?.use(backup::exportTo)
            ?: throw java.io.IOException(languageContext.getString(R.string.open_export_failed))
        languageContext.getString(R.string.exported_count, count)
    }

    fun importBackup(uri: Uri) = runBackup(languageContext.getString(R.string.import_action)) {
        val result = resolver.openInputStream(uri)?.use(backup::importFrom)
            ?: throw java.io.IOException(languageContext.getString(R.string.open_import_failed))
        languageContext.getString(R.string.imported_count, result.added, result.skipped)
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
                backupFeedback.value = languageContext.getString(
                    R.string.backup_error, action, languageContext.getString(
                        (e as? InvalidBackupException)?.messageRes ?: R.string.backup_invalid_data
                    )
                )
            } catch (_: org.json.JSONException) {
                backupFeedback.value = languageContext.getString(R.string.invalid_backup_json, action)
            } catch (_: Exception) {
                backupFeedback.value = languageContext.getString(R.string.backup_io_error, action)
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
            catch (_: Exception) { error.value = languageContext.getString(R.string.trim_clipboard_failed) }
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
            catch (_: Exception) { error.value = languageContext.getString(R.string.save_clipboard_failed) }
        }
    }
    val query = MutableStateFlow("")
    val category = MutableStateFlow("全部")
    val saving = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    val categories = dao.categories()
        .catch { error.value = languageContext.getString(R.string.read_categories_failed); emit(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    data class PhraseList(val category: String, val items: List<Phrase>)

    val phraseList = combine(query, category) { q, c -> q to c }.flatMapLatest { (q, c) ->
        dao.observe(q, c).map { PhraseList(c, it) }
            .catch { error.value = languageContext.getString(R.string.read_phrases_failed); emit(PhraseList(c, emptyList())) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PhraseList("全部", emptyList()))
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
            catch (e: Exception) { error.value = languageContext.getString(R.string.save_phrase_failed) }
            finally { saving.value = false }
        }
    }
    private fun change(onSuccess: () -> Unit = {}, block: () -> Unit) = viewModelScope.launch {
        try { withContext(Dispatchers.IO) { block() }; onSuccess() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error.value = languageContext.getString(R.string.operation_failed) }
    }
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
            error.value = languageContext.getString(R.string.category_order_failed)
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
            error.value = e.message ?: languageContext.getString(R.string.rename_failed)
        } catch (e: Exception) {
            error.value = languageContext.getString(R.string.rename_retry)
        }
    }
    fun reorder(ids: List<Long>, onFailure: () -> Unit = {}) = viewModelScope.launch {
        try { withContext(Dispatchers.IO) { dao.reorder(ids) } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            onFailure()
            error.value = languageContext.getString(R.string.phrase_order_failed)
        }
    }
}
