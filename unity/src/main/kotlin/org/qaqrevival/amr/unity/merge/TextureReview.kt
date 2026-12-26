package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.assets.SpineEntry
import org.qaqrevival.amr.unity.assets.TextureData
import org.qaqrevival.amr.unity.assets.TextureFormat
import org.qaqrevival.amr.unity.merge.PartDifferences.Side
import kotlin.math.abs
import kotlin.math.roundToInt

/** One open comparison, with pixels decoded for the currently visible page only.
 * With no right bundle, run the game enhancement on an independent copy. */
class TextureReview(
    val source: BundleContents, val other: BundleContents?, key: String?,
    preferred: Set<Long> = emptySet(), private val original: BundleContents? = null,
    private val previewPage: ((TextureData, Int) -> Surface?)? = null,
) {
    private val story = key?.substringBefore(':') == BundleParts.STORY
    private val left = Side(source.files.single(), source, key)
    private val right = other?.let { Side(it.files.single(), it, key) }

    class Option internal constructor(
        val name: String, internal val first: Page, internal val second: Page?, val spine: SpineEntry?,
        val layoutChanged: Boolean,
    ) {
        val role get() = first.spine?.role
        val originalSpine get() = first.spine
        val incomingSpine get() = second?.spine
    }
    class Pairing(val before: Surface, val after: Surface, val factor: Int, val sampled: Boolean = false)

    val options: List<Option> = buildList {
        if (right != null && (left.pages.name.isBlank() || left.pages.name != right.pages.name)) return@buildList
        val changedRigs = HashMap<Pair<SpineEntry, SpineEntry>, Boolean>()
        for ((id, page) in left.colors) {
            if (!page.primary && key == null || page.mask in left.pages.shared) continue
            val name = left.pages.names[id] ?: continue
            val peer = right?.colors?.get(id)
            if (right != null && (peer == null || peer.mask in right.pages.shared || right.pages.names[id] != name ||
                    page.spine?.role != peer.spine?.role)) continue
            val spine = page.spine
            val changed = if (spine != null && peer != null) {
                val otherSpine = peer.spine!!
                changedRigs.getOrPut(spine to otherSpine) {
                    source.textBytes(spine.skel)?.contentEquals(other!!.textBytes(otherSpine.skel)) != true ||
                        source.textBytes(spine.atlas)?.contentEquals(other.textBytes(otherSpine.atlas)) != true
                }
            } else false
            val model = spine?.takeIf { !changed && it.pages.size == 1 }
            add(Option(name, page, peer, model, changed))
        }
    }.sortedWith(compareByDescending<Option> { option ->
        option.first.ids.any { it in preferred } || option.second?.ids?.any { it in preferred } == true
    }.thenBy { it.first.spine?.role?.ordinal ?: -1 }.thenBy { it.name })

    /** A primary match with different companions is offered, never discarded.
     * A changed rig or a different battle view remains a separate version. */
    fun importMatch(codec: TextureCodec, edits: Set<Long>?, peerEdits: Set<Long>?, check: () -> Unit): ImportMatch {
        val peer = right ?: return ImportMatch.DISTINCT
        if (options.isEmpty() || left.colors.keys != peer.colors.keys || options.size != left.colors.size) return ImportMatch.DISTINCT
        val textureIds = left.colors.values.flatMap { it.ids }.toSet()
        var exact = !left.incomplete() && !peer.incomplete() && edits != null && peerEdits != null && edits == peerEdits && textureIds.containsAll(edits)
        var primary = false
        for ((index, option) in options.withIndex()) {
            check()
            val match = matchPage(index, codec, check) ?: return ImportMatch.DISTINCT
            if (match != ImportMatch.EXACT) exact = false
            val main = story || option.first.primary && option.role != org.qaqrevival.amr.unity.assets.SpineRole.PORTRAIT
            if (main) {
                primary = true
                if (match == ImportMatch.DISTINCT) return ImportMatch.DISTINCT
            }
        }
        return when {
            exact -> ImportMatch.EXACT
            primary -> ImportMatch.SIMILAR
            else -> ImportMatch.DISTINCT
        }
    }

    /** Release both surfaces before decoding the next page of a multi-page animation. */
    private fun matchPage(index: Int, codec: TextureCodec, check: () -> Unit): ImportMatch? {
        val option = options[index]
        val pair = load(index, codec, check) ?: return null
        if (option.layoutChanged && VisualMatch.repacked(pair.before, pair.after,
                option.first.atlas?.value, option.second?.atlas?.value)) return ImportMatch.SIMILAR
        val match = VisualMatch.compare(pair.before, pair.after, check)
        return if (match == ImportMatch.EXACT && (option.layoutChanged || pair.sampled)) ImportMatch.SIMILAR else match
    }

    /** A bounded preview can invite a decision on a very large compressed
     * page. It must never be used as proof of equality. */
    fun preview(index: Int): Pairing? = options.getOrNull(index)?.let { sampled(it, right) }

    private fun sampled(option: Option, peer: Side?): Pairing? {
        val preview = previewPage ?: return null
        // The pair, one mask, and the decoder's readback can coexist. Choose
        // one grid for the whole comparison, including both coverage maps.
        val heap = Runtime.getRuntime()
        val room = heap.maxMemory() - heap.totalMemory() + heap.freeMemory() - (12L shl 20)
        val limit = when {
            room >= 1536L * 1536 * 16 -> 1536
            room >= 768L * 768 * 16 -> 768
            room >= 384L * 384 * 16 -> 384
            else -> return null
        }
        fun decode(page: Page, side: Side): Surface? {
            val colour = side.pages.read(page.id) ?: return null
            val sample = sampleRgba(colour, limit) ?: preview(colour, limit) ?: return null
            if (page.mask != null) {
                val mask = side.pages.read(page.mask) ?: return null
                val alpha = sampleRgba(mask, limit) ?: preview(mask, limit) ?: return null
                org.qaqrevival.amr.unity.assets.Textures.applyAlphaInPlace(sample.data, alpha.data, sample.w, sample.h, alpha.w, alpha.h)
            }
            val pma = page.pair.premultiplied && org.qaqrevival.amr.unity.assets.TextureQuality.looksPremultiplied(sample.data)
            return Surface(sample.w, sample.h, sample.data, pma)
        }
        val a = decode(option.first, left) ?: return null
        // A single source has no precomputed HD counterpart. Show and identify
        // the original alone rather than inventing an enhancement of a thumbnail.
        val b = if (peer == null) a else decode(option.second ?: return null, peer) ?: return null
        return Pairing(a, b, 0, sampled = true)
    }

    fun sourceSizes(index: Int): Pair<Pair<Int,Int>, Pair<Int,Int>> {
        val item = options[index]
        val first = left.dimensions(item.first.id)
        return first to (right?.dimensions(item.second!!.id) ?: first)
    }

    fun load(index: Int, codec: TextureCodec, check: () -> Unit = {}): Pairing? {
        val item = options.getOrNull(index) ?: return null
        val page = item.first
        fun cost(s: Side, p: Page) = p.ids.maxOf { id -> s.dimensions(id).let { it.first.toLong() * it.second } }
        val cells = maxOf(cost(left, page), if (right == null) 0L else cost(right, item.second!!))
        val heap = Runtime.getRuntime()
        if (cells in 1..16_777_216L && cells * 24 + 24L * 1024 * 1024 <= heap.maxMemory() - heap.totalMemory() + heap.freeMemory()) {
            full(item, codec, check)?.let { return it }
        }
        return sampled(item, right)
    }

    private fun full(item: Option, codec: TextureCodec, check: () -> Unit): Pairing? {
        val page = item.first
        check()
        val a = page.pixels(left.pages::read, codec) ?: return null
        check()
        if (right != null) {
            val b = item.second!!.pixels(right.pages::read, codec) ?: return null
            return Pairing(a, b, 0)
        }
        val factor = page.qualityFactor(left.pages.read(page.id) ?: return null, left.pages.shared)
        return Pairing(a, if (factor == 0) a else page.enhance(a, factor, original, codec), factor)
    }
}

