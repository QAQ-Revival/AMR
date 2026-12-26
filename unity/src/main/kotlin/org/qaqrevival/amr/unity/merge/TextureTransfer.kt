package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.ark.LogicalPath
import org.qaqrevival.amr.unity.assets.*
import org.qaqrevival.amr.unity.bundle.StreamRange
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.serialized.*
import org.qaqrevival.amr.unity.spine.SpineAtlas

/** The Android host supplies ETC/ASTC decoding through GLES. Tests need no device. */
class TextureCodec(
    val stock: StockTextures? = null,
    val stockPng: ((String, String, LooseArtwork.Pixels) -> Boolean)? = null,
    val decode: (TextureData) -> IntArray? = Textures::decodeSoftware,
) {
    internal fun pixels(texture: TextureData): IntArray? {
        if (texture.width !in 1..8192 || texture.height !in 1..8192 ||
            texture.width.toLong() * texture.height > TextureQuality.MAX_PIXELS) return null
        return decode(texture)?.takeIf { it.size == texture.width * texture.height }
    }
}

internal fun Int.isDesktopBlock() = this == 10 || this == 12 || this in 24..29

/** A transferable page, including its explicit red-channel coverage texture if any. */
internal class Page(
    val pair: TexturePair, val spine: SpineEntry?, val fixed: Boolean, val primary: Boolean,
    internal val atlas: Lazy<SpineAtlas?>? = null, private val pageIndex: Int = 0,
) {
    val id = pair.color.pathId
    val mask = pair.alpha?.pathId
    val ids = setOfNotNull(id, mask)

    fun qualityFactor(tex: TextureData, shared: Set<Long>): Int {
        if (!primary || mask in shared || tex.format in listOf(1, 9, 26, 27, 63) || tex.format in 66..71) return 0
        return TextureQuality.scale(tex.width, tex.height, 2048, fixed)
    }

    /** The exact same pixel path is used for preview and for writing the game file. */
    fun enhance(input: Surface, factor: Int, original: BundleContents? = null, codec: TextureCodec? = null): Surface {
        if (spine == null) return input.enhance(factor)
        val out = AtlasReconstruction.enhance(input.data, input.w, input.h, factor, input.pma, atlas?.value, pageIndex)
        val result = Surface(input.w * factor, input.h * factor, out, input.pma)
        val layout = atlas?.value
        if (original != null && codec != null && layout != null && factor == 2) {
            AtlasReference.restore(input, result, layout, spine, original, codec)
        }
        return result
    }

    fun pixels(read: (Long) -> TextureData?, codec: TextureCodec): Surface? {
        val color = read(id) ?: return null
        val rgb = codec.pixels(color) ?: return null
        if (mask != null) {
            val a = read(mask) ?: return null
            if (a.width.toLong() * color.height != a.height.toLong() * color.width) return null
            val alpha = codec.pixels(a) ?: return null
            Textures.applyAlphaInPlace(rgb, alpha, color.width, color.height, a.width, a.height)
        }
        return Surface(color.width, color.height, rgb, pair.premultiplied && TextureQuality.looksPremultiplied(rgb))
    }
}

class Surface(val w: Int, val h: Int, val data: IntArray, val pma: Boolean) {
    fun enhance(factor: Int) = Surface(w * factor, h * factor, TextureQuality.enhance(data, w, h, factor, pma), pma)

    /** Unity mip 0 is bottom-up. A linked mask owns coverage, so leave the colour opaque. */
    fun encode(mask: Boolean, split: Boolean): ByteArray {
        val bytes = ByteArray(data.size * if (mask) 1 else 4)
        var pos = 0
        for (y in h - 1 downTo 0) for (x in 0 until w) {
            val p = data[y * w + x]
            if (!mask) {
                bytes[pos++] = (p ushr 16).toByte()
                bytes[pos++] = (p ushr 8).toByte()
                bytes[pos++] = p.toByte()
            }
            bytes[pos++] = if (split && !mask) -1 else (p ushr 24).toByte()
        }
        return bytes
    }
}

