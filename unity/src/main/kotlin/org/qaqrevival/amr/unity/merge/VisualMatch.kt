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
        val result = comparePages(a, b, check)
        if (result != ImportMatch.DISTINCT || a.w != b.w || a.h != b.h || minOf(a.w,a.h) < 128) return result
        return if (similarEdges(a,b,check)) ImportMatch.SIMILAR else ImportMatch.DISTINCT
    }

    // Strokes on re-encoded sprites and split shadow masks can have large
    // point errors. Require small signed residuals on multiple scales, both
    // over the common coverage and separately inside the opaque painting.
    // This path can only request a decision. It cannot skip an import.
    private fun similarEdges(a: Surface, b: Surface, check: () -> Unit): Boolean {
        val n = a.w * a.h
        val large = minOf(a.w,a.h) >= 1024
        val sizes = intArrayOf(4,8,16,32,64)
        val peaks = IntArray(5)
        val inside = IntArray(5)
        val masks = IntArray(5)
        val sums = Array(5) { IntArray(((a.w + sizes[it]-1)/sizes[it])*7) }
        var colour = 0L
        var alpha = 0L
        var strong = 0
        var high = 0
        var peak = 0
        var fringe = 0
        var cut = 0
        var opaque = 0
        val row = IntArray(7)
        fun channel(p: Int, c: Int, pma: Boolean, coverage: Int): Int {
            if (coverage == 0) return 0
            val denominator = if (pma) p ushr 24 else 255
            return ((p ushr (c*8) and 255)*coverage + denominator/2)/denominator
        }
        for (y in 0 until a.h) {
            if (y%32 == 0) check()
            for (x in 0 until a.w) {
                val i = y*a.w+x
                val p = a.data[i]
                val q = b.data[i]
                val cover = minOf(p ushr 24,q ushr 24)
                val da = abs((p ushr 24)-(q ushr 24))
                alpha += da
                if (da > 32) fringe++
                if (da >= 96) cut++
                if (cover > 210) opaque++
                var d = 0
                for (c in 0..2) {
                    val diff = channel(p,c,a.pma,cover) - channel(q,c,b.pma,cover)
                    row[c] = diff
                    row[c+3] = if (cover > 210) diff else 0
                    d = maxOf(d,abs(diff))
                }
                row[6] = da
                colour += d
                if (d > 32) strong++
                if (d >= 96) high++
                peak = maxOf(peak,d)
                for (j in sizes.indices) {
                    val t = sizes[j]
                    val off = x/t*7
                    val sum = sums[j]
                    for (c in 0..6) sum[off+c] += row[c]
                    if ((x+1)%t != 0 && x+1 != a.w || (y+1)%t != 0 && y+1 != a.h) continue
                    val area = (x%t+1)*(y%t+1)
                    for (c in 0..2) {
                        peaks[j] = maxOf(peaks[j],abs(sum[off+c])/area)
                        inside[j] = maxOf(inside[j],abs(sum[off+c+3])/area)
                    }
                    masks[j] = maxOf(masks[j],sum[off+6]/area)
                    sum.fill(0,off,off+7)
                }
            }
            if (alpha>n*2.6 || colour>n*4.5 || strong>n*.03 || cut>n*.004) return false
        }
        fun fits(values: IntArray, vararg limits: Int) = limits.indices.all { values[it] <= limits[it] }
        if (colour < n*.25 || alpha < n*.2) return false
        if (masks[1] <= 20 && alpha < n*2L && colour < n*3L && peak < 100 && strong <= n*.015)
            return fits(peaks,43,18,11,7)
        if (!large || fringe < n*.002 || fringe > n*.04 || high > n*.0015 ||
            masks[3]>90 || masks[4]>55 || opaque < n*.08) return false
        if (colour <= n*3.2 && peak <= 120) return fits(peaks,54,48,28,15,8) && fits(inside,38,18,10,6,5)
        if (!fits(peaks,78,46,38,30,20) || !fits(inside,74,42,24,14,8)) return false
        // A consistent subpixel shift improves one direction and worsens its opposite.
        fun error(step: Int): Long {
            var sum = 0L
            for (y in 1 until a.h-1 step 3) {
                if (y%32 == 1) check()
                for (x in 1 until a.w-1 step 3) {
                    val i = y*a.w+x
                    val p = a.data[i+step]
                    val q = b.data[i]
                    val cover = minOf(p ushr 24,q ushr 24)
                    var diff = 0
                    for (c in 0..2) diff = maxOf(diff,abs(channel(p,c,a.pma,cover)-channel(q,c,b.pma,cover)))
                    sum += diff
                }
            }
            return sum
        }
        val baseline = error(0)
        return intArrayOf(-1,1,-a.w,a.w).any { error(it)<baseline*.96 && error(-it)>baseline*1.3 }
    }

    private fun comparePages(a: Surface, b: Surface, check: () -> Unit): ImportMatch {
        if (a.w == b.w && a.h == b.h && a.pma == b.pma && a.data.contentEquals(b.data)) return ImportMatch.EXACT
        if (a.w > b.w) return comparePages(b, a, check)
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
        val n = a.w*a.h
        val maxTotal = n * (if (resized) 9L else 5L)
        val maxStrong = n * (if (resized) .07 else .02)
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
            if (total > maxTotal || strong > maxStrong) return ImportMatch.DISTINCT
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
        if ((changed < maxOf(32,n/500) && peak>3) || (peak>48 && strong<=8)) return ImportMatch.DISTINCT
        return ImportMatch.SIMILAR
    }
}
