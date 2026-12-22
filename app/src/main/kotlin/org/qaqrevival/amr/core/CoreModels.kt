package org.qaqrevival.amr.core

import androidx.annotation.StringRes
import kotlinx.serialization.Serializable
import org.qaqrevival.amr.R
import org.qaqrevival.amr.privileged.AccessMode

enum class ThemeMode(@StringRes val label: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark),
    MONET_SYSTEM(R.string.theme_monet_system),
    MONET_LIGHT(R.string.theme_monet_light),
    MONET_DARK(R.string.theme_monet_dark),
}

data class AppSettings(
    val quality: ArtworkQuality = ArtworkQuality(),
    val accessMode: AccessMode? = null,
    val logDays: Int = 7,
    val server: String? = null,
    val autoRepair: Boolean = true,
    val backgroundCheck: Boolean = true,
    val checkIntervalHours: Int = 6,
    val stopGameBeforeApply: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val glassEffects: Boolean = true,
    val onlineImages: Boolean = true,
    val repeatAnimations: Boolean = false,
    /** Operator and story pages list single parts rather than whole mods; the view last picked is kept. */
    val byPart: Boolean = true,
    val favoriteCharacters: Set<String> = emptySet(),
    val hiddenCharacters: Set<String> = emptySet(),
    val scanFolders: Set<String> = DEFAULT_SCAN_FOLDERS,
    val keepBackupVersions: Int = 2,
    val onboarded: Boolean = false,
    val lastCatalogUpdate: Long = 0,
) {
    companion object {
        val DEFAULT_SCAN_FOLDERS = setOf(
            "Download",
            "Download/QQ",
            "Download/WeiXin",
            "Android/data/com.tencent.mobileqq/Tencent/QQfile_recv",
            "Android/data/com.tencent.tim/Tencent/TIMfile_recv",
            "Android/data/com.tencent.mm/MicroMsg/Download",
            "Tencent/QQfile_recv",
        )
    }
}

/** App languages offered in settings. */
enum class AppLanguage(val tag: String, @StringRes val label: Int) {
    SYSTEM("", R.string.language_system),
    ENGLISH("en", R.string.language_english),
    SIMPLIFIED_CHINESE("zh-CN", R.string.language_simplified_chinese),
    TRADITIONAL_CHINESE("zh-TW", R.string.language_traditional_chinese),
}

data class AppRelease(val version: String, val notes: String, val pageUrl: String, val apkUrl: String?)

/** Numeric comparison of dotted versions; suffixes such as `-debug` are ignored. */
fun isNewerVersion(candidate: String, current: String): Boolean {
    fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(candidate)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

@Serializable
data class LogEntry(val time: Long, val level: String, val message: String, val tag: String = "AMR") {
    fun timestamp(): String = logTime.format(java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault()))
    fun detail(): String = "${timestamp()} [$level] $tag\n$message"
}

private val logTime = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT)
val LOG_RETENTION_DAYS = listOf(0, 3, 7, 30)

data class LogFilter(val level: String? = null, val query: String = "") {
    fun matches(entry: LogEntry): Boolean = (level == null || entry.level == level) &&
        (query.isBlank() || entry.tag.contains(query, true) || entry.message.contains(query, true))
}
