package org.qaqrevival.amr.preview

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.Skin
import org.qaqrevival.amr.core.AppLanguage
import org.qaqrevival.amr.core.AppRelease
import org.qaqrevival.amr.core.AppSettings
import org.qaqrevival.amr.core.LogEntry
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.game.GameStatus
import org.qaqrevival.amr.game.InstalledGame
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.ModState
import org.qaqrevival.amr.privileged.AccessMode
import org.qaqrevival.amr.privileged.AccessState
import org.qaqrevival.amr.privileged.RemoteEntry
import org.qaqrevival.amr.privileged.ShizukuStatus
import org.qaqrevival.amr.ui.AmrController
import org.qaqrevival.amr.ui.AppInfo
import org.qaqrevival.amr.work.OperationProgress
import org.qaqrevival.amr.work.OperationResult
import org.qaqrevival.amr.work.PasswordRequest
import java.io.File
import java.util.Locale

/** Situations worth looking at. */
enum class Scenario {
    /** A library in use, everything connected. */
    NORMAL,

    /** First launch: nothing granted, nothing imported, the game not found. */
    FRESH,

    /** Connected, but no mods yet. */
    EMPTY,

    /** The game updated and put some files back. */
    UPDATED,
}

/**
 * Sample data behind the controller interface. Switches and deletions behave, with a short fake
 * operation in between, so the screens can be clicked through.
 */
class FakeController(private val scope: CoroutineScope, scenario: Scenario, dataDir: File) : AmrController {
    private val library = File(dataDir, "library")
    private val samples: List<LibraryMod> = if (scenario == Scenario.FRESH || scenario == Scenario.EMPTY) emptyList() else SampleData.mods(library)
    private val operatorIndex = SampleData.operators.associateBy { it.id }
    private val skinIndex = SampleData.operators.flatMap { it.skins }.associateBy { it.id }

    override val info = AppInfo("1.0.0", 1, "359dc41a2b7c", "QAQ-Revival/AMR", "16", 36)

    override val settings = MutableStateFlow(
        AppSettings(
            onboarded = scenario != Scenario.FRESH,
            favoriteCharacters = if (samples.isEmpty()) emptySet() else setOf("char_002_amiya", "char_1012_skadi2"),
        ),
    )
    override val game = MutableStateFlow(
        if (scenario == Scenario.FRESH) {
            GameStatus(server = GameServer.OFFICIAL)
        } else {
            GameStatus(
                installed = listOf(InstalledGame(GameServer.OFFICIAL, "2.5.61", 2561, "", 0), InstalledGame(GameServer.BILIBILI, "2.5.61", 2561, "", 0)),
                server = GameServer.OFFICIAL,
                versionId = SampleData.VERSION,
                bundleCount = 4312,
            )
        },
    )
    override val access = MutableStateFlow<AccessState>(if (scenario == Scenario.FRESH) AccessState.Idle else AccessState.Ready(AccessMode.ROOT, 0))
    override val mods: MutableStateFlow<List<LibraryMod>> = MutableStateFlow(samples)
    override val libraryLoaded = MutableStateFlow(true)
    override val operators = MutableStateFlow(SampleData.operators)
    override val catalogDate = MutableStateFlow(SampleData.catalogDate)
    private val broken = if (scenario == Scenario.UPDATED) samples.filter { it.enabled }.take(3) else emptyList()
    override val applied = MutableStateFlow(SampleData.applied(samples))
    override val update = MutableStateFlow(
        if (scenario == Scenario.UPDATED) {
            UpdateReport(
                oldVersion = "25-11-28-10-02-11-9f8e7d",
                newVersion = SampleData.VERSION,
                apkChanged = false,
                overwritten = broken.flatMap { mod -> mod.info.files.mapNotNull { it.logical } },
                affectedMods = broken.map { it.id },
                missing = emptyList(),
            )
        } else {
            null
        },
    )
    override val progress = MutableStateFlow<OperationProgress?>(null)
    override val results = MutableSharedFlow<OperationResult>(extraBufferCapacity = 8)
    override val password = MutableStateFlow<PasswordRequest?>(null)
    override val found = MutableStateFlow<List<RemoteEntry>?>(null)
    override val release = MutableStateFlow<AppRelease?>(null)
    override val logs = MutableStateFlow(if (scenario == Scenario.FRESH) emptyList<LogEntry>() else SampleData.logs)
    override val notificationsGranted = MutableStateFlow(scenario != Scenario.FRESH)
    override val language = MutableStateFlow(AppLanguage.SYSTEM)
    override val languageSupported = true
    override val rootLikely = true

