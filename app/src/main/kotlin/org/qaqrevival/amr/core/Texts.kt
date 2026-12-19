package org.qaqrevival.amr.core

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import java.util.Locale

/** Localized strings for code that has no composition (engine, services, notifications). */
fun interface Texts {
    fun get(@StringRes id: Int, vararg args: Any): String
}

class ContextTexts(private val context: Context) : Texts {
    override fun get(id: Int, vararg args: Any): String = context.getString(id, *args)
}

/** Reads and applies the app language through the platform per-app language API (Android 13+). */
object AppLanguages {
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 33

    fun current(context: Context): AppLanguage {
        if (Build.VERSION.SDK_INT < 33) return AppLanguage.SYSTEM
        val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
        if (locales.isEmpty) return AppLanguage.SYSTEM
        val locale = locales[0]
        return when {
            locale.language == "en" -> AppLanguage.ENGLISH
            locale.language == "zh" && isTraditional(locale) -> AppLanguage.TRADITIONAL_CHINESE
            locale.language == "zh" -> AppLanguage.SIMPLIFIED_CHINESE
            else -> AppLanguage.SYSTEM
        }
    }

    fun apply(context: Context, language: AppLanguage) {
        if (Build.VERSION.SDK_INT < 33) return
        context.getSystemService(LocaleManager::class.java).applicationLocales =
            if (language == AppLanguage.SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language.tag)
    }

    private fun isTraditional(locale: Locale): Boolean =
        locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))
}
