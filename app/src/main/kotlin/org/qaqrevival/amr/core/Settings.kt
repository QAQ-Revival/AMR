package org.qaqrevival.amr.core

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.qaqrevival.amr.privileged.AccessMode

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

enum class ThemeMode(@androidx.annotation.StringRes val label: Int) {
    SYSTEM(org.qaqrevival.amr.R.string.theme_system),
    LIGHT(org.qaqrevival.amr.R.string.theme_light),
    DARK(org.qaqrevival.amr.R.string.theme_dark),
    MONET_SYSTEM(org.qaqrevival.amr.R.string.theme_monet_system),
    MONET_LIGHT(org.qaqrevival.amr.R.string.theme_monet_light),
    MONET_DARK(org.qaqrevival.amr.R.string.theme_monet_dark),
}

data class AppSettings(
    val accessMode: AccessMode? = null,
    val server: String? = null,
    val autoRepair: Boolean = true,
    val backgroundCheck: Boolean = true,
    val checkIntervalHours: Int = 6,
    val stopGameBeforeApply: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val glassEffects: Boolean = true,
    val onlineImages: Boolean = true,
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

class SettingsRepository(private val context: Context, scope: CoroutineScope) {
    private object Keys {
        val access = stringPreferencesKey("access_mode")
        val server = stringPreferencesKey("server")
        val autoRepair = booleanPreferencesKey("auto_repair")
        val backgroundCheck = booleanPreferencesKey("background_check")
        val interval = intPreferencesKey("check_interval_hours")
        val stopGame = booleanPreferencesKey("stop_game_before_apply")
        val theme = stringPreferencesKey("theme_mode")
        val glass = booleanPreferencesKey("glass_effects")
        val online = booleanPreferencesKey("online_images")
        val favorites = stringSetPreferencesKey("favorite_characters")
        val hidden = stringSetPreferencesKey("hidden_characters")
        val scan = stringSetPreferencesKey("scan_folders")
        val keepBackups = intPreferencesKey("keep_backup_versions")
        val onboarded = booleanPreferencesKey("onboarded")
        val catalogUpdate = androidx.datastore.preferences.core.longPreferencesKey("catalog_update")
    }

    val settings: StateFlow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            accessMode = p[Keys.access]?.let { runCatching { AccessMode.valueOf(it) }.getOrNull() },
            server = p[Keys.server],
            autoRepair = p[Keys.autoRepair] ?: true,
            backgroundCheck = p[Keys.backgroundCheck] ?: true,
            checkIntervalHours = p[Keys.interval] ?: 6,
            stopGameBeforeApply = p[Keys.stopGame] ?: true,
            themeMode = p[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            glassEffects = p[Keys.glass] ?: true,
            onlineImages = p[Keys.online] ?: true,
            favoriteCharacters = p[Keys.favorites].orEmpty(),
            hiddenCharacters = p[Keys.hidden].orEmpty(),
            scanFolders = p[Keys.scan] ?: AppSettings.DEFAULT_SCAN_FOLDERS,
            keepBackupVersions = p[Keys.keepBackups] ?: 2,
            onboarded = p[Keys.onboarded] ?: false,
            lastCatalogUpdate = p[Keys.catalogUpdate] ?: 0L,
        )
    }.stateIn(scope, SharingStarted.Eagerly, AppSettings())

    val current: AppSettings get() = settings.value

    suspend fun setAccessMode(mode: AccessMode?) = context.dataStore.edit { if (mode == null) it.remove(Keys.access) else it[Keys.access] = mode.name }
    suspend fun setServer(packageName: String) = context.dataStore.edit { it[Keys.server] = packageName }
    suspend fun setAutoRepair(value: Boolean) = context.dataStore.edit { it[Keys.autoRepair] = value }
    suspend fun setBackgroundCheck(value: Boolean) = context.dataStore.edit { it[Keys.backgroundCheck] = value }
    suspend fun setCheckInterval(hours: Int) = context.dataStore.edit { it[Keys.interval] = hours }
    suspend fun setStopGame(value: Boolean) = context.dataStore.edit { it[Keys.stopGame] = value }
    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.theme] = mode.name }
    suspend fun setGlass(value: Boolean) = context.dataStore.edit { it[Keys.glass] = value }
    suspend fun setOnlineImages(value: Boolean) = context.dataStore.edit { it[Keys.online] = value }
    suspend fun setKeepBackups(value: Int) = context.dataStore.edit { it[Keys.keepBackups] = value }
    suspend fun setOnboarded() = context.dataStore.edit { it[Keys.onboarded] = true }
    suspend fun setCatalogUpdated(time: Long) = context.dataStore.edit { it[Keys.catalogUpdate] = time }
    suspend fun setScanFolders(folders: Set<String>) = context.dataStore.edit { it[Keys.scan] = folders }

    suspend fun toggleFavorite(id: String) = context.dataStore.edit {
        val set = it[Keys.favorites].orEmpty()
        it[Keys.favorites] = if (id in set) set - id else set + id
    }

    suspend fun toggleHidden(id: String) = context.dataStore.edit {
        val set = it[Keys.hidden].orEmpty()
        it[Keys.hidden] = if (id in set) set - id else set + id
    }
}
