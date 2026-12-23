package org.qaqrevival.amr.ui

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.Skin
import org.qaqrevival.amr.core.AppLanguage
import org.qaqrevival.amr.core.AppRelease
import org.qaqrevival.amr.core.AppSettings
import org.qaqrevival.amr.core.LogEntry
import org.qaqrevival.amr.core.LogFilter
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.game.GameStatus
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.privileged.AccessMode
import org.qaqrevival.amr.privileged.AccessState
import org.qaqrevival.amr.privileged.RemoteEntry
import org.qaqrevival.amr.privileged.ShizukuStatus
import org.qaqrevival.amr.viewer.ViewerFile
import org.qaqrevival.amr.viewer.ViewerMedia
import org.qaqrevival.amr.work.HeldImport
import org.qaqrevival.amr.work.ImportRequest
import org.qaqrevival.amr.work.OperationProgress
import org.qaqrevival.amr.work.OperationResult
import org.qaqrevival.amr.work.PasswordRequest
import org.qaqrevival.amr.work.UsableImport
import java.io.File

/** Build and device facts shown on the about page. */
data class AppInfo(
    val versionName: String,
    val versionCode: Long,
    val commit: String,
    val repository: String,
    val androidRelease: String,
    val sdk: Int,
)

/**
 * Everything the screens read and do. The app backs it with the real services; the desktop
 * preview backs it with sample data, which is why nothing here mentions Android.
 */
interface AmrController {
    val info: AppInfo

    // ---- state ---------------------------------------------------------------------------------
    val settings: StateFlow<AppSettings>
    val game: StateFlow<GameStatus>
    val access: StateFlow<AccessState>
    val mods: StateFlow<List<LibraryMod>>
    val libraryLoaded: StateFlow<Boolean>
    /** Why an older library is not converted yet, until [upgradeLibrary] is tried again. */
    val upgradeStopped: StateFlow<String?>
    val operators: StateFlow<List<Operator>>
    val resources: org.qaqrevival.amr.catalog.ResourceCatalog
    val catalogDate: StateFlow<String>
    /** What the game currently holds from this app, reloaded after every operation. */
    val applied: StateFlow<AppliedState>
    val update: StateFlow<UpdateReport?>
    val progress: StateFlow<OperationProgress?>
    /** Read-only verification never starts a write service or blocks the UI. */
    val checking: StateFlow<OperationProgress?>
    val results: SharedFlow<OperationResult>
    val password: StateFlow<PasswordRequest?>
    /** What was picked to import, until it is named or the import is called off. */
    val importRequest: StateFlow<ImportRequest?>
    /** One similar version awaiting a decision during import. */
    val held: StateFlow<HeldImport?>
    /** Versions the last import brought, until the user uses them all or leaves them; asked once. */
    val usable: StateFlow<UsableImport?>
    /** Versions in use that change nothing in the game, until they are kept or deleted. */
    val redundant: StateFlow<List<LibraryMod>>
    /** Versions in use for a file the current game does not have, until they are kept or deleted. */
    val absent: StateFlow<List<LibraryMod>>
    /** Whether the app is on screen; what it would ask is left for the user to open while it is not. */
    val visible: Boolean
    val found: StateFlow<List<RemoteEntry>?>
    val release: StateFlow<AppRelease?>
    val logRevision: StateFlow<Long>
    suspend fun logPage(filter: LogFilter, limit: Int): List<LogEntry>
    fun setLogDays(days: Int)
    fun copyText(text: String)
    fun exportLogs(filter: LogFilter)
    val notificationsGranted: StateFlow<Boolean>
    val language: StateFlow<AppLanguage>
    val languageSupported: Boolean
    val rootLikely: Boolean

    fun operator(id: String): Operator?
    fun skin(id: String): Skin?
    fun preview(modId: String, name: String): File
    fun shizukuStatus(): ShizukuStatus

    // ---- game ----------------------------------------------------------------------------------
    /** Re-reads the installed clients and the pending-repair report. */
    fun refresh()
    fun launchGame()
    fun repair()
    fun restoreAll()
    fun setTextureQuality(scope: org.qaqrevival.amr.core.QualityScope, enabled: Boolean)
    fun applyAllArtwork()
    fun stopArtwork()