    private var shizuku = ShizukuStatus(installed = true, running = true, granted = false, version = 13)

    override fun operator(id: String): Operator? = operatorIndex[id]
    override fun skin(id: String): Skin? = skinIndex[id]
    override fun preview(modId: String, name: String): File = File(library, "$modId/previews/$name")
    override fun shizukuStatus(): ShizukuStatus = shizuku

    /** Runs a pretend operation of [steps] steps, then [finish]. */
    private fun operate(title: String, steps: Int, message: String, finish: () -> Unit = {}) {
        scope.launch {
            for (step in 0 until steps) {
                progress.value = OperationProgress(title, "chararts/char_${100 + step}_sample.ab", step, steps)
                delay(260)
            }
            finish()
            applied.value = SampleData.applied(mods.value)
            progress.value = null
            results.emit(OperationResult(title, message, true))
        }
    }

    override fun refresh() {}

    override fun launchGame() {
        scope.launch { results.emit(OperationResult("启动游戏", "预览环境里没有游戏可以启动", false)) }
    }

    override fun repair() = operate("恢复 MOD", 5, "替换 5 个文件") { update.value = null }

    override fun restoreAll() = operate("还原全部游戏文件", 4, "还原 ${applied.value.bundles.size} 个文件") {
        mods.update { list -> list.map { it.copy(state = it.state.copy(enabled = false)) } }
    }

    override fun pickImport(folder: Boolean) {
        password.value = PasswordRequest("session", "加密的压缩包.7z", wrong = false)
    }

    override fun scanDownloads() {
        scope.launch {
            progress.value = OperationProgress("扫描下载目录", "Download/QQ", 1, 7)
            delay(500)
            progress.value = null
            found.value = SampleData.found
        }
    }

    override fun importFound(paths: List<String>) {
        found.value = null
        if (paths.isNotEmpty()) operate("导入 MOD", 3, "导入 ${paths.size} 个")
    }

    override fun dismissFound() {
        found.value = null
    }

    override fun answerPassword(password: String?) {
        val request = this.password.value ?: return
        this.password.value = null
        if (password.isNullOrEmpty()) return
        if (password != "amr" && !request.wrong) {
            this.password.value = request.copy(wrong = true)
        } else {
            operate("导入 MOD", 3, "导入 1 个")
        }
    }

    override fun setEnabled(ids: Collection<String>, enabled: Boolean) {
        if (ids.isEmpty()) return
        val set = ids.toSet()
        mods.update { list -> list.map { if (it.id in set) it.copy(state = it.state.copy(enabled = enabled)) else it } }
        operate("应用 MOD", 3, if (enabled) "替换 ${ids.size} 个文件" else "还原 ${ids.size} 个文件")
    }

    override fun bringToFront(id: String) {
        val top = (mods.value.maxOfOrNull { it.state.priority } ?: 0) + 1
        mods.update { list -> list.map { if (it.id == id) it.copy(state = ModState(it.enabled, top)) else it } }
        operate("应用 MOD", 2, "替换 1 个文件")
    }

    override fun rename(id: String, name: String) {
        if (name.isBlank()) return
        mods.update { list -> list.map { if (it.id == id) it.copy(info = it.info.copy(name = name.trim())) else it } }
    }