internal class Pages(
    file: SerializedFile, resources: Map<String, ByteArray>, slices: Map<StreamRange, ByteArray> = emptyMap(),
) {
    val contents = BundleContents.read(listOf(file), resources, keepCompanions = true, slices = slices)
    val name = LogicalPath.of(contents.assetBundleName.orEmpty()).lowercase()
    val entries: Map<Long, Page>
    val names = file.objects.filter { it.classId == ClassId.TEXTURE_2D }.associate { it.pathId to ParsedObject(file, it).name }
    val named = names.keys.groupBy { names.getValue(it) }
    val shared: Set<Long>

    init {
        val fixed = mutableSetOf<Long>()
        val atlas = file.objects.any { it.classId == ClassId.SPRITE_ATLAS }
        for (obj in file.objects) if (obj.classId == ClassId.SPRITE) {
            val rd = ParsedObject(file, obj).value.map("m_RD")
            rd?.map("texture")?.long("m_PathID")?.let(fixed::add)
        }
        val pages = mutableListOf<Page>()
        for (spine in contents.spines) {
            val bounds = lazy {
                val text = contents.textBytes(spine.atlas)?.decodeToString()
                if (text == null) null else runCatching { SpineAtlas.parse(text) }.getOrNull()
            }
            for ((index, pair) in spine.pages.withIndex()) {
                if (pair != null) pages += Page(pair, spine, atlas || pair.color.pathId in fixed, true, bounds, index)
            }
        }
        fun add(image: ImageEntry) {
            pages += Page(image.texture, null, atlas || image.texture.color.pathId in fixed, image.primary)
        }
        contents.images.forEach(::add)
        for (set in contents.faces) {
            add(set.body)
            set.faces.forEach { add(it.image) }
        }
        val grouped = pages.groupBy { it.id }
        entries = grouped.mapNotNull { (id, uses) ->
            val page = uses.distinctBy { it.pair }.singleOrNull() ?: return@mapNotNull null
            if (page.pair.fallbackAlpha) return@mapNotNull null
            id to page
        }.toMap()
        shared = pages.filter { it.mask != null }.groupBy { it.mask!! }.filterValues { uses ->
            uses.distinctBy { it.id }.size > 1
        }.keys
    }

    fun read(id: Long): TextureData? = contents.texture(ObjectRef(0, id))
}

/** Texture-only transfer never imports a foreign material, script, shader or dependency.
 * Report source IDs for saved selections, and target IDs for ownership/conflicts. */
