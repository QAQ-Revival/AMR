package org.qaqrevival.amr.viewer

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import java.lang.ref.WeakReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.qaqrevival.amr.unity.merge.AtlasReference
import org.qaqrevival.amr.unity.merge.TextureCodec
import org.qaqrevival.amr.unity.merge.Surface
import org.qaqrevival.amr.unity.assets.AudioEntry
import org.qaqrevival.amr.unity.assets.AtlasReconstruction
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.assets.FaceSet
import org.qaqrevival.amr.unity.assets.ImageEntry
import org.qaqrevival.amr.unity.assets.SpineEntry
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.assets.TextureData
import org.qaqrevival.amr.unity.assets.TexturePair
import org.qaqrevival.amr.unity.assets.TextureQuality
import org.qaqrevival.amr.unity.assets.Textures
import org.qaqrevival.amr.unity.audio.AudioDecoder
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.spine.SkeletonBinary
import org.qaqrevival.amr.unity.spine.SkeletonData
import org.qaqrevival.amr.unity.spine.SkeletonJson
import org.qaqrevival.amr.unity.spine.SpineAnimator
import org.qaqrevival.amr.unity.spine.SpineAtlas
import org.qaqrevival.amr.unity.spine.SpineMesh

/** A skeleton ready to play: its data and one picture per atlas page (null where one is missing). */
class LoadedSpine(
    val entry: SpineEntry,
    val data: SkeletonData,
    val pages: List<ImageBitmap?>,
) {
    val widths = IntArray(pages.size) { pages[it]?.width ?: 0 }
    val heights = IntArray(pages.size) { pages[it]?.height ?: 0 }
    // Reopening a model starts a new animation, but the framing of its initial pose is fixed.
    private val sampled = lazy { SpineMesh.bounds(data, null, startAnimation(this)) }
    internal val initialBounds: FloatArray? get() = entry.view ?: if (sampled.isInitialized()) sampled.value else null
    internal fun measureBounds(): FloatArray = entry.view ?: sampled.value
}

/** A sound as the list shows it: one clip, or a piece of music made of an intro and a loop. */
class SoundItem(val key: String, val name: String, val seconds: Float, val parts: List<AudioEntry>, val loops: Boolean)

/**
 * One opened bundle. Everything is read from the bundle bytes when it is asked for; nothing is
 * written to storage.
 */
