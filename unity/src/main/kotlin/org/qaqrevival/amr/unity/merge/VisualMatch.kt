package org.qaqrevival.amr.unity.merge

import org.qaqrevival.amr.unity.assets.*
import org.qaqrevival.amr.unity.spine.AtlasRegion
import org.qaqrevival.amr.unity.spine.SpineAtlas
import kotlin.math.abs
import kotlin.math.roundToInt

/** Compare raw pages in their own part. Only full decoded equality may skip an import. */
enum class ImportMatch { EXACT, SIMILAR, DISTINCT }

internal object VisualMatch {
    /** An atlas can have the same tiles packed in a different order. This
     * may prompt for confirmation but never proves identical animations. */
    fun repacked(a: Surface, b: Surface, first: SpineAtlas?, second: SpineAtlas?): Boolean {
        if (first == null || second == null) return false
        fun valid(atlas: SpineAtlas, image: Surface): Boolean {
            val page = atlas.pages.singleOrNull() ?: return false
            return image.w == page.width && image.h == page.height && atlas.regions.size in 1..2048 &&
                atlas.regions.map { it.name }.toSet().size == atlas.regions.size && atlas.regions.all {
                    it.width in 1..2048 && it.height in 1..2048 && it.x >= 0 && it.y >= 0 &&
                        it.x <= image.w - (if (it.sideways) it.height else it.width) &&
                        it.y <= image.h - (if (it.sideways) it.width else it.height) }
        }
        if (!valid(first,a) || !valid(second,b) || first.regions.size != second.regions.size) return false
        fun pixel(s: Surface, r: AtlasRegion, x: Int, y: Int): Int {
            val col = when (r.degrees) { 90 -> y; 180 -> r.width-x-1; 270 -> r.height-y-1; else -> x }
            val line = when (r.degrees) { 90 -> r.width-x-1; 180 -> r.height-y-1; 270 -> x; else -> y }
            val value = s.data[(r.y+line)*s.w+r.x+col]
            return if (value ushr 24 == 0) 0 else value
        }
        var checked = 0L
        for (r in first.regions) {
            val other = second.find(r.name) ?: return false
            if (r.width!=other.width || r.height!=other.height || r.offsetX!=other.offsetX || r.offsetY!=other.offsetY ||
                r.originalWidth!=other.originalWidth || r.originalHeight!=other.originalHeight) return false
            checked += r.width*r.height
            if (checked > 2L*a.w*a.h) return false
            for (y in 0 until r.height) for (x in 0 until r.width)
                if (pixel(a,r,x,y) != pixel(b,other,x,y)) return false
        }
        return true
    }

    fun compare(a: Surface, b: Surface, check: () -> Unit = {}): ImportMatch {
        if (a.w == b.w && a.h == b.h && a.pma == b.pma && a.data.contentEquals(b.data)) return ImportMatch.EXACT
        if (a.w > b.w) return compare(b, a, check)
        if (minOf(a.w, a.h) < 4 || a.w * 2 < b.w ||
            abs(a.w.toLong() * b.h - a.h.toLong() * b.w) > b.w) return ImportMatch.DISTINCT
        val resized = a.w != b.w || a.h != b.h
        // Work in visible premultiplied colour. Downsample the larger picture
        // by area before checking local residuals, so ringing does not dominate.
        val row = IntArray(a.w * 4)
        fun decode(im: Surface, x: Int, y: Int, ch: Int): Int {
            val px = im.data[y * im.w + x]
            val v = px ushr (ch * 8) and 255
            val alpha = px ushr 24
            return if (ch == 3 || im.pma) v else (v * alpha + 127) / 255
        }
        val xs = FloatArray(a.w + 1) { it.toFloat() * b.w / a.w }
        val ys = FloatArray(a.h + 1) { it.toFloat() * b.h / a.h }
        val area = b.w.toFloat() / a.w * b.h / a.h
        val sizes = intArrayOf(4, 8, 16, 32)
        val limits = if (resized) intArrayOf(98,50,24,13) else intArrayOf(43,16,8,5)
        val sums = Array(sizes.size) { IntArray((a.w / sizes[it]+1)*4) }
        var total = 0L
        var strong = 0
        var changed = 0
        var peak = 0
        for (y in 0 until a.h) {
            if (y % 32 == 0) check()
            for (x in 0 until a.w) {
                var diff = 0
                for (c in 0..3) {
                    val v = if (!resized) decode(b,x,y,c) else {
                        var weighted = 0f
                        for (iy in ys[y].toInt()..minOf(b.h-1,ys[y+1].toInt())) {
                            val dy = minOf(ys[y+1],iy+1f) - maxOf(ys[y],iy.toFloat())
                            for (ix in xs[x].toInt()..minOf(b.w-1,xs[x+1].toInt())) {
                                val dx = minOf(xs[x+1],ix+1f) - maxOf(xs[x],ix.toFloat())
                                weighted += decode(b,ix,iy,c) * dx * dy
                            }
                        }
                        (weighted / area).roundToInt()
                    }
                    val d = decode(a,x,y,c)-v
                    row[4*x+c] = d
                    diff = maxOf(diff,abs(d))
                }
                if (diff>0) changed++
                if (diff>32) strong++
                peak=maxOf(peak,diff)
                total+=diff
            }
            for (i in sizes.indices) {
                val s=sizes[i]
                if (s > minOf(a.w,a.h)) continue
                val tiles=sums[i]
                for (x in 0 until a.w) for (c in 0..3) tiles[4*(x/s)+c] += row[4*x+c]
                if ((y+1)%s==0 || y==a.h-1) {
                    val rows=y%s+1
                    for (k in tiles.indices) {
                        val count=rows*minOf(s,a.w-(k/4)*s)
                        val limit=if (count<s*s) maxOf(44,limits[i]) else limits[i]
                        if (abs(tiles[k]) > limit*count) return ImportMatch.DISTINCT
                    }
                    tiles.fill(0)
                }
            }
        }
        val n = a.w*a.h
        if (total > n*(if (resized) 9L else 5L) || strong > n*(if (resized) .07 else .02) ||
            (changed < maxOf(32,n/500) && peak>3) || (peak>48 && strong<=8)) return ImportMatch.DISTINCT
        return ImportMatch.SIMILAR
    }
}