/** Average straight RGBA directly from Unity rows, without a full-size IntArray.
 * This is for bounded comparison previews only, never the patch or its identity. */
fun sampleRgba(texture: TextureData, limit: Int = 1536): Surface? {
    val w = texture.width
    val h = texture.height
    if (limit <= 0 || texture.format != TextureFormat.RGBA32 || w !in 1..8192 || h !in 1..8192 ||
        w.toLong()*h*4 > texture.region.size || maxOf(w,h) <= limit) return null
    val step = (maxOf(w,h) + limit-1)/limit
    val width = (w/step).coerceAtLeast(1)
    val height = (h/step).coerceAtLeast(1)
    val payload = texture.region
    val data = payload.bytes
    val out = IntArray(width*height)
    for (y in 0 until height) for (x in 0 until width) {
        var r = 0L; var g = 0L; var b = 0L; var a = 0L
        val x0 = x*w/width
        val x1 = (x+1)*w/width
        val y0 = y*h/height
        val y1 = (y+1)*h/height
        for (row in y0 until y1) {
            var i = payload.offset + ((h-1-row)*w+x0)*4
            for (col in x0 until x1) {
                r += data[i++].toInt() and 255
                g += data[i++].toInt() and 255
                b += data[i++].toInt() and 255
                a += data[i++].toInt() and 255
            }
        }
        val count = (x1-x0)*(y1-y0)
        out[y*width+x] = (((a/count) shl 24) or ((r/count) shl 16) or ((g/count) shl 8) or (b/count)).toInt()
    }
    return Surface(width,height,out,false)
}