class BundleViewer private constructor(
    val file: ViewerFile, val contents: BundleContents, private val media: ViewerMedia,
    private val excluded: Set<Long>?,
) {
    private fun enhance(pair: TexturePair) = excluded != null && pair.color.pathId !in excluded && pair.alpha?.pathId !in excluded

    /** Sounds, with `…_intro` and `…_loop` pairs joined into one piece. */
    val sounds: List<SoundItem> by lazy {
        val byName = contents.sounds.associateBy { it.name.lowercase() }
        val joined = HashSet<AudioEntry>()
        val items = ArrayList<SoundItem>()
        for (sound in contents.sounds) {
            val name = sound.name.lowercase()
            if (!name.endsWith("_intro")) continue
            val loop = byName[name.removeSuffix("_intro") + "_loop"] ?: continue
            joined += sound
            joined += loop
            items += SoundItem(sound.name, sound.name.dropLast(6), sound.seconds + loop.seconds, listOf(sound, loop), true)
        }
        for (sound in contents.sounds) {
            if (sound in joined) continue
            items += SoundItem(sound.name, sound.name, sound.seconds, listOf(sound), sound.name.lowercase().endsWith("_loop"))
        }
        items.sortedBy { it.name.lowercase() }
    }

    // Reuse a recent page across a swipe or two cards asking for the same part.
    // The bundle cache must not pin decoded bitmaps, which can be larger than the whole pack.
    private val images = HashMap<Pair<ImageEntry, Int>, WeakReference<ImageBitmap>>()
    private val models = HashMap<SpineEntry, WeakReference<LoadedSpine>>()
    @Volatile private var reference: WeakReference<BundleContents>? = null

    @Synchronized internal fun cachedImage(entry: ImageEntry, maxSide: Int) = images[entry to maxSide]?.get()
    @Synchronized internal fun cachedSpine(entry: SpineEntry) = models[entry]?.get()

    suspend fun loadImage(entry: ImageEntry, maxSide: Int = 4096): ImageBitmap? = withContext(Dispatchers.Default) {
        decodeLock.withLock {
            cachedImage(entry, maxSide) ?: ViewerDecode.image(contents, entry, maxSide, media, enhance = enhance(entry.texture))
                ?.also { synchronized(this@BundleViewer) { images[entry to maxSide] = WeakReference(it) } }
        }
    }

    suspend fun loadSpine(entry: SpineEntry): Result<LoadedSpine> = withContext(Dispatchers.Default) {
        decodeLock.withLock {
            cachedSpine(entry)?.let { return@withLock Result.success(it) }
            val hd = entry.pages.all { it == null || enhance(it) }
            // Only the 2x path uses a reference. A large, already dense page can
            // skip fetching and unpacking the original game bundle altogether.
            val color = if (hd && file.original != null && AtlasReference.eligible(entry))
                entry.pages.single()?.let { contents.texture(it.color) } else null
            val needsReference = color != null && TextureQuality.scale(color.width, color.height, ViewerDecode.SPINE_PAGE_SIDE) == 2
            val original = if (needsReference) originalAtlas() else null
            currentCoroutineContext().ensureActive()
            runCatching { ViewerDecode.spine(contents, entry, media, enhance = hd, original = original, firstPage = color) }
                .onSuccess { model ->
                    // A temporarily unavailable original can be retried on the next visit.
                    if ((!needsReference || original != null) && model.pages.none { it == null }) {
                        synchronized(this@BundleViewer) { models[entry] = WeakReference(model) }
                    }
                }
        }
    }

    suspend fun originalAtlas(): BundleContents? {
        val read = file.original ?: return null
        reference?.get()?.let { return it }
        if (contents.spines.none(AtlasReference::eligible)) return null
        return try {
            val bytes = read() ?: return null
            withContext(Dispatchers.Default) { BundleContents.preview(bytes) }
                .also { reference = WeakReference(it) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            null // This optional reference must not prevent the model from opening.
        } catch (_: Exception) {
            null // Offline viewing and absent backups still use normal reconstruction.
        }
    }

    /** Decodes the clips of [item]; null when a clip's codec is not handled. */
    suspend fun decode(item: SoundItem): List<AudioDecoder.Decoded>? = withContext(Dispatchers.Default) {
        item.parts.map { part ->
            val data = contents.audioData(part.ref) ?: return@withContext null
            media.audio.decode(data) ?: return@withContext null
        }
    }

    companion object {
        // A lazy list can compose several large versions on the same frame.
        private val decodeLock = Mutex()

        suspend fun open(file: ViewerFile, media: ViewerMedia, exclusions: Set<String>? = null): BundleViewer = withContext(Dispatchers.Default) {
            val content = decodeLock.withLock {
                val local = file.local?.let { source -> withContext(Dispatchers.IO) { source() } }
                when {
                    file.textureOnly -> BundleContents.readTexturePatch(local ?: BundleFile.read(file.read()), file.changed)
                    local != null -> BundleContents.read(local, consume = true)
                    !file.hasVisualPreview -> BundleContents.read(BundleFile.read(file.read()), consume = true)
                    else -> BundleContents.preview(file.read())
                }
            }
            val linked = if (file.effects != null && content.isEmpty) file.effects.invoke(content.effectTargets()) else null
            val contents = when {
                linked != null -> linked
                file.original != null && file.changed.isNotEmpty() && !file.textureOnly -> content.changedEntries(file.changed)
                else -> content
            }
            BundleViewer(file, contents, media, exclusions?.let { contents.excludedTextureIds(it) })
        }
    }
}

/** Decoding shared by the viewer and the pictures saved at import; blocking, call it off the main thread. */
object ViewerDecode {
    /** Atlas pages are drawn from, so they keep their full size up to this. */
    internal const val SPINE_PAGE_SIDE = 4096

    fun image(contents: BundleContents, entry: ImageEntry, maxSide: Int, media: ViewerMedia, enhance: Boolean = false): ImageBitmap? =
        pixels(contents, entry.texture, maxSide, entry.crop, media, enhance)?.let(media::image)

    fun spine(contents: BundleContents, entry: SpineEntry, media: ViewerMedia, enhance: Boolean = false,
              singlePage: ImageBitmap? = null, original: BundleContents? = null, pageSide: Int = SPINE_PAGE_SIDE,
              firstPage: TextureData? = null): LoadedSpine {
        val atlasText = contents.textBytes(entry.atlas)?.toString(Charsets.UTF_8) ?: error("No atlas")
        val atlas = SpineAtlas.parse(atlasText)
        val skel = contents.textBytes(entry.skel) ?: error("No skeleton")
        // Most skeletons are binary; some artwork ships the JSON export under the same name.
        val json = skel.firstOrNull { it > ' '.code.toByte() } == '{'.code.toByte()
        val data = if (json) SkeletonJson(atlas).read(skel.toString(Charsets.UTF_8)) else SkeletonBinary(atlas).read(skel)
        val pages = if (singlePage != null) {
            require(atlas.pages.size == 1)
            listOf(singlePage)
        } else atlas.pages.indices.map { i ->
            val pair = entry.pages.getOrNull(i) ?: return@map null
            val texture = firstPage?.takeIf { i == 0 } ?: contents.texture(pair.color) ?: return@map null
            // Above 2048 the quality pass always keeps the original.
            if (pair.alpha == null && maxOf(texture.width, texture.height) in 2049..pageSide) {
                media.atlasPage(texture, pair.premultiplied)?.let { return@map it }
            }
            pixels(contents, pair, pageSide, null, media, enhance, atlas, i, entry, original, texture)?.let(media::image)
        }
        return LoadedSpine(entry, data, pages)
    }

    fun pixels(
        contents: BundleContents, pair: TexturePair, maxSide: Int, crop: IntArray?, media: ViewerMedia,
        enhance: Boolean = false, atlas: SpineAtlas? = null, page: Int = 0,
        spine: SpineEntry? = null, original: BundleContents? = null, texture: TextureData? = null,
    ): Pixels? {
        val heap = Runtime.getRuntime()
        val room = heap.maxMemory() - heap.totalMemory() + heap.freeMemory()
        val cap = when {
            room < (64L shl 20) -> 768
            room < (128L shl 20) -> 1536
            else -> Int.MAX_VALUE
        }
        fun decode(limit: Int): Pixels? = try {
            decodePixels(contents, pair, maxSide, crop, media, enhance, atlas, page, spine, original, limit, texture)
        } catch (_: OutOfMemoryError) {
            null // Unwind the full-resolution attempt before retrying at a smaller size.
        }
        decode(cap)?.let { return it }
        if (cap > 1536 && (maxSide > 1536 || crop != null)) decode(1536)?.let { return it }
        return if (cap > 768 && (maxSide > 768 || crop != null || enhance)) decode(768) else null
    }

    private fun decodePixels(
        contents: BundleContents, pair: TexturePair, maxSide: Int, crop: IntArray?, media: ViewerMedia,
        enhance: Boolean, atlas: SpineAtlas?, page: Int, spine: SpineEntry?, original: BundleContents?, limit: Int, texture: TextureData?,
    ): Pixels? {
        val color = texture ?: contents.texture(pair.color) ?: return null
        val side = minOf(limit, if (crop != null) maxOf(color.width, color.height) else maxSide)
        val pixels = media.decode(color, side) ?: return null
        val argb = pixels.argb
        val mask = pair.alpha?.takeUnless { pair.fallbackAlpha && argb.any { pixel -> pixel ushr 24 != 255 } }
        if (mask != null) {
            val alpha = contents.texture(mask)?.let { media.decode(it, side) } ?: return null
            Textures.applyAlphaInPlace(argb, alpha.argb, pixels.width, pixels.height, alpha.width, alpha.height)
        }
        // Materials do not say reliably whether colours are premultiplied: battle models are,
        // base models and animated artwork mostly are not. The pixels themselves tell.
        val premultiplied = pair.premultiplied && looksPremultiplied(argb)
        fun finish(w: Int, h: Int, data: IntArray): Pixels {
            if (!enhance || limit != Int.MAX_VALUE) return Pixels(w, h, data, premultiplied)
            val factor = TextureQuality.scale(w, h, maxSide)
            if (maxSide < 1024 || factor == 0 || maxOf(color.width, color.height) > side) return Pixels(w, h, data, premultiplied)
            val enhanced = if (atlas != null) AtlasReconstruction.enhance(data, w, h, factor, premultiplied, atlas, page)
                else TextureQuality.enhance(data, w, h, factor, premultiplied)
            if (atlas != null && factor == 2 && spine != null && original != null) {
                val codec = TextureCodec { t -> media.decode(t, maxOf(t.width, t.height))?.argb }
                AtlasReference.restore(Surface(w, h, data, premultiplied),
                    Surface(w*2, h*2, enhanced, premultiplied), atlas, spine, original, codec)
            }
            return Pixels(w * factor, h * factor, enhanced, premultiplied)
        }
        if (crop == null) return finish(pixels.width, pixels.height, argb)
        val sx = pixels.width.toFloat() / color.width
        val sy = pixels.height.toFloat() / color.height
        val x = (crop[0] * sx).toInt().coerceIn(0, pixels.width - 1)
        val y = (crop[1] * sy).toInt().coerceIn(0, pixels.height - 1)
        val w = (crop[2] * sx).toInt().coerceIn(1, pixels.width - x)
        val h = (crop[3] * sy).toInt().coerceIn(1, pixels.height - y)
        val out = IntArray(w * h)
        for (row in 0 until h) System.arraycopy(argb, (y + row) * pixels.width + x, out, row * w, w)
        return finish(w, h, out)
    }

    fun looksPremultiplied(argb: IntArray) = TextureQuality.looksPremultiplied(argb)
}

/** The pictures, skeletons and portraits one part of a bundle is made of. */
class PartContent(val images: List<ImageEntry>, val spines: List<SpineEntry>, val faces: List<FaceSet>) {
    val isEmpty: Boolean get() = images.isEmpty() && spines.isEmpty() && faces.isEmpty()
}

private val ANIMATED_ROLES = setOf(SpineRole.DYNAMIC, SpineRole.ENTRANCE, SpineRole.PORTRAIT)

/** What the part [keys] (named as [org.qaqrevival.amr.unity.merge.BundleParts] names them) show in this bundle. */
fun BundleContents.part(keys: Set<String>): PartContent {
    val pictures = images.filter { image ->
        val id = image.name.lowercase().removePrefix("illust_")
        // A loose patch may contain just the half-body companion of this art slot.
        val companion = id.endsWith('b') && id.dropLast(1).lastOrNull()?.let { it.isDigit() || it == '+' } == true
        image.primary && ("art:$id" in keys || "cg:$id" in keys || companion && "art:${id.dropLast(1)}" in keys)
    }
    val dynamic = keys.any { it.startsWith("dynamic:") }
    val skeletons = spines.filter { spine ->
        val subject = spine.subject.lowercase()
        when (spine.role) {
            SpineRole.BASE -> "base:$subject" in keys
            SpineRole.FRONT, SpineRole.BACK, SpineRole.BATTLE -> "battle:$subject" in keys
            else -> dynamic && spine.role in ANIMATED_ROLES
        }
    }
    val story = keys.any { it.startsWith("story:") }
    // A portrait with one expression has no faces to lay over a body: it is the bundle's picture as it stands.
    val whole = if (story && faces.isEmpty()) images.filter { it.primary }.ifEmpty { images } else emptyList()
    return PartContent(pictures + whole, skeletons, if (story) faces else emptyList())
}

/** A small still of one part: its picture, its portrait's body, or its skeleton's starting pose. */
object PartStill {
    /** Asks for a still of the bundle as a whole rather than of one part: what a list shows a game file by. */
    const val FILE = "file"
    const val THEME_GALLERY = "arts/ui/hometheme/common.ab"
    private val themePath = Regex("""arts/ui/hometheme/(?:\[uc\])?(tm_\w+)\.ab""")

    fun themeId(logical: String): String? = themePath.matchEntire(logical.lowercase())?.groupValues?.get(1)

    // The game puts the wide chooser image and the square emblem in the same
    // bundle under the same name. Never substitute another theme's artwork.
    fun themePictures(images: List<ImageEntry>, id: String): List<ImageEntry> {
        val variants = listOf(id, id + "_all", id + "_form_2")
        return images.filter { it.name.lowercase() in variants }.sortedWith(
            compareBy<ImageEntry> { it.width <= it.height }.thenBy { variants.indexOf(it.name.lowercase()) },
        )
    }

    fun render(contents: BundleContents, key: String, media: ViewerMedia, maxSide: Int): ImageBitmap? {
        if (key.startsWith("theme:")) {
            val pictures = themePictures(contents.images, key.removePrefix("theme:"))
            val icon = pictures.firstOrNull { it.width == it.height } ?: pictures.firstOrNull() ?: return null
            val pixels = ViewerDecode.pixels(contents, icon.texture, maxSide, icon.crop, media) ?: return null
            return media.image(trim(pixels))
        }
        val part = if (key == FILE) PartContent(contents.images.filter { it.primary }, contents.spines, contents.faces) else contents.part(setOf(key))
        // Of a file's pictures the one it is known by: a name card's own, then artwork, then the rest.
        val picture = (if (key == FILE) part.images.maxByOrNull { score(it.name) } else part.images.firstOrNull()) ?: part.faces.firstOrNull()?.body
        if (picture != null) {
            val pixels = ViewerDecode.pixels(contents, picture.texture, maxSide, picture.crop, media) ?: return null
            return media.image(trim(pixels))
        }
        // The artwork before its entrance, the front before the back.
        val entry = part.spines.minByOrNull { it.role.ordinal } ?: return null
        return SpineSnapshot.render(ViewerDecode.spine(contents, entry, media, pageSide = (maxSide * 2).coerceIn(768, 2048)), media, maxSide)
    }

    private fun score(name: String): Int {
        val n = name.lowercase()
        return when {
            n == "bg" -> 4
            n.startsWith("char_") || n.startsWith("illust_") -> 3
            n.startsWith("dyn_") || n.startsWith("avg_") || n.startsWith("bg_") -> 2
            n.startsWith("build_") || n.startsWith("front_") || n.startsWith("back_") -> 0
            else -> 1
        }
    }

    /** Artwork sits in the middle of a mostly empty square; a thumbnail shows only what is drawn. */
    private fun trim(pixels: Pixels): Pixels {
        val w = pixels.width
        val h = pixels.height
        var left = w
        var top = h
        var right = -1
        var bottom = -1
        for (y in 0 until h) for (x in 0 until w) {
            if (pixels.argb[y * w + x] ushr 24 > 24) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < left || (left == 0 && top == 0 && right == w - 1 && bottom == h - 1)) return pixels
        val tw = right - left + 1
        val th = bottom - top + 1
        val out = IntArray(tw * th)
        for (row in 0 until th) System.arraycopy(pixels.argb, (top + row) * w + left, out, row * tw, tw)
        return Pixels(tw, th, out, pixels.premultiplied)
    }
}

/** Models list Default first, while retaining the bundle's order for their other actions. */
fun animationNames(spine: LoadedSpine): List<String> {
    val names = spine.data.animations.map { it.name }
    return when (spine.entry.role) {
        SpineRole.FRONT, SpineRole.BACK, SpineRole.BATTLE, SpineRole.BASE, SpineRole.OTHER -> names.sortedBy { !it.equals("Default", true) }
        else -> names
    }
}

/** Battle models start in Idle and base models in Relax; their Default pose is the fallback. */
fun startAnimation(spine: LoadedSpine): String? {
    val names = spine.data.animations.map { it.name }
    val preferred = when (spine.entry.role) {
        SpineRole.FRONT, SpineRole.BACK, SpineRole.BATTLE, SpineRole.OTHER -> listOf("Idle", "Default")
        SpineRole.BASE -> listOf("Relax", "Default")
        else -> emptyList()
    }
    preferred.firstNotNullOfOrNull { choice -> names.firstOrNull { it.equals(choice, true) } }?.let { return it }
    spine.entry.defaultAnimation?.let { choice -> names.firstOrNull { it.equals(choice, true) } }?.let { return it }
    return listOf("Idle", "Relax", "Default").firstNotNullOfOrNull { choice -> names.firstOrNull { it.equals(choice, true) } } ?: names.firstOrNull()
}

/** A still of a skeleton's starting pose, cropped to what it covers. */
object SpineSnapshot {
    fun render(spine: LoadedSpine, media: ViewerMedia, maxSide: Int): ImageBitmap? {
        val animator = SpineAnimator(spine.data)
        animator.play(startAnimation(spine), loop = true, crossfade = false)
        animator.apply()
        val mesh = SpineMesh()
        mesh.build(animator.skeleton, spine.widths, spine.heights)
        if (mesh.batchCount == 0) return null
        // What the game's camera shows, where the bundle says; parts waiting off screen stay out.
        val view = spine.entry.view
        val minX = if (view != null) maxOf(mesh.minX, view[0]) else mesh.minX
        val minY = if (view != null) maxOf(mesh.minY, view[1]) else mesh.minY
        val maxX = if (view != null) minOf(mesh.maxX, view[2]) else mesh.maxX
        val maxY = if (view != null) minOf(mesh.maxY, view[3]) else mesh.maxY
        val bw = (maxX - minX).coerceAtLeast(1f)
        val bh = (maxY - minY).coerceAtLeast(1f)
        val scale = maxSide / maxOf(bw, bh)
        val image = ImageBitmap((bw * scale).toInt().coerceAtLeast(1), (bh * scale).toInt().coerceAtLeast(1))
        val canvas = Canvas(image)
        canvas.scale(scale, scale)
        canvas.translate(-minX, -minY)
        drawSpine(canvas, mesh, spine.pages, media, Path())
        return image
    }
}

/**
 * Draws the batches of [mesh], each clipped to its polygon where the skeleton clips; [path] is
 * reused from frame to frame.
 */
fun drawSpine(canvas: Canvas, mesh: SpineMesh, pages: List<ImageBitmap?>, media: ViewerMedia, path: Path) {
    var clip = -1
    for (i in 0 until mesh.batchCount) {
        val batch = mesh.batches[i]
        if (batch.clip != clip) {
            if (clip >= 0) canvas.restore()
            clip = batch.clip
            if (clip >= 0) {
                val polygon = mesh.clips[clip]
                val size = mesh.clipSizes[clip]
                path.reset()
                path.moveTo(polygon[0], polygon[1])
                for (k in 2 until size step 2) path.lineTo(polygon[k], polygon[k + 1])
                path.close()
                canvas.save()
                canvas.clipPath(path)
            }
        }
        val page = pages.getOrNull(batch.page) ?: continue
        media.drawMesh(canvas, page, batch)
    }
    if (clip >= 0) canvas.restore()
}