    override fun delete(ids: Collection<String>) {
        val set = ids.toSet()
        mods.update { list -> list.filter { it.id !in set } }
        applied.value = SampleData.applied(mods.value)
        scope.launch { results.emit(OperationResult("删除 MOD", "已删除 ${ids.size} 个 MOD", true)) }
    }

    private fun toggle(set: Set<String>, id: String) = if (id in set) set - id else set + id

    override fun toggleFavorite(operatorId: String) = settings.update { it.copy(favoriteCharacters = toggle(it.favoriteCharacters, operatorId)) }
    override fun toggleHidden(operatorId: String) = settings.update { it.copy(hiddenCharacters = toggle(it.hiddenCharacters, operatorId)) }

    override fun setAccessMode(mode: AccessMode?) = settings.update { it.copy(accessMode = mode) }

    override fun connect(mode: AccessMode) {
        scope.launch {
            settings.update { it.copy(accessMode = mode, onboarded = true) }
            access.value = AccessState.Connecting(mode)
            delay(700)
            if (mode == AccessMode.SHIZUKU) shizuku = shizuku.copy(granted = true)
            access.value = AccessState.Ready(mode, if (mode == AccessMode.ROOT) 0 else 2000)
            if (game.value.installed.isEmpty()) {
                game.value = GameStatus(
                    installed = listOf(InstalledGame(GameServer.OFFICIAL, "2.5.61", 2561, "", 0)),
                    server = GameServer.OFFICIAL,
                    versionId = SampleData.VERSION,
                )
            }
        }
    }

    override fun setServer(server: GameServer) {
        settings.update { it.copy(server = server.packageName) }
        game.update { it.copy(server = server) }
    }

    override fun setStopGame(value: Boolean) = settings.update { it.copy(stopGameBeforeApply = value) }
    override fun setBackgroundCheck(value: Boolean) = settings.update { it.copy(backgroundCheck = value) }
    override fun setCheckInterval(hours: Int) = settings.update { it.copy(checkIntervalHours = hours) }
    override fun setAutoRepair(value: Boolean) = settings.update { it.copy(autoRepair = value) }
    override fun setTheme(mode: ThemeMode) = settings.update { it.copy(themeMode = mode) }
    override fun setGlass(value: Boolean) = settings.update { it.copy(glassEffects = value) }
    override fun setOnlineImages(value: Boolean) = settings.update { it.copy(onlineImages = value) }
    override fun setScanFolders(folders: Set<String>) = settings.update { it.copy(scanFolders = folders) }

    override fun setLanguage(language: AppLanguage) {
        this.language.value = language
        PreviewStrings.language = when (language) {
            AppLanguage.ENGLISH -> "en"
            AppLanguage.TRADITIONAL_CHINESE -> "zh-Hant"
            else -> "zh"
        }
        Locale.setDefault(if (language == AppLanguage.ENGLISH) Locale.ENGLISH else Locale.SIMPLIFIED_CHINESE)
    }

    override suspend fun backupSize(): Long = applied.value.bundles.values.sumOf { it.originalSize }

    override suspend fun clearBackups(): Long {
        delay(300)
        return 312_000_000
    }

    override suspend fun refreshCatalog(): Result<Int> {
        delay(900)
        return Result.success(operators.value.size)
    }

    override suspend fun checkAppUpdate(): Result<AppRelease?> {
        delay(900)
        val found = AppRelease("1.1.0", "界面重做，修复返回键与多选的问题", "https://github.com/QAQ-Revival/AMR/releases", null)
        release.value = found
        return Result.success(found)
    }

    override fun clearLogs() {
        logs.value = emptyList()
    }

    override fun openUrl(url: String) {
        println("open $url")
    }

    override fun openNotificationSettings() {}

    override fun requestNotifications() {
        notificationsGranted.value = true
    }
}
