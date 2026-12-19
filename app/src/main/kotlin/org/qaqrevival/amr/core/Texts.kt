package org.qaqrevival.amr.core

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.annotation.StringRes
import org.qaqrevival.amr.R
import java.util.Locale

/** Localized strings for code that has no composition (engine, services, notifications). */
fun interface Texts {
    fun get(@StringRes id: Int, vararg args: Any): String
}

class ContextTexts(private val context: Context) : Texts {
    override fun get(id: Int, vararg args: Any): String = context.getString(id, *args)
}

/** App languages offered in settings, applied through the platform per-app language API. */
enum class AppLanguage(val tag: String, @StringRes val label: Int) {
    SYSTEM("", R.string.language_system),
    ENGLISH("en", R.string.language_english),
    SIMPLIFIED_CHINESE("zh-CN", R.string.language_simplified_chinese),
    TRADITIONAL_CHINESE("zh-TW", R.string.language_traditional_chinese),
    ;

    companion object {
        val supported: Boolean get() = Build.VERSION.SDK_INT >= 33

        fun current(context: Context): AppLanguage {
            if (Build.VERSION.SDK_INT < 33) return SYSTEM
            val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (locales.isEmpty) return SYSTEM
            val locale = locales[0]
            return when {
                locale.language == "en" -> ENGLISH
                locale.language == "zh" && isTraditional(locale) -> TRADITIONAL_CHINESE
                locale.language == "zh" -> SIMPLIFIED_CHINESE
                else -> SYSTEM
            }
        }

        fun apply(context: Context, language: AppLanguage) {
            if (Build.VERSION.SDK_INT < 33) return
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                if (language == SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language.tag)
        }

        private fun isTraditional(locale: Locale): Boolean =
            locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))
    }
}

/** Whether names from the Chinese game data should be shown, or the English appellation. */
fun prefersChinese(locale: Locale): Boolean = locale.language == "zh"