/** Interpolate the smaller image in premultiplied space. A two-fold enlargement
 * should highlight detail beyond ordinary bilinear scaling, not the change of grid.
 * Pool by maximum to retain even isolated edits when the overlay is downsampled. */
class DifferenceMask private constructor(
    val w: Int, val h: Int, private val values: ByteArray, val peak: Int, val changed: Int,
    val x: Float, val y: Float,
) {
    /** Same red-to-yellow scale as the desktop comparison shader. Rebuild a
     * 256-entry palette on sensitivity changes, not the original comparison. */
    fun overlay(threshold: Int, gain: Int = 1, check: () -> Unit = {}): IntArray {
        fun smooth(x: Float): Float {
            val t = x.coerceIn(0f, 1f)
            return t*t*(3f-2f*t)
        }
        val palette = IntArray(256) { d ->
            if (d <= threshold) 0 else {
                val value = (d - .5f) * gain / 255f
                val strength = smooth((value-.36f)/.64f)
                val alpha = (255*smooth(value/.4f)).roundToInt().coerceAtLeast(1)
                val green = (31 + 199*strength).roundToInt()
                val blue = (79 - 10*strength).roundToInt()
                (alpha shl 24) or 0xff0000 or (green shl 8) or blue
            }
        }
        return IntArray(values.size) { i ->
            if (i and 0xffff == 0) check()
            palette[values[i].toInt() and 255]
        }
    }

    companion object {
        fun between(a: Surface, b: Surface, check: () -> Unit = {}): DifferenceMask? {
            if (a.data.size < b.data.size) return between(b, a, check)
            if (abs(a.w.toLong() * b.h - b.w.toLong() * a.h) > maxOf(a.w, b.w)) return null
            val stride = (maxOf(a.w, a.h) + 2047) / 2048
            val width = (a.w + stride - 1) / stride
            val height = (a.h + stride - 1) / stride
            val mask = ByteArray(width * height)
            val resize = a.w != b.w || a.h != b.h
            fun coords(n: Int, src: Int) = IntArray(n) {
                (((it * 2L + 1) * src * 128 / n).toInt() - 128).coerceIn(0, (src - 1) * 256)
            }
            val xs = coords(a.w, b.w)
            val ys = coords(a.h, b.h)
            var peak = 0
            var changed = 0
            var at = 0
            for (y in 0 until a.h) {
                if (y and 31 == 0) check()
                val y0 = ys[y] ushr 8
                val y1 = minOf(y0 + 1, b.h - 1)
                val fy = ys[y] and 255
                for (x in 0 until a.w) {
                    val i = y * a.w + x
                    val p = a.data[i]
                    if (!resize && p == b.data[i] && a.pma == b.pma) continue
                    val x0 = xs[x] ushr 8
                    val x1 = minOf(x0 + 1, b.w - 1)
                    val fx = xs[x] and 255
                    var delta = 0
                    for (c in 0..3) {
                        val shift = c * 8
                        val u = if (!resize) channel(b.data[i], shift, b.pma) else {
                            val top = channel(b.data[y0*b.w+x0], shift, b.pma) * (256-fx) + channel(b.data[y0*b.w+x1], shift, b.pma) * fx
                            val bottom = channel(b.data[y1*b.w+x0], shift, b.pma) * (256-fx) + channel(b.data[y1*b.w+x1], shift, b.pma) * fx
                            (top * (256-fy) + bottom * fy + 32768) ushr 16
                        }
                        delta = maxOf(delta, abs(channel(p, shift, a.pma) - u))
                    }
                    if (delta == 0) continue
                    changed++
                    if (delta > peak) { peak = delta; at = i }
                    val cell = y / stride * width + x / stride
                    if (delta > (mask[cell].toInt() and 255)) mask[cell] = delta.toByte()
                }
            }
            return DifferenceMask(width, height, mask, peak, changed, (at % a.w + 0.5f) / a.w, (at / a.w + 0.5f) / a.h)
        }

        private fun channel(pixel: Int, shift: Int, pma: Boolean): Int {
            val n = pixel ushr shift and 255
            return if (pma || shift == 24) n else (n * (pixel ushr 24) + 127) / 255
        }
    }
}
