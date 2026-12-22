package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.assets.*
import org.qaqrevival.amr.unity.spine.AtlasRegion
import org.qaqrevival.amr.unity.spine.SpineAtlas
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Borrow only from a denser, single-page original of the same outfit and view.
 * Coordinates on both sides are relative to the untrimmed attachment. No new
 * attachments, animation tracks or texture bindings are installed. */
object AtlasReference {
    fun eligible(entry: SpineEntry) = entry.pages.size == 1 && when (entry.role) {
        SpineRole.FRONT, SpineRole.BACK, SpineRole.BASE, SpineRole.BATTLE -> true
        else -> false
    }

    fun restore(
        input: Surface, output: Surface, atlas: SpineAtlas, entry: SpineEntry,
        original: BundleContents, codec: TextureCodec,
    ) {
        if (!eligible(entry) || input.w * 2 != output.w || input.h * 2 != output.h) return
        val peer = original.spines.singleOrNull { it.name == entry.name && it.role == entry.role } ?: return
        val pair = peer.pages.singleOrNull() ?: return
        if (pair.fallbackAlpha) return
        val tex = original.texture(pair.color) ?: return
        if (tex.width * 5 < input.w * 6 || tex.height * 5 < input.h * 6 || maxOf(tex.width, tex.height) > 2048) return
        val text = original.textBytes(peer.atlas)?.decodeToString() ?: return
        val dense = runCatching { SpineAtlas.parse(text) }.getOrNull() ?: return
        val reference = Page(pair, peer, false, true).pixels({ original.texture(ObjectRef(0, it)) }, codec) ?: return
        transfer(input, output, atlas, reference, dense)
    }

    private fun visible(pixel: Int, pma: Boolean): Int {
        if (pma) return AtlasReconstruction.bounded(pixel)
        val a = pixel ushr 24
        if (a == 255) return pixel
        var result = a shl 24
        for (shift in 0..16 step 8)
            result = result or ((((pixel ushr shift and 255) * a + 127) / 255) shl shift)
        return result
    }

    private fun straight(pixel: Int): Int {
        val a = pixel ushr 24
        if (a == 0 || a == 255) return pixel
        var result = a shl 24
        for (shift in 0..16 step 8)
            result = result or ((((pixel ushr shift and 255) * 255 + a/2)/a).coerceAtMost(255) shl shift)
        return result
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        var value = 0
        for (s in 0..24 step 8) {
            val u = a ushr s and 255
            value = value or ((u + ((b ushr s and 255) - u) * t).roundToInt() shl s)
        }
        return value
    }

    private fun sample(page: Surface, r: AtlasRegion, u: Float, v: Float): Int {
        val x = (u*r.originalWidth-r.offsetX)/r.width
        val y = (v*r.originalHeight-(r.originalHeight-r.offsetY-r.height))/r.height
        if (x !in 0f..1f || y !in 0f..1f) return 0
        val px = when (r.degrees) { 90 -> y; 180 -> 1-x; 270 -> 1-y; else -> x }
        val py = when (r.degrees) { 90 -> 1-x; 180 -> 1-y; 270 -> x; else -> y }
        val x0 = (r.u*page.w).roundToInt()
        val y0 = (r.v*page.h).roundToInt()
        val x1 = (r.u2*page.w).roundToInt()-1
        val y1 = (r.v2*page.h).roundToInt()-1
        if (x0 !in 0..x1 || y0 !in 0..y1 || x1 >= page.w || y1 >= page.h) return 0
        val fx = ((r.u + px*(r.u2-r.u))*page.w - .5f).coerceIn(x0.toFloat(), x1.toFloat())
        val fy = ((r.v + py*(r.v2-r.v))*page.h - .5f).coerceIn(y0.toFloat(), y1.toFloat())
        val ix = floor(fx).toInt()
        val iy = floor(fy).toInt()
        fun row(j: Int) = mix(visible(page.data[j*page.w+ix],page.pma),
            visible(page.data[j*page.w+minOf(x1,ix+1)],page.pma), fx-ix)
        return mix(row(iy),row(minOf(y1,iy+1)),fy-iy)
    }

