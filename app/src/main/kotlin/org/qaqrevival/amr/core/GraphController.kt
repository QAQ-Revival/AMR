package org.qaqrevival.amr.core

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.qaqrevival.amr.BuildConfig
import org.qaqrevival.amr.R
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.Skin
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.engine.UpdateReport
import org.qaqrevival.amr.game.GameServer
import org.qaqrevival.amr.game.GameStatus
import org.qaqrevival.amr.library.ImportItem
import org.qaqrevival.amr.library.ImportSource
import org.qaqrevival.amr.library.ModImporter
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.engine.GameSession
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.operatorInventory
import org.qaqrevival.amr.privileged.AccessManager
import org.qaqrevival.amr.privileged.AccessMode
import org.qaqrevival.amr.privileged.AccessState
import org.qaqrevival.amr.privileged.RemoteEntry
import org.qaqrevival.amr.privileged.ShizukuStatus
import org.qaqrevival.amr.ui.AmrController
import org.qaqrevival.amr.ui.storyIds
import org.qaqrevival.amr.ui.AppInfo
import org.qaqrevival.amr.work.AppVisibility
import org.qaqrevival.amr.work.HeldImport
import org.qaqrevival.amr.work.ImportRequest
import org.qaqrevival.amr.work.OperationProgress
import org.qaqrevival.amr.work.OperationResult
import org.qaqrevival.amr.work.PasswordRequest
import org.qaqrevival.amr.work.UsableImport
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.viewer.PartStill
import org.qaqrevival.amr.viewer.ViewerFile
import org.qaqrevival.amr.viewer.EffectReader
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.viewer.ViewerMedia
import org.qaqrevival.amr.viewer.ViewerTarget
import java.io.File
import java.io.IOException

/** The screens' view of [AppGraph]. */
class GraphController(private val graph: AppGraph) : AmrController {
    /** What only an activity can do; set while one exists. */
    interface Host {
        fun pickImport(folder: Boolean)
        fun pickViewerFiles()
        fun pickPreviewImages()
        fun pickLogDestination()
        fun requestNotifications()
    }

    @Volatile var host: Host? = null

    private val app get() = graph.app
    private val scope get() = graph.scope

    override val info = AppInfo(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE.toLong(),
        commit = BuildConfig.SOURCE_COMMIT,
        repository = BuildConfig.REPOSITORY,
        androidRelease = Build.VERSION.RELEASE.orEmpty(),
        sdk = Build.VERSION.SDK_INT,
    )

    override val settings: StateFlow<AppSettings> get() = graph.settings.settings
    override val game: StateFlow<GameStatus> get() = graph.games.status
    override val access: StateFlow<AccessState> get() = graph.access.state
    override val mods: StateFlow<List<LibraryMod>> get() = graph.library.mods
    override val libraryLoaded: StateFlow<Boolean> get() = graph.library.loaded
    override val upgradeStopped: StateFlow<String?> get() = graph.operations.stopped
    override fun upgradeLibrary() = graph.operations.upgradeLibrary()
    /** The app is to end: the library is the older version's again. */
    val closing: StateFlow<Boolean> get() = graph.operations.closing
    override val operators: StateFlow<List<Operator>> get() = graph.catalog.operators
    override val resources get() = graph.catalog.resources
    override val catalogDate: StateFlow<String> get() = graph.catalog.generatedAt
    override val update: StateFlow<UpdateReport?> get() = graph.operations.update
    override val progress: StateFlow<OperationProgress?> get() = graph.operations.progress
    override val checking: StateFlow<OperationProgress?> get() = graph.operations.checking
    override val results: SharedFlow<OperationResult> get() = graph.operations.results
    override val password: StateFlow<PasswordRequest?> get() = graph.operations.password
    override val found: StateFlow<List<RemoteEntry>?> get() = graph.operations.found
    override val release: StateFlow<AppRelease?> get() = graph.appUpdates.latest
    override val logRevision: StateFlow<Long> get() = graph.log.changes
    override suspend fun logPage(filter: LogFilter, limit: Int) = withContext(Dispatchers.IO) {
        graph.log.read(filter, limit)
    }