    // ---- library -------------------------------------------------------------------------------
    fun upgradeLibrary()
    /** Opens the system picker: files and archives, or one folder when [folder]. */
    fun pickImport(folder: Boolean)
    fun scanDownloads()
    fun importFound(paths: List<String>)
    /** Starts the pending import; [names] line up with the request's sources, a blank one keeps the offered name. */
    fun confirmImport(names: List<String>)
    fun cancelImport()
    /** Imports the held files all the same, or lets them go. */
    fun answerHeld(import: Boolean)
    fun answerUsable(use: Boolean)
    /** Keeps versions that were asked about ([redundant], [absent]); they are not asked about again. */
    fun keep(ids: Collection<String>)
    fun dismissFound()
    fun answerPasswords(answers: Map<Int, String>)
    /**
     * Has the game use the versions [use] for the parts they are for, in place of what those parts
     * have now, and its own files for the parts of [drop].
     */
    fun choose(use: Collection<String>, drop: Collection<String> = emptyList())
    /** Saves what the user typed as [id]'s name and description; a blank name keeps the old one. */
    suspend fun pickPreviewImages(): List<String>
    suspend fun edit(id: String, name: String, description: String, previews: List<String>)
    fun refreshMod(id: String)
    /**
     * A small still of the part [key] of the game file [logical]: as version [modId] has it, or the
     * game's own when null. Null when there is nothing to draw or the file cannot be read.
     */
    suspend fun partThumbnail(modId: String?, logical: String, key: String): File?
    /**
     * Every part the game has for [target], with or without a mod for it: an operator's
     * ([org.qaqrevival.amr.viewer.ViewerTarget.game]) artwork, models and portraits, or a story's
     * ([org.qaqrevival.amr.viewer.ViewerTarget.story]) pictures, backgrounds and portraits.
     * Empty while the game cannot be read.
     */
    suspend fun gameParts(target: String): List<PartRef>
    fun apkOnly(logical: String): kotlinx.coroutines.flow.Flow<Boolean>
    /** Synchronous snapshot for recycled cards. Never opens a game file. */
    fun cachedGameParts(target: String): List<PartRef>? = null
    /**
     * The game's files of the content [types], by game path in lower case, with or without a mod
     * for them. Empty while the game cannot be read.
     */
    suspend fun gameSubjects(types: Set<String>): List<String>
    fun delete(ids: Collection<String>, part: PartRef? = null)
    fun toggleFavorite(operatorId: String)
    fun toggleHidden(operatorId: String)

    // ---- viewer --------------------------------------------------------------------------------
    val media: ViewerMedia
    /** Files last picked to look at, for [org.qaqrevival.amr.viewer.ViewerTarget.PICKED]. */
    val picked: StateFlow<List<ViewerFile>>
    /** The bundles of a [org.qaqrevival.amr.viewer.ViewerTarget]; game files need access to the game. */
    suspend fun viewerFiles(target: String): List<ViewerFile>
    /** Opens the system picker for bundles to look at; they land in [picked]. */
    fun pickViewerFiles()

    // ---- access --------------------------------------------------------------------------------
    /** Picks [mode] (null: automatic) without connecting. */
    fun setAccessMode(mode: AccessMode?)
    /** Picks [mode], asks for its permission and connects. */
    fun connect(mode: AccessMode)

    // ---- settings ------------------------------------------------------------------------------
    fun setServer(server: GameServer)
    fun setStopGame(value: Boolean)
    fun setBackgroundCheck(value: Boolean)
    fun setCheckInterval(hours: Int)
    fun setAutoRepair(value: Boolean)
    fun setTheme(mode: ThemeMode)
    fun setGlass(value: Boolean)
    fun setOnlineImages(value: Boolean)
    fun setRepeatAnimations(value: Boolean)
    fun setLanguage(language: AppLanguage)
    fun setScanFolders(folders: Set<String>)

    // ---- data ----------------------------------------------------------------------------------
    suspend fun backupSize(): Long
    /** Drops backups nothing in use needs; returns the bytes freed. */
    suspend fun clearBackups(): Long
    /** Bytes kept of the library as an older version of the app had it; 0 without any. */
    suspend fun libraryBackupSize(): Long
    /** Puts the older library back and closes the app. */
    fun restoreLibrary()
    /** The older library can not be put back after this. */
    suspend fun deleteLibraryBackup()
    suspend fun refreshCatalog(): Result<Int>
    suspend fun checkAppUpdate(): Result<AppRelease?>
    fun clearLogs()

    // ---- system --------------------------------------------------------------------------------
    fun openUrl(url: String)
    fun openNotificationSettings()
    fun requestNotifications()
}

val LocalAmr = staticCompositionLocalOf<AmrController> { error("No controller") }