    private fun valid(atlas: SpineAtlas) = atlas.pages.size == 1 && atlas.regions.size in 1..2048 &&
        atlas.regions.distinctBy { it.name }.size == atlas.regions.size && atlas.regions.all {
            it.page == 0 && it.u >= 0f && it.v >= 0f && it.u2 <= 1f && it.v2 <= 1f &&
                it.width in 1..2048 && it.height in 1..2048 && it.degrees in setOf(0,90,180,270) &&
                it.originalWidth in it.width..4096 && it.originalHeight in it.height..4096 &&
                it.offsetX in 0..it.originalWidth-it.width && it.offsetY in 0..it.originalHeight-it.height
        }

    internal fun transfer(src: Surface, out: Surface, atlas: SpineAtlas, ref: Surface, dense: SpineAtlas) {
        if (src.w*2 != out.w || src.h*2 != out.h || !valid(atlas) || !valid(dense)) return
        val page = atlas.pages.single()
        if (src.w != page.width || src.h != page.height) return
        val owner = AtlasReconstruction.regions(atlas, 0, src.w, src.h) ?: return
        val samples = IntArray(4)
        regions@ for ((index,r) in atlas.regions.withIndex()) {
            val peer = dense.find(r.name) ?: continue
            val sx = peer.originalWidth.toFloat()/r.originalWidth
            val sy = peer.originalHeight.toFloat()/r.originalHeight
            if (abs(sx-sy)*minOf(r.originalWidth,r.originalHeight) > 1.6f*maxOf(sx,sy)) continue
            if (minOf(sx*ref.w/peer.pageWidth, sy*ref.h/peer.pageHeight) < 1.15f) continue
            val w = if (r.sideways) r.height else r.width
            val h = if (r.sideways) r.width else r.height
            if (w*h < 20 || r.x !in 0..src.w-w || r.y !in 0..src.h-h) continue
            val values = IntArray(w*h*4)
            val error = IntArray(w*h)
            var total = 0L
            var severe = 0
            for (y in 0 until h) for (x in 0 until w) {
                val pos = (r.y+y)*src.w+r.x+x
                if (owner[pos].toInt() != index+1) continue@regions
                val i = y*w+x
                for (j in 0..3) {
                    val a = (x*2+(j and 1)+.5f)/(2*w)
                    val b = (y*2+(j shr 1)+.5f)/(2*h)
                    val u = when (r.degrees) { 90 -> 1-b; 180 -> 1-a; 270 -> b; else -> a }
                    val v = when (r.degrees) { 90 -> a; 180 -> 1-b; 270 -> 1-a; else -> b }
                    samples[j] = sample(ref,peer,(u*r.width+r.offsetX)/r.originalWidth,
                        (v*r.height+r.originalHeight-r.offsetY-r.height)/r.originalHeight)
                    values[4*i+j] = samples[j]
                }
                val avg = mix(mix(samples[0],samples[1],.5f),mix(samples[2],samples[3],.5f),.5f)
                val current = visible(src.data[pos],src.pma)
                var diff = 0
                for (s in 0..24 step 8) diff = maxOf(diff,abs((current ushr s and 255)-(avg ushr s and 255)))
                error[i] = diff
                total += diff
                if (diff>110) severe++
            }
            if (total > 32L*w*h || severe*20L > w*h) continue
            // Preserve concentrated differences and a one-texel transition around them.
            for (y in 0 until h) for (x in 0 until w) {
                var sum = 0
                var n = 0
                var peak = 0
                for (iy in maxOf(0,y-1)..minOf(h-1,y+1)) for (ix in maxOf(0,x-1)..minOf(w-1,x+1)) {
                    val e = error[iy*w+ix]
                    peak = maxOf(peak,e)
                    sum += e
                    n++
                }
                if (peak > 96 || sum > 55*n || (peak > 22 && peak * 3 >= sum)) continue
                val blend = ((55f-sum.toFloat()/n)/30f).coerceIn(0f,1f)
                for (j in 0..3) {
                    val pos = ((r.y+y)*2+(j shr 1))*out.w + (r.x+x)*2+(j and 1)
                    val p = mix(visible(out.data[pos],out.pma),values[4*(y*w+x)+j],blend)
                    out.data[pos] = if (out.pma) p else straight(p)
                }
            }
        }
    }
}
