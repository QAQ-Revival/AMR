package org.qaqrevival.amr

import android.content.ContextWrapper
import android.content.res.Resources
import android.content.res.loader.ResourcesLoader
import android.content.res.loader.ResourcesProvider
import android.os.Debug
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import kotlinx.coroutines.runBlocking
import org.qaqrevival.amr.catalog.CharacterCatalog
import org.qaqrevival.amr.core.ContextTexts
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.core.OperationLog
import org.qaqrevival.amr.engine.*
import org.qaqrevival.amr.game.*
import org.qaqrevival.amr.library.*
import org.qaqrevival.amr.privileged.GameFs
import org.qaqrevival.amr.privileged.RemoteEntry
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.assets.StockTextures
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.TextureCodec
import org.qaqrevival.amr.unity.spine.SpineAnimator
import org.qaqrevival.amr.unity.spine.SpineMesh
import org.qaqrevival.amr.viewer.*
import org.qaqrevival.amr.work.ImportDecision
import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Debug APK entry point for app_process. Inputs are a real archive and its original bundle.
 * All game and library writes go to a new private scratch directory, without Shizuku or root. */
object DynamicImportProbe {
    private var retained: ByteArray? = null
    @JvmStatic fun main(args: Array<String>) {
        try {
            check(Runtime.getRuntime().maxMemory() == 256L shl 20) { "Expected a 256 MiB ART heap" }
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
            val root = File(args[1]).canonicalFile
            val run = File(root, "run-${System.nanoTime()}")
            check(run.mkdir())
            val context = ProbeContext(run, File(args[0]))
            val reserve = args.getOrNull(2)?.toInt() ?: 0
            require(reserve in 0..128)
            if (reserve > 0) retained = ByteArray(reserve shl 20)
            println("reserveMiB=$reserve")
            val meter = Meter()
            runBlocking { exercise(context, root, run, meter) }
            meter.finish()
            println("PASS")
            exitProcess(0)
        } catch (failure: Throwable) {
            failure.printStackTrace()
            exitProcess(1)
        }
    }

