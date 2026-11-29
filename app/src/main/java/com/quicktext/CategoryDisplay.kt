package com.quicktext

import android.content.Context
import com.quicktext.data.PhraseDao
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray

internal class CategoryDisplay private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("category_display", Context.MODE_PRIVATE)
    private val savedOrder = runCatching {
        val json = JSONArray(prefs.getString("order", "[]") ?: "[]")
        List(json.length()) { json.getString(it) }
    }.getOrDefault(emptyList())
    val state = MutableStateFlow(Layout(savedOrder, prefs.getStringSet("hidden", emptySet()).orEmpty().toSet()))

    data class Layout(val order: List<String>, val hidden: Set<String>) {
        fun sorted(custom: List<String>, includeClipboard: Boolean = true): List<String> {
            val available = if (includeClipboard) builtIn + custom else builtIn - PhraseDao.CLIPBOARD + custom
            return (order.filter { it in available } + available).distinct()
        }

        fun visible(sorted: List<String>): List<String> =
            sorted.filterNot { it in hidden }.ifEmpty { sorted.take(1) }
    }

    fun reorder(names: List<String>) = save(state.value.copy(order = names))

    fun setVisible(name: String, visible: Boolean, names: List<String>) {
        val current = state.value
        val hidden = if (visible) current.hidden - name else current.hidden + name
        if (names.any { it !in hidden }) save(current.copy(hidden = hidden))
    }

    fun replace(old: String, new: String? = null) {
        val current = state.value
        val hidden = current.hidden - old - (new ?: "")
        save(Layout(current.order.filter { it != new }.mapNotNull { if (it == old) new else it },
            if (new != null && old in current.hidden) hidden + new else hidden))
    }

    private fun save(layout: Layout) {
        prefs.edit().putString("order", JSONArray(layout.order).toString())
            .putStringSet("hidden", layout.hidden).apply()
        state.value = layout
    }

    companion object {
        val builtIn = listOf("全部", PhraseDao.CLIPBOARD)
        fun label(context: Context, name: String) = when (name) {
            "全部" -> AppLanguage.localizedContext(context).getString(R.string.all_categories)
            PhraseDao.CLIPBOARD -> AppLanguage.localizedContext(context).getString(R.string.clipboard)
            "剪贴板" -> AppLanguage.localizedContext(context).getString(R.string.custom_clipboard_label)
            else -> name
        }

        private var instance: CategoryDisplay? = null
        @Synchronized fun get(context: Context): CategoryDisplay =
            instance ?: CategoryDisplay(context.applicationContext).also { instance = it }
    }
}