    override val applied: StateFlow<AppliedState> = combine(
        graph.operations.progress.map { it == null }.distinctUntilChanged(),
        graph.games.status.map { it.server }.distinctUntilChanged(),
    ) { idle, _ -> idle }
        .filter { it }
        .map { withContext(Dispatchers.IO) { graph.engine.appliedState(graph.games.selectedServer()) } }
        .stateIn(scope, SharingStarted.Eagerly, AppliedState())

    override val held: StateFlow<HeldImport?> get() = graph.operations.held
    override val usable: StateFlow<UsableImport?> get() = graph.operations.usable
    override val redundant: StateFlow<List<LibraryMod>> = graph.library.mods
        .map { mods -> mods.filter { it.inUse && !it.kept && it.info.changesNothing } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    override val absent: StateFlow<List<LibraryMod>> = combine(graph.library.mods, graph.operations.update) { mods, report ->
        val gone = report?.absent.orEmpty().toSet()
        if (gone.isEmpty()) emptyList() else mods.filter { it.inUse && !it.kept && it.id in gone }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    override val visible: Boolean get() = AppVisibility.visible

    private var pendingImport: List<ImportSource> = emptyList()
    private val _importRequest = MutableStateFlow<ImportRequest?>(null)
    override val importRequest: StateFlow<ImportRequest?> = _importRequest.asStateFlow()

    private val _notificationsGranted = MutableStateFlow(notificationsAllowed())
    override val notificationsGranted: StateFlow<Boolean> = _notificationsGranted.asStateFlow()

    private val _language = MutableStateFlow(AppLanguages.current(app))
    override val language: StateFlow<AppLanguage> = _language.asStateFlow()
    override val languageSupported: Boolean get() = AppLanguages.supported
    override val rootLikely: Boolean by lazy { AccessManager.rootLikelyAvailable() }

    private fun notificationsAllowed(): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Called when the activity comes to the front. */
    fun onResume() {
        _notificationsGranted.value = notificationsAllowed()
        _language.value = AppLanguages.current(app)
        scope.launch {
            graph.games.refresh()
            graph.operations.checkForUpdates()
            graph.appUpdates.check()
        }
    }

    fun onNotificationPermissionResult() {
        _notificationsGranted.value = notificationsAllowed()
    }

    override fun operator(id: String): Operator? = graph.catalog.operator(id)
    override fun skin(id: String): Skin? = graph.catalog.skin(id)?.second
    override fun preview(modId: String, name: String): File = graph.library.previewOf(modId, name)
    override fun shizukuStatus(): ShizukuStatus = graph.access.shizukuStatus()

    // ---- viewer --------------------------------------------------------------------------------

    override val media: ViewerMedia get() = graph.media
    private val _picked = MutableStateFlow<List<ViewerFile>>(emptyList())
    override val picked: StateFlow<List<ViewerFile>> = _picked.asStateFlow()

    override fun pickViewerFiles() {
        host?.pickViewerFiles()
    }

    /** Files chosen in the picker; they are read from the provider when shown, never copied. */
    fun onViewerFilesPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _picked.value = uris.map { uri ->
            var name = uri.lastPathSegment?.substringAfterLast('/') ?: "bundle"
            var size = 0L
            runCatching {
                app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.let { name = it }
                        size = c.getLong(1)
                    }
                }
            }
            ViewerFile(uri.toString(), name, ContentTypes.OTHER, size) {
                withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException(name)
                }
            }
        }
    }

    private fun effectReader(session: org.qaqrevival.amr.engine.GameSession, logical: String, original: Boolean): EffectReader? {
        if (!logical.startsWith("skinpack/token_")) return null
        val links = resources.effects
        return { targets ->
            var found: BundleContents? = null
            for (key in targets.mapNotNull(links::get).distinct()) {
                val info = session.index.resolve(key) ?: continue
                val bytes = withContext(Dispatchers.IO) { if (original) pristine(session, info) else session.originals.read(info) } ?: continue
                found = BundleContents.effectImages(BundleFile.read(bytes), targets)
                if (found != null) break
            }
            found
        }
    }

    override suspend fun viewerFiles(target: String): List<ViewerFile> = when {
        target.startsWith(ViewerTarget.MOD) -> {
            val info = graph.library.get(target.removePrefix(ViewerTarget.MOD))?.info
            listOfNotNull(info?.file?.takeIf { it.kind == FileKind.BUNDLE }?.let { file ->
                ViewerFile("${info.id}/${file.path}", file.logical ?: file.origin.ifEmpty { file.path }, ContentTypes.classify(file.logical),
                    file.size, file.delta.orEmpty().toSet(), textureOnly = file.textureOnly,
                    original = file.logical?.let { logical -> suspend {
                        withContext(Dispatchers.IO) {
                            val session = graph.games.session()
                            session.index.resolve(logical)?.takeIf { it.size <= 48L * 1024 * 1024 }?.let { pristine(session, it) }
                        }
                    } }) {
                    withContext(Dispatchers.IO) { graph.library.fileOf(info).readBytes() }
                }
            })
        }
        target.startsWith(ViewerTarget.GAME) -> gameFiles(target.removePrefix(ViewerTarget.GAME))
        target.startsWith(ViewerTarget.BUNDLE) -> {
            val session = graph.games.session()
            val info = session.index.resolve(target.removePrefix(ViewerTarget.BUNDLE))
            withContext(Dispatchers.IO) {
                listOfNotNull(info?.takeIf { session.originals.has(it) }?.let { found ->
                    val logical = found.logical.lowercase()
                    ViewerFile("game/$logical", logical, ContentTypes.classify(logical), found.size, gameEdits(session, found), effects = effectReader(session, logical, false)) {
                        withContext(Dispatchers.IO) { session.originals.read(found) ?: throw IOException(logical) }
                    }
                })
            }
        }
        target.startsWith(ViewerTarget.BEFORE) -> {
            val session = graph.games.session()
            val logical = target.removePrefix(ViewerTarget.BEFORE)
            listOfNotNull(session.index.resolve(logical)?.let { info ->
                ViewerFile("before/$logical", logical, ContentTypes.classify(logical), info.size) {
                    withContext(Dispatchers.IO) { graph.engine.beforeEnhancement(session, info) ?: throw IOException(logical) }
                }
            })
        }
        target.startsWith(ViewerTarget.ORIGINAL) -> {
            val session = graph.games.session()
            val info = session.index.resolve(target.removePrefix(ViewerTarget.ORIGINAL))
            withContext(Dispatchers.IO) {
                listOfNotNull(info?.takeIf { session.originals.has(it) }?.let { found ->
                    val logical = found.logical.lowercase()
                    ViewerFile("original/$logical", logical, ContentTypes.classify(logical), found.size, effects = effectReader(session, logical, true)) {
                        withContext(Dispatchers.IO) { pristine(session, found) ?: throw IOException(logical) }
                    }
                })
            }
        }
        else -> _picked.value
    }

    /**
     * The game's own copy of [info]: the file in the game while no mod is laid over it, else the
     * copy saved before the first one was. Looked up when read, so a switch made meanwhile counts.
     */
    private fun pristine(session: org.qaqrevival.amr.engine.GameSession, info: org.qaqrevival.amr.game.AbInfo): ByteArray? {
        val record = graph.engine.appliedState(session.server).bundles[info.logical.lowercase()]
        return when {
            record == null -> session.originals.read(info)
            record.originalLocation == org.qaqrevival.amr.engine.OriginalLocation.APK -> session.originals.readFromApk(info.name)
            else -> graph.backups.read(session.server, record.originalMd5)
        }
    }

    override suspend fun partThumbnail(modId: String?, logical: String, key: String): File? {
        if (modId != null) {
            val mod = graph.library.get(modId) ?: return null
            val file = mod.info.file.takeIf { it.kind == FileKind.BUNDLE } ?: return null
            // Animated artwork and a story portrait are the whole bundle: the still drawn at import is this picture.
            if (key.startsWith("dynamic:") || key.startsWith("story:")) {
                mod.info.previews.firstOrNull { it.startsWith("render") }?.let { name -> graph.library.previewOf(modId, name).takeIf { it.isFile }?.let { return it } }
            }
            val source = graph.library.fileOf(mod.info)
            return graph.partThumbnails.get("mod|$modId|${file.sha1}|${source.length()}", key) { source.readBytes() }
        }
        // A thumbnail never asks for access; the rows keep their icons until the game can be read.
        val session = graph.games.sessions.value ?: runCatching { graph.games.session(askPermission = false) }.getOrNull() ?: return null
        if (key == PartStill.FILE) {
            val theme = PartStill.themeId(logical)
            if (theme != null) partThumbnail(null, PartStill.THEME_GALLERY, "theme:$theme")?.let { return it }
        }
        val info = session.index.resolve(logical) ?: return null
        val original = applied.value.bundles[logical.lowercase()]?.originalMd5 ?: info.md5
        val effects = effectReader(session, logical, true)
        val stamp = "game|${session.server.packageName}|$original" + if (effects == null) "" else "|effects:${session.index.versionId}"
        return graph.partThumbnails.get(stamp, key, effects) { pristine(session, info) }
    }

    private suspend fun gameEdits(session: org.qaqrevival.amr.engine.GameSession, info: org.qaqrevival.amr.game.AbInfo): Set<Long> {
        val record = applied.value.takeIf { it.server == session.server.packageName }?.bundles?.get(info.logical.lowercase())
            ?: return emptySet()
        if (record.layers.isEmpty()) return emptySet()
        return withContext(Dispatchers.IO) {
            try {
                graph.engine.visibleEdits(session, info, record)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptySet() // An unresolved mark must not hide the actual preview.
            }
        }
    }

    /** The game's bundles of one operator, in the order the viewer lists them. */
    private suspend fun gameFiles(operatorId: String): List<ViewerFile> {
        val session = graph.games.session()
        return gameInfos(session, operatorId).map { (logical, info) ->
            ViewerFile("game/$logical", logical, ContentTypes.classify(logical), info.size, gameEdits(session, info)) {
                withContext(Dispatchers.IO) { session.originals.read(info) ?: throw IOException(logical) }
            }
        }
    }

    private suspend fun gameInfos(session: org.qaqrevival.amr.engine.GameSession, operatorId: String): List<Pair<String, org.qaqrevival.amr.game.AbInfo>> {
        // `charpack/` holds only the battle prefab; its models are in `chararts/` and `skinpack/`.
        val patterns = org.qaqrevival.amr.viewer.gameBundlePatterns(graph.catalog.operator(operatorId)?.resourceIds ?: setOf(operatorId))
        val portraits = graph.catalog.resources.portraitOwners
        return withContext(Dispatchers.IO) {
            session.index.all.mapNotNull { info ->
                val logical = info.logical.lowercase()
                val portrait = if (logical.startsWith("avg/characters/")) portraits[logical.substringAfterLast('/').removeSuffix(".ab")] else null
                val rank = if (portrait == null) patterns.indexOfFirst { it.matches(logical) } else if (portrait == operatorId) 3 else -1
                // Listed is not the same as present: a voice language never downloaded is missing.
                if (rank < 0 || !session.originals.has(info)) null else Triple(rank, logical, info)
            }.sortedWith(compareBy({ it.first }, { it.second })).map { it.second to it.third }
        }
    }

    private val gamePartLists = java.util.concurrent.ConcurrentHashMap<String, List<PartRef>>()
    // A new resource version replaces the previous inventory. Tabs share
    // the classification of each file and never retain obsolete versions.
    private val subjectLock = kotlinx.coroutines.sync.Mutex()
    private var subjectVersion = ""
    private var gameSubjectLists: Map<String, List<String>> = emptyMap()

    override suspend fun gameSubjects(types: Set<String>): List<String> {
        if (types.isEmpty()) return emptyList()
        // Never asks for access: the list shows the files mods were made for until the game can be read.
        val session = graph.games.sessions.value ?: runCatching { graph.games.session(askPermission = false) }.getOrNull() ?: return emptyList()
        val version = "${session.server.packageName}|${session.index.versionId}|${session.index.manifestName}"
        return withContext(Dispatchers.Default) {
            subjectLock.withLock {
                if (subjectVersion != version) {
                    gameSubjectLists = session.index.all.asSequence().map { it.logical.lowercase() }
                        .filter { it.endsWith(".ab") }.distinct().groupBy(ContentTypes::classify)
                    subjectVersion = version
                }
                types.flatMap { gameSubjectLists[it].orEmpty() }
            }
        }
    }

    /**
     * A story's pictures, backgrounds and portraits, from the game's own list of what each bundle
     * holds: no bundle is opened for it. A picture belongs to the stories the catalog says show it.
     */
    private suspend fun storyParts(session: org.qaqrevival.amr.engine.GameSession, storyId: String): List<PartRef>? {
        val manifest = graph.games.manifest(session) ?: return null
        val catalog = graph.catalog.resources
        val folders = listOf("/avg/images/", "/avg/imgs/", "/avg/bg/", "/avg/backgrounds/")
        return withContext(Dispatchers.Default) {
            val parts = ArrayList<PartRef>()
            for ((bundle, assets) in manifest.assetsByBundle) {
                if (!bundle.startsWith("avg/") || session.index.resolve(bundle) == null) continue
                val stem = bundle.substringAfterLast('/').removeSuffix(".ab")
                if (bundle.startsWith("avg/characters/")) {
                    if (storyId in catalog.portraits[stem].orEmpty()) parts += PartRef(bundle, "story:$stem")
                } else if (folders.any { bundle.startsWith(it.drop(1)) }) {
                    for (asset in assets) {
                        val path = "/" + asset.lowercase()
                        if (folders.none { it in path }) continue
                        val picture = path.substringAfterLast('/').substringBeforeLast('.')
                        val shown = catalog.pictureStories(picture).ifEmpty { catalog.storyIds(bundle) }
                        if (storyId in shown) parts += PartRef(bundle, "cg:$picture")
                    }
                }
            }
            parts.distinct()
        }
    }

    private data class Roster(val key: String, val operators: List<Operator>, val parts: Map<String, List<PartRef>>)
    @Volatile private var roster: Roster? = null
    private val rosterLock = kotlinx.coroutines.sync.Mutex()

    private fun readyRoster(session: GameSession): Roster? = roster?.takeIf {
        it.key == partKey(session, "") && it.operators === operators.value
    }

    private suspend fun inventory(session: GameSession): Roster? = withContext(Dispatchers.Default) {
        rosterLock.withLock {
            readyRoster(session)?.let { return@withLock it }
            val list = operators.value
            if (list.isEmpty()) return@withLock null
            val manifest = graph.games.manifest(session) ?: return@withLock null
            val parts = operatorInventory(list, graph.catalog.resources.portraitOwners, session.index.logicalPaths, manifest)
            Roster(partKey(session, ""), list, parts).also { roster = it }
        }
    }

    init {
        // Start as soon as the game and character list are available, before scrolling.
        scope.launch {
            combine(graph.games.sessions, operators) { session, _ -> session }.collect { session ->
                if (session != null) inventory(session)
            }
        }
    }

    private fun partKey(session: GameSession, target: String) =
        "${session.server.packageName}|${session.index.versionId}|${session.index.manifestName}|$target"

    override fun cachedGameParts(target: String): List<PartRef>? {
        val session = graph.games.sessions.value ?: return null
        val status = game.value
        if (status.server != session.server || status.versionId != session.index.versionId) return null
        if (target.startsWith(ViewerTarget.GAME)) {
            readyRoster(session)?.parts?.get(target.removePrefix(ViewerTarget.GAME))?.let { return it }
        }
        return gamePartLists[partKey(session, target)]
    }

    // Rows can appear before the first session is ready. Refresh also when a download
    // replaces a packaged file without changing the game version.
    override fun apkOnly(logical: String) = graph.games.sessions.map { session ->
        val status = game.value
        if (session == null || session.server != status.server || session.index.versionId != status.versionId) return@map false
        val info = session.index.resolve(logical) ?: return@map false
        withContext(Dispatchers.IO) {
            try {
                session.originals.apkOnly(info)
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
    }.distinctUntilChanged()

    override suspend fun gameParts(target: String): List<PartRef> {
        // Never ask for access when listing the operator cards.
        val status = game.value
        val session = graph.games.sessions.value?.takeIf { it.server == status.server && it.index.versionId == status.versionId }
            ?: runCatching { graph.games.session(askPermission = false) }.getOrNull() ?: return emptyList()
        val cacheKey = partKey(session, target)
        gamePartLists[cacheKey]?.let { return it }
        if (target.startsWith(ViewerTarget.STORY)) {
            return runCatching { storyParts(session, target.removePrefix(ViewerTarget.STORY)) }.getOrNull()?.also { gamePartLists[cacheKey] = it }.orEmpty()
        }
        if (!target.startsWith(ViewerTarget.GAME)) return emptyList()
        val operatorId = target.removePrefix(ViewerTarget.GAME)
        inventory(session)?.parts?.get(operatorId)?.let { return it }
        return runCatching {
            val splittable = setOf(ContentTypes.ORIGINAL, ContentTypes.SKIN, ContentTypes.DYNAMIC, ContentTypes.STORY)
            val applied = withContext(Dispatchers.IO) { graph.engine.appliedState(session.server) }
            var complete = true
            val parts = gameInfos(session, operatorId).filter { ContentTypes.classify(it.first) in splittable }.flatMap { (logical, info) ->
                val original = applied.bundles[logical]?.originalMd5 ?: info.md5
                val keys = graph.parts.original("${session.server.packageName}|$original", logical) { pristine(session, info) }
                if (keys == null) complete = false
                keys.orEmpty().map { PartRef(logical, it) }
            }
            // A bundle that could not be read is asked for again next time.
            if (complete) gamePartLists[cacheKey] = parts
            parts
        }.getOrDefault(emptyList())
    }

    override fun refresh() {
        scope.launch {
            graph.games.refresh()
            graph.operations.checkForUpdates()
        }
    }

    override fun launchGame() = graph.operations.launchGame()
    override fun repair() = graph.operations.repair()
    override fun restoreAll() = graph.operations.restoreAll()
    override fun setTextureQuality(scope: QualityScope, enabled: Boolean) = graph.operations.setTextureQuality(scope, enabled)
    override fun applyAllArtwork() = graph.operations.applyAllArtwork()
    override fun stopArtwork() = graph.operations.stopArtwork()

    override fun pickImport(folder: Boolean) {
        host?.pickImport(folder)
    }

    override fun scanDownloads() = graph.operations.scanDownloads()

    override fun importFound(paths: List<String>) {
        graph.operations.clearFound()
        offerImport(paths.map { ImportSource.Remote(it) })
    }

    /** Asks what to call the mods of [sources]; the import starts once that is answered. */
    fun offerImport(sources: List<ImportSource>) {
        if (sources.isEmpty()) return
        scope.launch {
            val named = withContext(Dispatchers.IO) { sources.map(graph.importer::named) }
            pendingImport = named
            _importRequest.value = ImportRequest(named.map { it.name }, named.map(ModImporter::defaultTitle))
        }
    }

    override fun confirmImport(names: List<String>) {
        val sources = pendingImport
        cancelImport()
        if (sources.isNotEmpty()) graph.operations.import(sources.mapIndexed { i, source -> ImportItem(source, names.getOrNull(i).orEmpty()) })
    }

    override fun cancelImport() {
        pendingImport = emptyList()
        _importRequest.value = null
    }

    override fun answerHeld(import: Boolean) = graph.operations.answerHeld(import)

    override fun answerUsable(use: Boolean) = graph.operations.answerUsable(use)

    override fun keep(ids: Collection<String>) {
        if (ids.isNotEmpty()) scope.launch { graph.library.keep(ids) }
    }

    override fun dismissFound() = graph.operations.clearFound()
    override fun answerPasswords(answers: Map<Int, String>) = graph.operations.answerPasswords(answers)

    override fun choose(use: Collection<String>, drop: Collection<String>) = graph.operations.choose(use, drop)

    private var imagePick: CompletableDeferred<List<String>>? = null

    override suspend fun pickPreviewImages(): List<String> {
        val activity = host ?: return emptyList()
        if (imagePick != null) return emptyList()
        val pending = CompletableDeferred<List<String>>()
        imagePick = pending
        return try {
            activity.pickPreviewImages()
            pending.await()
        } finally {
            imagePick = null
        }
    }

    fun onPreviewImages(uris: List<Uri>) {
        imagePick?.complete(uris.filter { it.scheme == "content" }.map { it.toString() })
    }

    override suspend fun edit(id: String, name: String, description: String, previews: List<String>) {
        try {
            graph.importer.edit(id, name, description, previews)
        } catch (e: Exception) {
            graph.log.error("$name\n${graph.library.dir(id)}", e, "MOD")
            throw e
        }
    }

    override fun refreshMod(id: String) = graph.operations.refreshMod(id)

    override fun delete(ids: Collection<String>, part: PartRef?) {
        if (ids.isNotEmpty()) graph.operations.delete(ids, part)
    }

    override fun toggleFavorite(operatorId: String) {
        scope.launch { graph.settings.toggleFavorite(operatorId) }
    }

    override fun toggleHidden(operatorId: String) {
        scope.launch { graph.settings.toggleHidden(operatorId) }
    }

    override fun setAccessMode(mode: AccessMode?) {
        scope.launch {
            graph.settings.setAccessMode(mode)
            // Enabling auto keeps the service the user just verified.
            if (graph.access.current == null || (mode != null && (graph.access.state.value as? AccessState.Ready)?.mode != mode)) {
                graph.access.disconnect()
            }
            graph.games.refresh()
            graph.operations.checkForUpdates()
        }
    }

    override fun connect(mode: AccessMode) {
        scope.launch {
            graph.settings.setAccessMode(mode)
            runCatching { graph.access.connect(mode) }
            graph.settings.setOnboarded()
            graph.games.refresh()
            graph.operations.checkForUpdates()
        }
    }

    override fun setServer(server: GameServer) {
        scope.launch {
            graph.settings.setServer(server.packageName)
            graph.games.refresh()
            graph.operations.checkForUpdates()
        }
    }

    override fun setStopGame(value: Boolean) { scope.launch { graph.settings.setStopGame(value) } }
    override fun setBackgroundCheck(value: Boolean) { scope.launch { graph.settings.setBackgroundCheck(value) } }
    override fun setCheckInterval(hours: Int) { scope.launch { graph.settings.setCheckInterval(hours) } }
    override fun setAutoRepair(value: Boolean) { scope.launch { graph.settings.setAutoRepair(value) } }
    override fun setTheme(mode: ThemeMode) { scope.launch { graph.settings.setTheme(mode) } }
    override fun setGlass(value: Boolean) { scope.launch { graph.settings.setGlass(value) } }
    override fun setOnlineImages(value: Boolean) { scope.launch { graph.settings.setOnlineImages(value) } }
    override fun setRepeatAnimations(value: Boolean) { scope.launch { graph.settings.setRepeatAnimations(value) } }
    override fun setScanFolders(folders: Set<String>) { scope.launch { graph.settings.setScanFolders(folders) } }

    override fun setLanguage(language: AppLanguage) {
        scope.launch { graph.log.info("language → $language", app.getString(R.string.logs_settings)) }
        AppLanguages.apply(app, language)
        _language.value = language
    }

    override suspend fun backupSize(): Long = withContext(Dispatchers.IO) {
        graph.backups.totalSize(graph.games.selectedServer())
    }

    override suspend fun clearBackups(): Long = withContext(Dispatchers.IO) {
        val server = graph.games.selectedServer()
        val referenced = graph.engine.appliedState(server).bundles.values.map { it.originalMd5 }.toSet()
        val freed = graph.backups.prune(server, referenced, 0)
        graph.log.info(app.getString(R.string.log_backups_cleared, formatBytes(freed)))
        freed
    }

    override suspend fun libraryBackupSize(): Long = withContext(Dispatchers.IO) { graph.upgrade.size() }

    override fun restoreLibrary() = graph.operations.restoreLibrary()

    override suspend fun deleteLibraryBackup() = withContext(Dispatchers.IO) {
        val size = graph.upgrade.size()
        graph.upgrade.delete()
        graph.log.info(app.getString(R.string.log_library_backup_deleted, formatBytes(size)))
    }

    override suspend fun refreshCatalog(): Result<Int> = runCatching {
        graph.deviceCatalog.sync(graph.games.session())
    }.onSuccess {
        graph.settings.setCatalogUpdated(System.currentTimeMillis())
        graph.log.info(app.getString(R.string.log_catalog_updated, it))
    }.onFailure { graph.log.error(app.getString(R.string.log_catalog_failed), it) }

    override suspend fun checkAppUpdate(): Result<AppRelease?> = graph.appUpdates.check(force = true)
        .onFailure { graph.log.warn(app.getString(R.string.log_app_update_failed, it.message.orEmpty())) }

    override fun clearLogs() {
        scope.launch(Dispatchers.IO) {
            runCatching { graph.log.clear() }.onFailure { notifyLogError(it) }
        }
    }

    override fun setLogDays(days: Int) {
        scope.launch { runCatching { graph.settings.setLogDays(days) }.onFailure { notifyLogError(it) } }
    }

    override fun copyText(text: String) {
        val clip = android.content.ClipData.newPlainText("AMR", text)
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        app.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(app, R.string.logs_copied, android.widget.Toast.LENGTH_SHORT).show()
    }

    private var pendingExport: LogFilter? = null
    override fun exportLogs(filter: LogFilter) {
        val activity = host ?: return
        pendingExport = filter
        runCatching { activity.pickLogDestination() }.onFailure {
            pendingExport = null
            notifyLogError(it)
        }
    }

    fun onLogDestination(uri: Uri?) {
        val filter = pendingExport ?: return
        pendingExport = null
        if (uri == null) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val stream = app.contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("No output stream")
                stream.bufferedWriter().use { graph.log.export(filter, it) }
            }.onSuccess {
                withContext(Dispatchers.Main) { android.widget.Toast.makeText(app, R.string.logs_saved, android.widget.Toast.LENGTH_SHORT).show() }
            }.onFailure { notifyLogError(it) }
        }
    }

    private fun notifyLogError(error: Throwable) {
        scope.launch(Dispatchers.Main) {
            android.widget.Toast.makeText(app, app.getString(R.string.logs_failed, error.message.orEmpty()), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun openUrl(url: String) {
        runCatching {
            app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { graph.log.warn(url) }
    }

    override fun openNotificationSettings() {
        runCatching {
            app.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    override fun requestNotifications() {
        host?.requestNotifications()
    }
}
