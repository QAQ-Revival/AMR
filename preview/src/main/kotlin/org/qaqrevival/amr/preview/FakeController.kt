package org.qaqrevival.amr.preview

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
import org.qaqrevival.amr.game.InstalledGame
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.choose
import org.qaqrevival.amr.privileged.AccessMode
import org.qaqrevival.amr.privileged.AccessState
import org.qaqrevival.amr.privileged.RemoteEntry
import org.qaqrevival.amr.privileged.ShizukuStatus
import org.qaqrevival.amr.ui.AmrController
import org.qaqrevival.amr.ui.AppInfo
import org.qaqrevival.amr.work.HeldImport
import org.qaqrevival.amr.work.ImportRequest
import org.qaqrevival.amr.work.OperationProgress
import org.qaqrevival.amr.work.OperationResult
import org.qaqrevival.amr.work.LockedArchive
import org.qaqrevival.amr.work.PasswordRequest
import org.qaqrevival.amr.work.UsableImport
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.viewer.ViewerFile
import org.qaqrevival.amr.viewer.ViewerTarget
import org.qaqrevival.amr.catalog.skinByName
import androidx.compose.ui.graphics.asSkiaBitmap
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
    private val operatorIndex = org.qaqrevival.amr.catalog.indexOperators(SampleData.operators)
    private val skinIndex = buildMap {
        for (skin in SampleData.operators.flatMap { it.skins }) {
            put(skin.id.lowercase(), skin)
            for (alias in skin.aliases) put(alias, skin)
        }
    }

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
    override val upgradeStopped = MutableStateFlow<String?>(null)
    override fun upgradeLibrary() {
        upgradeStopped.value = null
        operate("整理 MOD 库", 6, "已按部位整理，共 ${mods.value.size} 个版本")
    }
    override val resources = SampleData.resources
    override val operators = MutableStateFlow(SampleData.operators)
    override val catalogDate = MutableStateFlow(SampleData.catalogDate)
    private val broken = if (scenario == Scenario.UPDATED) samples.filter { it.inUse }.take(3) else emptyList()
    override val applied = MutableStateFlow(SampleData.applied(samples))
    override val update = MutableStateFlow(
        if (scenario == Scenario.UPDATED) {
            UpdateReport(
                oldVersion = "25-11-28-10-02-11-9f8e7d",
                newVersion = SampleData.VERSION,
                apkChanged = false,
                overwritten = broken.mapNotNull { it.info.file.logical }.distinct(),
                affectedMods = broken.map { it.id },
                missing = emptyList(),
            )
        } else {
            null
        },
    )
    override val progress = MutableStateFlow<OperationProgress?>(null)
    override val checking = MutableStateFlow<OperationProgress?>(null)
    override val results = MutableSharedFlow<OperationResult>(extraBufferCapacity = 8)
    override val password = MutableStateFlow<PasswordRequest?>(null)
    override val importRequest = MutableStateFlow<ImportRequest?>(null)
    override val held = MutableStateFlow<HeldImport?>(null)
    override val usable = MutableStateFlow<UsableImport?>(null)
    override val redundant: StateFlow<List<LibraryMod>> = mods
        .map { list -> list.filter { it.inUse && !it.kept && it.info.changesNothing } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    override val absent: StateFlow<List<LibraryMod>> = combine(mods, update) { list, report ->
        val gone = report?.absent.orEmpty().toSet()
        list.filter { it.inUse && !it.kept && it.id in gone }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    override val visible = true

    /** Reports the last [count] versions in use as being for files the game no longer has. */
    fun makeAbsent(count: Int) {
        val ids = mods.value.filter { it.inUse }.takeLast(count).map { it.id }
        update.value = UpdateReport(SampleData.VERSION, SampleData.VERSION, false, emptyList(), emptyList(), emptyList(), ids)
    }

    /** Turns the first [count] versions in use into ones that change nothing, as a pack's unmodified files are. */
    fun makeRedundant(count: Int) {
        val ids = mods.value.filter { it.inUse }.take(count).mapTo(HashSet()) { it.id }
        mods.update { list -> list.map { mod -> if (mod.id in ids) mod.copy(info = mod.info.copy(file = mod.info.file.copy(delta = emptyList()))) else mod } }
    }
    override val found = MutableStateFlow<List<RemoteEntry>?>(null)
    override val release = MutableStateFlow<AppRelease?>(null)
    private var logs = if (scenario == Scenario.FRESH) emptyList<LogEntry>() else SampleData.logs
    override val logRevision = MutableStateFlow(0L)
    override suspend fun logPage(filter: LogFilter, limit: Int) = logs.asReversed().filter(filter::matches).take(limit)
    override fun setLogDays(days: Int) = settings.update { it.copy(logDays = days) }
    override fun copyText(text: String) {
        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null)
    }
    override fun exportLogs(filter: LogFilter) {
        val picker = javax.swing.JFileChooser().apply { selectedFile = File("AMR.log.txt") }
        if (picker.showSaveDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION)
            picker.selectedFile.writeText(logs.asReversed().filter(filter::matches).joinToString("\n\n") { it.detail() })
    }
    override val notificationsGranted = MutableStateFlow(scenario != Scenario.FRESH)
    override val language = MutableStateFlow(AppLanguage.SYSTEM)
    override val languageSupported = true
    override val rootLikely = true

    private var shizuku = ShizukuStatus(installed = true, running = true, granted = false, version = 13)

    override fun operator(id: String): Operator? = operatorIndex[id.lowercase()]
    override fun skin(id: String): Skin? = skinIndex.skinByName(id)
    override fun preview(modId: String, name: String): File = File(library, "$modId/previews/$name")
    override fun shizukuStatus(): ShizukuStatus = shizuku

    // ---- viewer: bundles from `-Pamr.samples`, named by game path with `__` for `/` --------------

    override val media = DesktopViewerMedia(System.getProperty("amr.textures")?.let(::File))
    override val picked = MutableStateFlow<List<ViewerFile>>(emptyList())

    private fun sampleFiles(): List<ViewerFile> {
        val dir = System.getProperty("amr.samples")?.let(::File)?.takeIf { it.isDirectory } ?: return emptyList()
        return dir.listFiles().orEmpty().filter { it.name.endsWith(".ab") }.sortedBy { it.name }.map { f ->
            val logical = f.name.replace("__", "/")
            ViewerFile(f.name, logical, ContentTypes.classify(logical), f.length()) { f.readBytes() }
        }
    }

    override suspend fun viewerFiles(target: String): List<ViewerFile> {
        val all = sampleFiles()
        return when {
            target.startsWith(ViewerTarget.MOD + "sample:") -> target.substringAfter("sample:").let { key -> all.filter { key in it.key } }
            target.startsWith(ViewerTarget.MOD) -> {
                val info = mods.value.firstOrNull { it.id == target.removePrefix(ViewerTarget.MOD) }?.info
                val logical = info?.file?.logical
                // The sample of the version's own game path when there is one, cut to its parts, else any of its kind.
                all.filter { it.title.equals(logical, true) }.map { file ->
                    if (info?.cut != true) file else ViewerFile(file.key + info.parts, file.title, file.type, file.size) { cut(file.read(), info.parts) }
                }.ifEmpty { all.filter { it.type in info?.tags.orEmpty() } }
            }
            target.startsWith(ViewerTarget.ORIGINAL) -> all.filter { it.title.equals(target.removePrefix(ViewerTarget.ORIGINAL), true) }
            target.startsWith(ViewerTarget.GAME) -> {
                val id = target.removePrefix(ViewerTarget.GAME)
                val patterns = org.qaqrevival.amr.viewer.gameBundlePatterns(operator(id)?.resourceIds ?: setOf(id))
                all.filter { file -> patterns.any { it.matches(file.title) } }
                    .sortedWith(compareBy({ file -> patterns.indexOfFirst { it.matches(file.title) } }, { it.title }))
            }
            target.startsWith(ViewerTarget.BUNDLE) -> target.removePrefix(ViewerTarget.BUNDLE).substringAfterLast('/').substringBeforeLast('.').let { stem -> all.filter { stem in it.key } }
            else -> picked.value
        }
    }

    private fun cut(bytes: ByteArray, parts: List<String>): ByteArray = runCatching {
        org.qaqrevival.amr.unity.merge.BundleMerger.Cutter(org.qaqrevival.amr.unity.bundle.BundleFile.read(bytes)).cut(parts.toSet())
    }.getOrDefault(bytes)

    override fun pickViewerFiles() {
        picked.value = sampleFiles()
    }

    /** Runs a pretend operation of [steps] steps, then [finish]. */
    private fun operate(title: String, steps: Int, message: String, detailed: Boolean = false, finish: () -> Unit = {}) {
        scope.launch {
            for (step in 0 until steps) {
                progress.value = OperationProgress(title, "chararts/char_${100 + step}_sample.ab", step, steps, detailed)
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

    override fun setTextureQuality(scope: org.qaqrevival.amr.core.QualityScope, enabled: Boolean) {
        settings.value = settings.value.copy(quality = settings.value.quality.with(scope, enabled))
    }
    override fun applyAllArtwork() = Unit
    override fun stopArtwork() = Unit

    override fun restoreAll() = operate("还原全部游戏文件", 4, "还原 ${applied.value.bundles.size} 个文件") {
        mods.update { list -> list.map { it.copy(inUse = false) } }
    }

    override fun pickImport(folder: Boolean) {
        importRequest.value = if (folder) ImportRequest(listOf("制冰机合集"), listOf("制冰机合集")) else ImportRequest(listOf("加密的压缩包.7z"), listOf("加密的压缩包"))
    }

    override fun confirmImport(names: List<String>) {
        val request = importRequest.value ?: return
        importRequest.value = null
        // The sample archive is the encrypted one, to show the prompt that follows.
        if (request.sources.any { it.endsWith(".7z") }) {
            password.value = PasswordRequest("session", request.sources.mapIndexed { i, name -> LockedArchive(i, name) }, 0)
        } else {
            operate("导入 MOD", 24, "导入 24 个", detailed = true) { askUsable(6) }
        }
    }

    /** Offers [count] versions nothing uses as if they had just been imported. */
    fun askUsable(count: Int) {
        usable.value = UsableImport(mods.value.filter { !it.inUse && !it.info.unresolved }.take(count).map { it.id })
    }

    override fun answerUsable(use: Boolean) {
        val ids = usable.value?.ids ?: return
        usable.value = null
        if (use) choose(ids)
    }

    override fun cancelImport() {
        importRequest.value = null
    }

    override fun answerHeld(import: Boolean) {
        val files = held.value?.files ?: return
        held.value = null
        if (import) operate("导入 MOD", 6, "导入 ${files.size} 个", detailed = true)
    }

    override fun keep(ids: Collection<String>) {
        val kept = ids.toSet()
        mods.update { list -> list.map { if (it.id in kept) it.copy(kept = true) else it } }
    }

    override fun scanDownloads() {
        scope.launch {
            progress.value = OperationProgress("扫描", "Download/QQ", 1, 7)
            delay(500)
            progress.value = null
            found.value = SampleData.found
        }
    }

    override fun importFound(paths: List<String>) {
        found.value = null
        val names = paths.map { it.substringAfterLast('/') }
        if (names.isNotEmpty()) importRequest.value = ImportRequest(names, names.map { it.substringBeforeLast('.') })
    }

    override fun dismissFound() {
        found.value = null
    }

    override fun answerPasswords(answers: Map<Int, String>) {
        val request = password.value ?: return
        val wrong = request.archives.filter { it.id in answers && answers[it.id] != "amr" }.map { it.copy(wrong = true) }
        val imported = request.imported + answers.size - wrong.size
        password.value = if (wrong.isEmpty()) null else request.copy(archives = wrong, imported = imported)
        if (wrong.isEmpty() && imported > 0) operate("导入 MOD", 3, "导入 $imported 个")
    }

    override fun choose(use: Collection<String>, drop: Collection<String>) {
        if (use.isEmpty() && drop.isEmpty()) return
        val chosen = choose(mods.value, use, drop)
        mods.update { list -> list.map { it.copy(inUse = it.id in chosen) } }
        operate("应用 MOD", 3, "替换 1 个文件") { applied.value = SampleData.applied(mods.value) }
    }

    override suspend fun pickPreviewImages(): List<String> =
        samples.mapNotNull { mod -> mod.info.previews.firstOrNull()?.let { preview(mod.id, it).toURI().toString() } }
            .take(2)

    private val thumbnails = File(dataDir, "part-thumbnails")

    /** Drawn from the sample bundle when there is one; a mod without one lends its own picture. */
    override suspend fun partThumbnail(modId: String?, logical: String, key: String): File? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val own = modId?.let { id -> mods.value.firstOrNull { it.id == id }?.info?.previews?.firstOrNull()?.let { preview(id, it) } }
        val file = sampleFiles().firstOrNull { it.title.equals(logical, true) } ?: return@withContext own
        val out = File(thumbnails, Integer.toHexString("${file.key}|$key".hashCode()) + ".png")
        if (out.isFile) return@withContext out
        val still = runCatching {
            val contents = org.qaqrevival.amr.unity.assets.BundleContents.read(org.qaqrevival.amr.unity.bundle.BundleFile.read(file.read()))
            org.qaqrevival.amr.viewer.PartStill.render(contents, key, media, 360)
        }.getOrNull() ?: return@withContext own
        out.parentFile.mkdirs()
        out.writeBytes(org.jetbrains.skia.Image.makeFromBitmap(still.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
        out
    }

    private val partLists = mutableMapOf<String, List<org.qaqrevival.amr.library.PartRef>>()
    override fun cachedGameParts(target: String) = partLists[target]?.takeIf { gameReadable }
    override fun apkOnly(logical: String) = kotlinx.coroutines.flow.flowOf(
        logical == "chararts/char_002_amiya.ab" || logical == "arts/ui/namecardskin/[uc]${resources.cards.keys.firstOrNull()}.ab" ||
            logical == "audio/sound_beta_2/avg_se_0.ab" || logical == "avg/characters/avg_npc_083.ab"
    )
    override suspend fun gameParts(target: String) = cachedGameParts(target) ?: loadParts(target).also {
        if (gameReadable) partLists[target] = it
    }

    /** From the sample bundles where there are any, else what the catalog says the operator has. */
    private suspend fun loadParts(target: String): List<org.qaqrevival.amr.library.PartRef> {
        if (!gameReadable) return emptyList()
        if (target.startsWith(ViewerTarget.STORY)) {
            // What the catalog says the story shows: its pictures (in their album where it has one) and portraits.
            val story = target.removePrefix(ViewerTarget.STORY)
            val pictures = resources.pictures.filterValues { story in it }.keys.sorted().map { name ->
                val album = resources.textures.entries.firstOrNull { name in it.value.values }?.key
                val folder = if (name.startsWith("bg_")) "avg/bg" else if (album != null) "avg/imgs" else "avg/images"
                org.qaqrevival.amr.library.PartRef("$folder/${album ?: name}.ab", "cg:$name")
            }
            val portraits = resources.portraits.filterValues { story in it }.keys.sorted().map { org.qaqrevival.amr.library.PartRef("avg/characters/$it.ab", "story:$it") }
            return pictures + portraits
        }
        if (!target.startsWith(ViewerTarget.GAME)) return emptyList()
        val op = operator(target.removePrefix(ViewerTarget.GAME)) ?: return emptyList()
        val samples = sampleFiles()
        val out = ArrayList<org.qaqrevival.amr.library.PartRef>()
        suspend fun add(logical: String, assumed: List<String>) {
            val real = samples.firstOrNull { it.title.equals(logical, true) }?.let { org.qaqrevival.amr.unity.merge.BundleParts.inspect(it.read())?.objects?.keys }
            out += (real ?: assumed).map { org.qaqrevival.amr.library.PartRef(logical, it) }
        }
        for (form in op.resourceIds) {
            add("chararts/$form.ab", listOfNotNull("art:${form}_1", "art:${form}_2".takeIf { op.rarity >= 4 }, "battle:$form", "base:$form"))
            val outfits = op.skins.filter { !it.isDefault && it.illust.removePrefix("illust_").startsWith(form + "_") }
            if (outfits.isNotEmpty()) add("skinpack/$form.ab", outfits.flatMap { skin ->
                val stem = skin.illust.removePrefix("illust_")
                listOf("art:$stem", "battle:$stem", "base:$stem")
            })
            for (skin in op.skins.filter { it.dyn.isNotEmpty() && it.dyn.removePrefix("dyn_illust_").startsWith(form + "_") }) {
                val stem = skin.dyn.removePrefix("dyn_illust_")
                out += org.qaqrevival.amr.library.PartRef("arts/dynchars/$stem.ab", "dynamic:$stem")
            }
        }
        return out
    }

    /** What the catalog names of each kind, and the sample bundles of it. */
    override suspend fun gameSubjects(types: Set<String>): List<String> {
        if (!gameReadable) return emptyList()
        val known = resources.cards.keys.map { "arts/ui/namecardskin/[uc]$it.ab" } +
            resources.backgrounds.keys.map { "arts/ui/homebackground/$it.ab" } + resources.themes.keys.map { "arts/ui/hometheme/$it.ab" } +
            resources.enemies.keys.map { "battle/prefabs/enemies/$it.ab" } + resources.music.keys.map { "audio/sound_beta_2/music/$it.ab" } +
            // Sounds of each kind the game keeps apart, named as it names them.
            listOf("avg_se_0", "avg_se_1", "enmy_snd_atk_1", "enmy_snd_skill_2", "player/p_skill_1", "player/p_atk_3", "ambience", "cnstrct_snd_1").map { "audio/sound_beta_2/$it.ab" } +
            listOf("audio/custom_se/act25side.ab", "audio/persist_se/persist_se_0.ab")
        return (known + sampleFiles().map { it.title.lowercase() }).filter { ContentTypes.classify(it) in types }.distinct()
    }

    /** Whether the game's files can be read, as with access granted. */
    var gameReadable = true

    override fun refreshMod(id: String) = operate("刷新 MOD", 1, "已更新预览图") {}

    override suspend fun edit(id: String, name: String, description: String, previews: List<String>) {
        val names = previews.map { source ->
            if (!source.startsWith("file:")) source else {
                val file = preview(id, "picked-${java.util.UUID.randomUUID()}.jpg")
                file.parentFile.mkdirs()
                File(java.net.URI(source)).copyTo(file)
                file.name
            }
        }
        mods.update { list ->
            list.map { if (it.id == id) it.copy(info = it.info.copy(name = name.trim().ifEmpty { it.info.name }, description = description.trim(), previews = names)) else it }
        }
    }

    override fun delete(ids: Collection<String>, part: PartRef?) {
        val set = ids.toSet()
        if (part != null && mods.value.singleOrNull { it.id in set }?.info?.slots?.singleOrNull() != part) return
        mods.update { list -> list.filter { it.id !in set } }
        applied.value = SampleData.applied(mods.value)
        scope.launch { results.emit(OperationResult("删除 MOD", "已删除 ${ids.size} 个版本", true)) }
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
    override fun setRepeatAnimations(value: Boolean) = settings.update { it.copy(repeatAnimations = value) }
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

    var libraryBackup = 1_260_000_000L
    override suspend fun libraryBackupSize(): Long = libraryBackup
    override fun restoreLibrary() = operate("恢复旧 MOD 库", 4, "已恢复旧 MOD 库")
    override suspend fun deleteLibraryBackup() {
        delay(300)
        libraryBackup = 0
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
        logs = emptyList()
        logRevision.value++
    }

    override fun openUrl(url: String) {
        println("open $url")
    }

    override fun openNotificationSettings() {}

    override fun requestNotifications() {
        notificationsGranted.value = true
    }
}
