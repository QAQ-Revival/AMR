package org.qaqrevival.amr.unity.assets

import kotlin.math.abs

/** Top-down ARGB. Never rescale a sprite sheet whose rects are stored in pixels. */
object TextureQuality {
    const val MAX_PIXELS = 4096 * 4096
    const val ENHANCED_PIXELS = 2048 * 2048

    fun scale(width: Int, height: Int, limit: Int, fixed: Boolean = false): Int = when {
        minOf(width, height) < 16 || maxOf(width, height) > 2048 -> 0
        !fixed && maxOf(width, height) * 2 <= minOf(limit, 2048) && width * height <= ENHANCED_PIXELS / 4 -> 2
        width * height <= ENHANCED_PIXELS -> 1
        else -> 0
    }

    /** Test every pixel at the lower resolution. A strong single-pixel edit or a small
     * coherent patch vetoes a match regardless of the amount of blank surrounding it.
     * Callers only allow codec noise when the encoding or dimensions actually differ. */
    fun equivalent(a: IntArray, aw: Int, ah: Int, b: IntArray, bw: Int, bh: Int, pma: Boolean = false): Boolean {
        if (aw.toLong() * bh != bw.toLong() * ah || minOf(aw, ah, bw, bh) < 1 ||
            aw.toLong() * ah != a.size.toLong() || bw.toLong() * bh != b.size.toLong()) return false
        if (aw > bw) return equivalent(b, bw, bh, a, aw, ah, pma)
        if (bw > 4 * aw) return false
        var total = 0L
        var differences = 0
        for (top in 0 until ah step 4) for (left in 0 until aw step 4) {
            val right = minOf(aw, left + 4)
            val bottom = minOf(ah, top + 4)
            var patch = 0
            for (y in top until bottom) for (x in left until right) {
                val p = visible(a[y * aw + x], pma)
                val q = if (aw == bw) visible(b[y * bw + x], pma)
                    else average(b, bw, x, y, aw, pma)
                val error = distance(p, q)
                if (error > 32) return false
                if (error != 0) differences++
                patch += error
            }
            if (patch > (right - left) * (bottom - top) * 10) return false
            total += patch
        }
        // Isolated differences on an otherwise bit-identical surface are characteristic
        // of a local edit. Do not treat them as widespread codec noise.
        return differences == 0 || (differences > maxOf(4, a.size / 512) && total <= a.size * 4L)
    }

    private fun average(data: IntArray, w: Int, x: Int, y: Int, from: Int, pma: Boolean): Int {
        var a = 0
        var r = 0
        var g = 0
        var b = 0
        var n = 0
        for (j in y * w / from until (y + 1) * w / from) for (i in x * w / from until (x + 1) * w / from) {
            val p = visible(data[j * w + i], pma)
            a += p ushr 24
            r += p ushr 16 and 255
            g += p ushr 8 and 255
            b += p and 255
            n++
        }
        return pack(a / n, r / n, g / n, b / n)
    }