    private suspend fun exercise(context: ProbeContext, root: File, run: File, meter: Meter) {
        val server = GameServer.OFFICIAL
        val fs = FixtureFs(run)
        val paths = GamePaths(server, run.absolutePath)
        val indexFile = File(paths.hotUpdateList)
        File(root, "index.json").copyTo(indexFile)
        fun session() = GameSession(server, null, fs, GameIndex.parse(indexFile.readText()), paths)
        val game = session()
        val original = game.index.all.single()
        val logical = original.logical
        val target = File(paths.bundle(original.stored)).canonicalFile
        check(target.toPath().startsWith(run.toPath()))
        File(root, "original.ab").copyTo(target)
        check(fs.md5(target.path) == original.md5)
        val log = OperationLog(File(run, "events.jsonl"))
        val catalog = CharacterCatalog(context)
        catalog.load()
        val library = ModLibrary(File(run, "library"), File(run, "parts.json"))
        library.load()
        library.configure(catalog.operators.value, catalog.resources, game.index)
        val media = AndroidViewerMedia(context)
        val engine = ApplyEngine(library, BackupStore(File(run, "backups")), AppliedStore(File(run, "state")), log,
            codecProvider = {
                val stock = context.assets.open("stock_pc.bin").use { StockTextures(it.readBytes()) }
                TextureCodec(stock) { t -> media.decode(t, maxOf(t.width, t.height))?.argb }
            }, texts = ContextTexts(context))
        val importer = ModImporter(context, library, catalog, engine, log, media)
        val source = File(run, "dynamic.zip")
        File(root, "dynamic.zip").copyTo(source)
        val extract = context.getString(R.string.import_step_extract, source.name)
        val analyze = context.getString(R.string.import_step_analyze, "")
        println("fixture=$logical original=${target.length()} archive=${source.length()} max=${Runtime.getRuntime().maxMemory()}")
        meter.next("stage")
        var extracting = false
        val result = importer.import(listOf(ImportItem(ImportSource.Remote(source.path))), fs, game, null, null,
            Progress { text, _, _ ->
                if (!extracting && text == extract) {
                    extracting = true
                    meter.next("extract")
                } else if (extracting && text.startsWith(analyze.trim()) && meter.label == "extract") meter.next("import")
            }) { request -> request.comparisons.associate { it.id to ImportDecision.BOTH } }
        check(result.failures.isEmpty() && result.locked.isEmpty()) { "Import ${result.failures} ${result.locked.size}" }
        val mod = checkNotNull(library.get(result.usable.single()))
        val info = mod.info
        check(info.file.logical == logical && !info.file.delta.isNullOrEmpty() && info.previews.isNotEmpty())
        println("mod=${library.fileOf(info).length()} edits=${info.file.delta.size} covers=${info.previews.size}")
        meter.next("preview")
        val viewerFile = ViewerFile(mod.id, logical, ContentTypes.DYNAMIC, info.file.size, info.file.delta.toSet(),
            original = { engine.pristineOriginal(game, original) }, local = { library.openPreview(info) }) { error("Expected file-backed viewer") }
        val viewer = BundleViewer.open(viewerFile, media, emptySet())
        val entry = viewer.contents.spines.first { it.role == SpineRole.DYNAMIC }
        val spine = viewer.loadSpine(entry).getOrThrow()
        check(spine.pages.isNotEmpty() && spine.pages.none { it == null }) { "Missing page: ${spine.widths.contentToString()}" }
        val image = checkNotNull(SpineSnapshot.render(spine, media, 1080)).asAndroidBitmap()
        val pixels = IntArray(image.width)
        var visible = 0
        var hash = 1
        for (y in 0 until image.height step 16) {
            image.getPixels(pixels, 0, image.width, 0, y, image.width, 1)
            visible += pixels.count { it ushr 24 > 0 }
            hash = hash * 31 + pixels.contentHashCode()
        }
        check(visible > 0)
        println("preview=${image.width}x${image.height} pages=${spine.widths.contentToString()} visible=$visible hash=$hash")
        image.recycle()
        meter.next("animate")
        val animator = SpineAnimator(spine.data)
        animator.play(startAnimation(spine), loop = true, crossfade = false)
        val mesh = SpineMesh()
        val frame = ImageBitmap(720, 720)
        val canvas = Canvas(frame)
        val path = Path()
        val bounds = entry.view ?: SpineMesh.bounds(spine.data, null, startAnimation(spine))
        val scale = 720f / maxOf(bounds[2] - bounds[0], bounds[3] - bounds[1], 1f)
        canvas.translate(360f, 360f)
        canvas.scale(scale, scale)
        canvas.translate(-(bounds[0] + bounds[2]) / 2, -(bounds[1] + bounds[3]) / 2)
        repeat(60) {
            animator.update(1 / 60f)
            animator.apply()
            mesh.build(animator.skeleton, spine.widths, spine.heights)
            check(mesh.batchCount > 0)
            frame.asAndroidBitmap().eraseColor(0)
            drawSpine(canvas, mesh, spine.pages, media, path)
        }
        frame.asAndroidBitmap().recycle()
        meter.next("choose")
        library.choose(listOf(mod.id))
        meter.next("apply")
        val applied = engine.sync(game, library.chosen())
        check(applied.ok && applied.written.isNotEmpty()) { "Apply ${applied.errors} ${applied.skipped}" }
        check(!engine.check(game, library.chosen()).needsRepair)
        // Switching from an open preview retains the skeleton, atlas and viewer through the write.
        check(spine.pages.first() != null && viewer.contents.spines.isNotEmpty())
        meter.next("verify")
        val record = engine.appliedState(server).bundles.getValue(logical)
        check(record.outputMd5 != original.md5 && fs.md5(target.path) == record.outputMd5)
        check(session().index.resolve(logical)?.md5 == record.outputMd5)
        // An independent read from disk in addition to the production writer's streaming verification.
        check(BundleFile.read(target) { _, flags -> flags and 4 == 0 }.serializedNodes.isNotEmpty())
        println("output=${target.length()} hd=${record.enhancedPages} md5=${record.outputMd5}")
        meter.next("unchanged")
        check(engine.sync(session(), library.chosen()).unchanged == 1)
        meter.next("restore")
        library.choose(emptyList(), listOf(mod.id))
        val restored = engine.restoreAll(session())
        check(restored.ok && restored.restored.isNotEmpty())
        check(fs.md5(target.path) == original.md5 && session().index.resolve(logical)?.md5 == original.md5)
    }

