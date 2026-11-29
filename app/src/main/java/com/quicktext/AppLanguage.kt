package com.quicktext

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList

internal enum class AppLanguage(val tag: String, val label: Int) {
    System("", R.string.language_system),
    Chinese("zh", R.string.language_chinese),
    English("en", R.string.language_english);

    companion object {
        private const val PREFS = "app_language"
        private const val KEY = "locale"

        fun selected(context: Context): AppLanguage {
            val tag = if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(LocaleManager::class.java).applicationLocales[0]?.language
            } else {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "")
            }
            return entries.firstOrNull { it.tag == tag } ?: System
        }

        fun select(context: Context, language: AppLanguage) {
            if (Build.VERSION.SDK_INT >= 33) {
                context.getSystemService(LocaleManager::class.java).applicationLocales =
                    LocaleList.forLanguageTags(language.tag)
            } else {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY, language.tag).apply()
            }
        }

        fun localizedContext(context: Context): Context {
            if (Build.VERSION.SDK_INT >= 33) return context
            val language = selected(context)
            if (language == System || context.resources.configuration.locales[0]?.language == language.tag) {
                return context
            }
            return context.createConfigurationContext(Configuration().apply {
                setLocales(LocaleList.forLanguageTags(language.tag))
            })
        }
    }
}