    private fun pack(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    private fun visible(p: Int, pma: Boolean): Int {
        val a = p ushr 24
        if (pma || a == 255) return p
        if (a == 0) return 0
        return pack(a, ((p ushr 16 and 255) * a + 127) / 255, ((p ushr 8 and 255) * a + 127) / 255, ((p and 255) * a + 127) / 255)
    }

    private fun distance(p: Int, q: Int): Int = maxOf(
        maxOf(abs((p ushr 24) - (q ushr 24)), abs((p ushr 16 and 255) - (q ushr 16 and 255))),
        maxOf(abs((p ushr 8 and 255) - (q ushr 8 and 255)), abs((p and 255) - (q and 255))),
    )

    /** Pixel-centred 2x reconstruction. Favour the continuous diagonal over its opposite.
     * The 1x pass smooths staircase corners only. Both limit detail to the local range.
     * Weight straight RGB by coverage at full precision, unpremultiply exactly once. */
    fun enhance(src: IntArray, w: Int, h: Int, factor: Int, pma: Boolean): IntArray {
        require(factor in 1..2 && w > 0 && h > 0 && w.toLong() * h == src.size.toLong() && src.size <= MAX_PIXELS)
        val dst = IntArray(src.size * factor * factor)
        val width = w * factor
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val c = src[i]
            val l = if (x > 0) -1 else 0
            val r = if (x < w - 1) 1 else 0
            val t = if (y > 0) -w else 0
            val b = if (y < h - 1) w else 0
            val start = (y * width + x) * factor
            if (factor == 2) {
                dst[start] = subpixel(c, src[i+l], src[i+t], src[i+l+t], pma)
                dst[start+1] = subpixel(c, src[i+r], src[i+t], src[i+r+t], pma)
                dst[start+width] = subpixel(c, src[i+l], src[i+b], src[i+l+b], pma)
                dst[start+width+1] = subpixel(c, src[i+r], src[i+b], src[i+r+b], pma)
            } else {
                val a = src[i+l]
                val d = src[i+r]
                val u = src[i+t]
                val v = src[i+b]
                // A corner has two perpendicular neighbours on each side of the edge.
                val p = visible(c, pma)
                val dx = distance(p, visible(a, pma)) > 48
                val dy = distance(p, visible(u, pma)) > 48
                dst[i] = if (dx != (distance(p, visible(d, pma)) > 48) && dy != (distance(p, visible(v, pma)) > 48)) {
                    mix(c, if (dx) a else d, if (dy) u else v, c, 14, 1, 0, pma)
                } else if (c ushr 24 != 255 || (a and d and u and v) ushr 24 != 255) c else {
                    pack(c ushr 24, detail(c,a,d,u,v,16), detail(c,a,d,u,v,8), detail(c,a,d,u,v,0))
                }
            }
        }
        return dst
    }

    private fun detail(c: Int, a: Int, d: Int, u: Int, v: Int, shift: Int): Int {
        val x = c ushr shift and 255
        val sum = (a ushr shift and 255) + (d ushr shift and 255) + (u ushr shift and 255) + (v ushr shift and 255)
        return (x + ((4*x - sum) / 16).coerceIn(-6, 6)).coerceIn(0, 255)
    }

    private fun subpixel(c: Int, x: Int, y: Int, z: Int, pma: Boolean): Int {
        if (c == x && c == y && c == z) return c
        val edge = distance(visible(c, pma), visible(z, pma)) - distance(visible(x, pma), visible(y, pma))
        return when {
            edge < -48 -> mix(c, x, y, z, 11, 1, 3, pma)
            edge > 48 -> mix(c, x, y, z, 8, 4, 0, pma)
            else -> mix(c, x, y, z, 10, 3, 0, pma)
        }
    }

    private fun mix(c: Int, x: Int, y: Int, z: Int, wc: Int, w: Int, wz: Int, pma: Boolean): Int {
        val ca = wc * (c ushr 24)
        val xa = w * (x ushr 24)
        val ya = w * (y ushr 24)
        val za = wz * (z ushr 24)
        val coverage = ca + xa + ya + za
        if (coverage == 0) return if (pma) 0 else c
        val a = (coverage + 8) / 16
        fun channel(shift: Int): Int {
            val cv = c ushr shift and 255
            val xv = x ushr shift and 255
            val yv = y ushr shift and 255
            val zv = z ushr shift and 255
            return if (pma) minOf(a, (wc * cv + w * (xv + yv) + wz * zv + 8) / 16)
                else (ca * cv + xa * xv + ya * yv + za * zv + coverage / 2) / coverage
        }
        return pack(a, channel(16), channel(8), channel(0))
    }

    /**
     * Whether the colours look multiplied by alpha already: in half-transparent pixels no colour
     * channel then exceeds alpha, beyond compression noise. Straight-alpha art breaks that rule
     * all along its edges.
     */
    fun looksPremultiplied(argb: IntArray): Boolean {
        var partial = 0
        var over = 0
        var transparent = 0
        var coloured = 0
        val step = maxOf(1, argb.size / 200_000)
        var i = 0
        while (i < argb.size) {
            val p = argb[i]
            val a = p ushr 24
            if (a == 0 || a in 17..239) {
                val m = maxOf((p shr 16) and 0xFF, (p shr 8) and 0xFF, p and 0xFF)
                if (a == 0) {
                    transparent++
                    if (m > 8) coloured++
                } else {
                    partial++
                    if (m > a + 16) over++
                }
            }
            i += step
        }
        // Exporters may either bleed colour into the padding or clear it completely.
        return coloured <= transparent / 100 && (partial < 50 || over * 25 < partial)
    }
}