internal class TextureTransfer(
    private val base: SerializedFile, baseResources: Map<String, ByteArray>,
    private val mod: SerializedFile, modResources: Map<String, ByteArray>,
    private val codec: TextureCodec,
) {
    private val dst = Pages(base, baseResources)
    private val src = Pages(mod, modResources)
    private val sourceParts by lazy { BundleParts.read(mod)?.objects.orEmpty() }
    private val targetParts by lazy { BundleParts.read(base)?.objects.orEmpty() }

    private fun match(page: Page): Page? {
        val name = src.names[page.id]?.takeIf { it.isNotBlank() } ?: return null
        val target = if (dst.names[page.id] == name) page.id else {
            if (src.named[name]?.size != 1) return null
            dst.named[name]?.singleOrNull() ?: return null
        }
        return dst.entries[target]
    }

    private fun compatible(page: Page, target: Page): Boolean {
        val s = page.spine ?: return target.spine == null
        val d = target.spine ?: return false
        fun same(a: ObjectRef, b: ObjectRef): Boolean {
            val left = src.contents.textBytes(a) ?: return false
            val right = dst.contents.textBytes(b) ?: return false
            return left.contentEquals(right)
        }
        return s.name == d.name && page.pair.premultiplied == target.pair.premultiplied &&
            same(s.skel, d.skel) && same(s.atlas, d.atlas)
    }

    fun transfer(
        wanted: Set<Long>?, parts: Set<String>?,
        write: ((Page, Surface) -> Unit)?,
    ): Set<Long> {
        if (src.name.isBlank() || src.name != dst.name || src.names.isEmpty()) {
            throw UnityFormatException("PC texture bundle has no matching Android asset bundle")
        }
        val changed = linkedSetOf<Long>()
        val claimed = hashSetOf<Long>()
        val selected = hashSetOf<String>()
        if (wanted != null && !src.names.keys.containsAll(wanted)) throw UnityFormatException("Missing selected texture")
        val known = codec.stock.takeUnless { mod.targetPlatform == 13 }
        // Never discard a changed, unresolved texture just because a different page matched.
        val pending = src.names.keys.filterTo(mutableSetOf()) { id ->
            (wanted == null || id in wanted) && (known == null || src.read(id)?.let { known.contains(src.name, it) } != true)
        }
        for (page in src.entries.values) {
            if (page.ids.none { it in pending }) continue
            val keys = parts?.filter { key -> sourceParts[key]?.any { it in page.ids } == true }
            if (keys != null && keys.isEmpty()) continue
            val target = match(page) ?: continue
            if (page.mask in src.shared || target.mask in dst.shared) continue
            val surface = page.pixels(src::read, codec) ?: continue
            val baseTexture = dst.read(target.id) ?: continue
            if (baseTexture.width.toLong() * surface.h != baseTexture.height.toLong() * surface.w) continue
            if (wanted == null && surface.w == baseTexture.width && surface.h == baseTexture.height && page.ids.none { id ->
                    id in pending && known != null && src.read(id)?.let { known.covers(src.name, it) } == true
                }) {
                val original = target.pixels(dst::read, codec)
                if (original != null && original.pma == surface.pma &&
                    TextureQuality.equivalent(surface.data, surface.w, surface.h, original.data, original.w, original.h)) {
                    pending.removeAll(page.ids)
                    continue
                }
            }
            if ((target.fixed && (baseTexture.width != surface.w || baseTexture.height != surface.h)) ||
                !compatible(page, target) || target.ids.any { it in claimed }) continue
            if (keys != null) {
                if (keys.any { key -> targetParts[key]?.containsAll(target.ids) != true } ||
                    targetParts.any { (key, ids) -> key !in parts && ids.any { it in target.ids } } ||
                    sourceParts.any { (key, ids) -> key !in parts && ids.any { it in page.ids } }) {
                    throw UnityFormatException("Shared or relocated PC texture ${page.id}")
                }
                selected += keys
            }
            claimed += target.ids
            pending.removeAll(page.ids)
            changed += page.ids
            write?.invoke(target, surface)
        }
        // An update can move an effect texture into a bundle operators share. The pages of a part's
        // models and its pictures have to be there; of the rest the game's own are used.
        if (changed.isNotEmpty()) pending.removeAll { id ->
            src.names[id] !in dst.named && src.entries.values.any { !it.primary && id in it.ids }
        }
        if (changed.isEmpty() && pending.isEmpty() && parts == null && src.contents.spines.any { spine ->
                dst.contents.spines.none { other ->
                    spine.name == other.name &&
                        src.contents.textBytes(spine.skel)?.contentEquals(dst.contents.textBytes(other.skel)) == true &&
                        src.contents.textBytes(spine.atlas)?.contentEquals(dst.contents.textBytes(other.atlas)) == true
                }
            }) throw UnityFormatException("PC skeleton or atlas differs without a transferable texture")
        if (parts != null && (parts.isEmpty() || !selected.containsAll(parts)) ||
            pending.any { id -> parts == null || parts.any { key -> id in sourceParts[key].orEmpty() } }) {
            throw UnityFormatException("Unmatched PC texture, unsupported format or incompatible atlas: ${pending.take(3)}")
        }
        return changed
    }
}
