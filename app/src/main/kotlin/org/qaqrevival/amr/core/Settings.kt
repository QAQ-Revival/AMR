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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.qaqrevival.amr.privileged.AccessMode

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context, scope: CoroutineScope, private val log: OperationLog) {
    private object Keys {
        val logDays = intPreferencesKey("log_days")
        val access = stringPreferencesKey("access_mode")
        val lastAccess = stringPreferencesKey("last_successful_access")
        val server = stringPreferencesKey("server")
        val autoRepair = booleanPreferencesKey("auto_repair")
        val backgroundCheck = booleanPreferencesKey("background_check")
        val interval = intPreferencesKey("check_interval_hours")
        val stopGame = booleanPreferencesKey("stop_game_before_apply")
        val theme = stringPreferencesKey("theme_mode")
        val glass = booleanPreferencesKey("glass_effects")
        val online = booleanPreferencesKey("online_images")
        val repeatAnimations = booleanPreferencesKey("repeat_animations")
        val hd = booleanPreferencesKey("texture_hd")
        val hdOperators = stringSetPreferencesKey("texture_hd_excluded_operators")
        val hdParts = stringSetPreferencesKey("texture_hd_excluded_parts")
        val favorites = stringSetPreferencesKey("favorite_characters")
        val hidden = stringSetPreferencesKey("hidden_characters")
        val scan = stringSetPreferencesKey("scan_folders")
        val keepBackups = intPreferencesKey("keep_backup_versions")
        val onboarded = booleanPreferencesKey("onboarded")
        val catalogUpdate = androidx.datastore.preferences.core.longPreferencesKey("catalog_update")
    }

    private fun retention(p: Preferences) = p[Keys.logDays]?.takeIf { it in LOG_RETENTION_DAYS } ?: 7
    private fun quality(p: Preferences) = ArtworkQuality(p[Keys.hd] ?: true, p[Keys.hdOperators].orEmpty(), p[Keys.hdParts].orEmpty())
    suspend fun readQuality() = quality(context.dataStore.data.first())
    suspend fun setQuality(scope: QualityScope, enabled: Boolean) = change { p ->
        val next = quality(p).with(scope, enabled)
        p[Keys.hd] = next.enabled
        p[Keys.hdOperators] = next.disabledOperators
        p[Keys.hdParts] = next.disabledParts
    }
    val retentionDays = context.dataStore.data.map(::retention)
    // Do not enqueue a provisional six-hour job before the saved settings have loaded.
    val updateSchedule = context.dataStore.data.map { (it[Keys.backgroundCheck] ?: true) to (it[Keys.interval] ?: 6) }

    val settings: StateFlow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            quality = quality(p),
            logDays = retention(p),
            accessMode = p[Keys.access]?.let { runCatching { AccessMode.valueOf(it) }.getOrNull() },
            server = p[Keys.server],
            autoRepair = p[Keys.autoRepair] ?: true,
            backgroundCheck = p[Keys.backgroundCheck] ?: true,
            checkIntervalHours = p[Keys.interval] ?: 6,
            stopGameBeforeApply = p[Keys.stopGame] ?: true,
            themeMode = p[Keys.theme]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            glassEffects = p[Keys.glass] ?: true,
            onlineImages = p[Keys.online] ?: true,
            repeatAnimations = p[Keys.repeatAnimations] ?: false,
            favoriteCharacters = p[Keys.favorites].orEmpty(),
            hiddenCharacters = p[Keys.hidden].orEmpty(),
            scanFolders = p[Keys.scan] ?: AppSettings.DEFAULT_SCAN_FOLDERS,
            keepBackupVersions = p[Keys.keepBackups] ?: 2,
            onboarded = p[Keys.onboarded] ?: false,
            lastCatalogUpdate = p[Keys.catalogUpdate] ?: 0L,
        )
    }.stateIn(scope, SharingStarted.Eagerly, AppSettings())

    val current: AppSettings get() = settings.value

    // Wait for persisted settings on cold launch, not the StateFlow's initial defaults.
    suspend fun accessChoice(): Pair<AccessMode?, AccessMode?> {
        val p = context.dataStore.data.first()
        fun mode(key: Preferences.Key<String>) = AccessMode.entries.find { it.name == p[key] }
        return mode(Keys.access) to mode(Keys.lastAccess)
    }

    suspend fun rememberAccess(mode: AccessMode) {
        context.dataStore.edit { it[Keys.lastAccess] = mode.name }
    }

    private suspend fun change(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        var before = emptyMap<Preferences.Key<*>, Any>()
        val after = context.dataStore.edit { p ->
            before = p.asMap().toMap()
            block(p)
        }.asMap()
        for (key in before.keys + after.keys) {
            val old = before[key]
            val new = after[key]
            if (old == new) continue
            val detail = if (old is Set<*> || new is Set<*>) {
                val prior = (old as? Set<*>)?.toSet().orEmpty()
                val current = (new as? Set<*>)?.toSet().orEmpty()
                ((current - prior).map { "+ $it" } + (prior - current).map { "- $it" }).joinToString("\n")
            } else "${old ?: "default"} → ${new ?: "default"}"
            log.info("${key.name}\n$detail", context.getString(org.qaqrevival.amr.R.string.logs_settings))
        }
    }

    suspend fun setLogDays(days: Int) {
        require(days in LOG_RETENTION_DAYS)
        change { it[Keys.logDays] = days }
    }

    suspend fun setAccessMode(mode: AccessMode?) = change { if (mode == null) it.remove(Keys.access) else it[Keys.access] = mode.name }
    suspend fun setServer(packageName: String) = change { it[Keys.server] = packageName }
    suspend fun setAutoRepair(value: Boolean) = change { it[Keys.autoRepair] = value }
    suspend fun setBackgroundCheck(value: Boolean) = change { it[Keys.backgroundCheck] = value }
    suspend fun setCheckInterval(hours: Int) = change { it[Keys.interval] = hours }
    suspend fun setStopGame(value: Boolean) = change { it[Keys.stopGame] = value }
    suspend fun setTheme(mode: ThemeMode) = change { it[Keys.theme] = mode.name }
    suspend fun setGlass(value: Boolean) = change { it[Keys.glass] = value }
    suspend fun setOnlineImages(value: Boolean) = change { it[Keys.online] = value }
    suspend fun setRepeatAnimations(value: Boolean) = change { it[Keys.repeatAnimations] = value }
    suspend fun setKeepBackups(value: Int) = change { it[Keys.keepBackups] = value }
    suspend fun setOnboarded() = context.dataStore.edit { it[Keys.onboarded] = true }
    suspend fun setCatalogUpdated(time: Long) = context.dataStore.edit { it[Keys.catalogUpdate] = time }
    suspend fun setScanFolders(folders: Set<String>) = change { it[Keys.scan] = folders }

    suspend fun toggleFavorite(id: String) = change {
        val set = it[Keys.favorites].orEmpty()
        it[Keys.favorites] = if (id in set) set - id else set + id
    }

    suspend fun toggleHidden(id: String) = change {
        val set = it[Keys.hidden].orEmpty()
        it[Keys.hidden] = if (id in set) set - id else set + id
    }
}