    private class Meter {
        private val runtime = Runtime.getRuntime()
        @Volatile var label = "bootstrap"
        private var start = SystemClock.elapsedRealtimeNanos()
        private var peak = 0L
        private var native = 0L
        private var high = 0L
        private var count = 0
        init {
            thread(isDaemon = true, name = "heap-probe") {
                while (true) {
                    sample()
                    Thread.sleep(2)
                }
            }
        }
        @Synchronized private fun sample() {
            peak = maxOf(peak, runtime.totalMemory() - runtime.freeMemory())
            native = maxOf(native, Debug.getNativeHeapAllocatedSize())
            count++
        }
        @Synchronized fun next(step: String) {
            val end = SystemClock.elapsedRealtimeNanos()
            sample()
            high = maxOf(high, peak)
            println(String.format(Locale.ROOT, "stage=%s ms=%.2f peakMiB=%.2f endMiB=%.2f nativeMiB=%.2f samples=%d",
                label, (end - start) / 1e6, peak / 1048576.0, (runtime.totalMemory() - runtime.freeMemory()) / 1048576.0,
                native / 1048576.0, count))
            label = step
            count = 0
            peak = 0L
            native = 0L
            sample()
            start = SystemClock.elapsedRealtimeNanos()
        }
        fun finish() {
            next("done")
            println("heapPeak=$high gc=${Debug.getRuntimeStat("art.gc.gc-count")} blocking=${Debug.getRuntimeStat("art.gc.blocking-gc-count")}")
        }
    }

    private class ProbeContext(val run: File, apk: File) : ContextWrapper(null) {
        private val resources = Resources.getSystem().let { system ->
            val loader = ResourcesLoader()
            ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY).use {
                loader.addProvider(ResourcesProvider.loadFromApk(it))
            }
            Resources(system.assets, system.displayMetrics, system.configuration).apply { addLoaders(loader) }
        }
        override fun getResources() = resources
        override fun getAssets() = resources.assets
        override fun getFilesDir() = run
        override fun getCacheDir() = File(run, "cache").apply { mkdirs() }
    }

    private class FixtureFs(private val root: File) : GameFs {
        private fun file(path: String) = File(path).canonicalFile.also { require(it.toPath().startsWith(root.toPath())) }
        override fun stat(path: String) = file(path).takeIf { it.exists() }?.let {
            RemoteEntry(it.name, path, it.isDirectory, it.length(), it.lastModified())
        }
        override fun readBytes(path: String) = file(path).readBytes()
        override fun writeBytes(path: String, bytes: ByteArray) = file(path).writeBytes(bytes)
        override fun md5(path: String) = file(path).takeIf { it.isFile }?.let { Hashes.file("MD5", it) }
        override fun delete(path: String, recursive: Boolean) = file(path).delete()
        override fun isRunning(packageName: String) = false
        override fun forceStop(packageName: String) = error("No game in this fixture")
        override fun find(root: String, suffixes: List<String>, maxDepth: Int, limit: Int) = emptyList<RemoteEntry>()
        override fun <T> read(path: String, block: (InputStream) -> T) = file(path).inputStream().use(block)
    }
}
