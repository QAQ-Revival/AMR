package org.qaqrevival.amr.unity.assets

import org.qaqrevival.amr.unity.spine.SpineAtlas
import kotlin.math.abs
import kotlin.math.roundToInt

/** Reconstruct at texel centres. Keep the input alpha convention all the way
 * through the filter, including at partially transparent and rotated regions. */
object AtlasReconstruction {
    fun enhance(
        source: IntArray, width: Int, height: Int, factor: Int, pma: Boolean,
        atlas: SpineAtlas? = null, page: Int = 0,
    ): IntArray {
        require(width in 1..2048 && height in 1..2048 && width * height == source.size &&
            factor in 1..2 && source.size * factor * factor <= TextureQuality.ENHANCED_PIXELS)
        val owner = atlas?.let { regions(it, page, width, height) }
        val clean = source.copyOf()
        repair(clean, width, height, pma, owner)
        val out = IntArray(clean.size * factor * factor)
        val stride = width * factor
        for (y in 0 until height) for (x in 0 until width) {
            val i = y * width + x
            val c = clean[i]
            val l = if (x == 0) 0 else -1
            val r = if (x + 1 == width) 0 else 1
            val t = if (y == 0) 0 else -width
            val b = if (y + 1 == height) 0 else width
            fun read(delta: Int) = if (owner != null && owner[i + delta] != owner[i]) c else clean[i + delta]
            val left = read(l)
            val right = read(r)
            val top = read(t)
            val bottom = read(b)
            val correction = if ((c and left and right and top and bottom) ushr 24 == 255)
                detail(c, left, right, top, bottom, factor) else 0
            val bound = limit(c, correction, left, right, top, bottom)
            if (factor == 1) {
                val a = c ushr 24
                fun crosses(q: Int) = abs(a - (q ushr 24)) > 96
                // Only round steps. A one-pixel line has opposite, not adjacent, transitions.
                out[i] = if (crosses(left) != crosses(right) && crosses(top) != crosses(bottom))
                    mix(c, if (crosses(left)) left else right, if (crosses(top)) top else bottom, c, 16, 0, pma)
                else bound
                continue
            }
            val at = (y * stride + x) * 2
            out[at] = sample(c, left, top, read(l + t), pma, correction, bound)
            out[at+1] = sample(c, right, top, read(r + t), pma, correction, bound)
            out[at+stride] = sample(c, left, bottom, read(l + b), pma, correction, bound)
            out[at+stride+1] = sample(c, right, bottom, read(r + b), pma, correction, bound)
        }
        // Interpolation can put a semi-transparent edge next to a different
        // opaque reference at the output resolution. Limit that final fringe too.
        repair(out, stride, height * factor, pma, owner, factor)
        if (!pma) bleed(out, stride, height * factor, owner, factor)
        return out
    }

    /** Rounded normalized bounds allow a texture and its atlas text to differ in
     * resolution. The skeleton and UVs remain intact. Never sample another attachment. */
    internal fun regions(atlas: SpineAtlas, page: Int, w: Int, h: Int): ShortArray? {
        val size = atlas.pages.getOrNull(page) ?: return null
        if (size.width <= 0 || size.height <= 0 || atlas.regions.size > Short.MAX_VALUE) return null
        val owner = ShortArray(w * h)
        var painted = 0L
        for ((id, region) in atlas.regions.withIndex()) {
            if (region.page != page) continue
            val x0 = (region.u * w).roundToInt().coerceIn(0, w)
            val y0 = (region.v * h).roundToInt().coerceIn(0, h)
            val x1 = (region.u2 * w).roundToInt().coerceIn(0, w)
            val y1 = (region.v2 * h).roundToInt().coerceIn(0, h)
            if (x0 >= x1 || y0 >= y1) continue
            painted += (x1 - x0) * (y1 - y0)
            if (painted > 2L * w * h) return null
            for (y in y0 until y1) owner.fill((id + 1).toShort(), y*w + x0, y*w + x1)
        }
        return owner.takeIf { painted > 0 }
    }

    /** Keep valid PMA bounded at the compositor even if a compressed page
     * has colour in transparent texels. A shared scale preserves hue. */
    fun bounded(p: Int): Int {
        val a = p ushr 24
        if (a == 0) return 0
        if (a == 255) return p
        val r = p ushr 16 and 255
        val g = p ushr 8 and 255
        val b = p and 255
        val peak = maxOf(r, g, b)
        if (peak <= a) return p
        return pack(a, (r*a + peak/2)/peak, (g*a + peak/2)/peak, (b*a + peak/2)/peak)
    }

    /** Compression of either embedded or separate alpha can leave a bright
     * matte. Require evidence from an opaque neighbour in the same region.
     * Use only opaque references, so traversal order cannot affect the result. */
    internal fun repair(data: IntArray, w: Int, h: Int, pma: Boolean, owner: ShortArray?, outputScale: Int = 0) {
        val scale = maxOf(outputScale, 1)
        val sw = w / scale
        for (i in data.indices) {
            val p = data[i]
            val a = p ushr 24
            if (a == 255 || p and 0xffffff == 0) continue
            if (pma) data[i] = bounded(p)
            if (a == 0 || a >= 248) continue
            val x = i % w
            val y = i / w
            var mr = -1
            var mg = 0
            var mb = 0
            var boundary = false
            for (j in maxOf(0, y-1)..minOf(h-1, y+1)) for (k in maxOf(0, x-1)..minOf(w-1, x+1)) {
                val idx = j*w + k
                if (owner != null && owner[y/scale*sw + x/scale] != owner[j/scale*sw + k/scale]) continue
                val alpha = data[idx] ushr 24
                if (alpha < 16) boundary = true
                if (alpha < 248) continue
                val q = if (pma) bounded(data[idx]) else data[idx]
                val divisor = if (pma) alpha else 255
                mr = maxOf(mr, minOf(255, (q ushr 16 and 255)*255/divisor))
                mg = maxOf(mg, minOf(255, (q ushr 8 and 255)*255/divisor))
                mb = maxOf(mb, minOf(255, (q and 255)*255/divisor))
            }
            if (mr < 0) continue
            val r = p ushr 16 and 255
            val g = p ushr 8 and 255
            val b = p and 255
            if (pma) {
                mr = (mr*a + 127)/255
                mg = (mg*a + 127)/255
                mb = (mb*a + 127)/255
            }
            val max = maxOf(r, g, b)
            val excess = (if (r > mr + 5) 1 else 0) + (if (g > mg + 5) 1 else 0) + (if (b > mb + 5) 1 else 0)
            // A saturated accent in a straight-alpha MOD is not a white matte.
            val cap = maxOf(mr,mg,mb)
            if (pma && (excess >= 2 || max > a + 5) ||
                !pma && boundary && excess == 3 && minOf(r,g,b) > 160 && max > cap + 12) {
                data[i] = pack(a, minOf(r,mr), minOf(g,mg), minOf(b,mb))
            } else if (outputScale > 0 && max > cap + 6 && (pma || excess >= 2 && max - minOf(r,g,b) < 100)) {
                data[i] = pack(a, (r*cap + max/2)/max, (g*cap + max/2)/max, (b*cap + max/2)/max)
            }
        }
    }

    /** When the shader multiplies *after* bilinear sampling, even invisible
     * background RGB can become a seam. Bleed one texel without growing alpha. */
    private fun bleed(data: IntArray, w: Int, h: Int, owner: ShortArray?, scale: Int) {
        val sw = w / scale
        for (i in data.indices) {
            if (data[i] ushr 24 != 0) continue
            val x = i % w
            val y = i / w
            var best = 0
            var color = 0
            for (j in maxOf(0, y-1)..minOf(h-1, y+1)) for (k in maxOf(0, x-1)..minOf(w-1, x+1)) {
                val p = data[j*w + k]
                val a = p ushr 24
                if (a == 0) continue
                if (owner != null) {
                    val current = owner[y/scale*sw + x/scale]
                    if (current.toInt() != 0 && current != owner[j/scale*sw + k/scale]) continue
                }
                val score = a * if (j == y || k == x) 2 else 1
                if (score > best) {
                    color = p and 0xffffff
                    best = score
                }
            }
            if (best > 0) data[i] = color
        }
    }

    private fun pack(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    private fun luma(p: Int) = ((p ushr 16 and 255)*54 + (p ushr 8 and 255)*183 + (p and 255)*19 + 128) ushr 8

    /** One luminance correction for all channels, constrained by the actual
     * neighbourhood. No independent RGB sharpening or overshoot on flat steps. */
    private fun detail(c: Int, l: Int, r: Int, t: Int, b: Int, scale: Int): Int {
        val d = 4*luma(c) - luma(l) - luma(r) - luma(t) - luma(b)
        if (abs(d) <= 12) return 0
        val limit = if (scale == 2) 18 else 5
        return (d / if (scale == 2) 3 else 12).coerceIn(-limit, limit)
    }

    private fun limit(c: Int, correction: Int, l: Int, r: Int, t: Int, b: Int): Int {
        if (correction == 0) return c
        var gain = correction
        for (k in 0..2) {
            val shift = k * 8
            val x = c ushr shift and 255
            val left = l ushr shift and 255
            val right = r ushr shift and 255
            val top = t ushr shift and 255
            val bottom = b ushr shift and 255
            gain = if (gain > 0) minOf(gain, maxOf(0, maxOf(maxOf(left,right), maxOf(top,bottom))-x))
                else maxOf(gain, minOf(0, minOf(minOf(left,right), minOf(top,bottom))-x))
        }
        return c + gain * 0x010101
    }

    private fun sample(c: Int, x: Int, y: Int, z: Int, pma: Boolean, correction: Int, bound: Int): Int {
        if (c == x && c == y && c == z) return c
        if ((c and x and y and z) ushr 24 == 255) {
            val direction = abs(luma(x) - luma(y)) - abs(luma(c) - luma(z))
            // Choose the same slope for all channels. Continuous weights avoid
            // colour discontinuities where compressed blocks meet.
            val strength = minOf(16, abs(correction) * 2 + abs(direction) / 6)
            val interpolated = mix(c, x, y, z, 48 - strength * (28 + 14*direction/255) / 16,
                16 - strength * (12 - 4*direction/255) / 16, pma)
            return limit(interpolated, correction, bound, x, y, z)
        }
        val a = c ushr 24
        val ax = x ushr 24
        val ay = y ushr 24
        val az = z ushr 24
        if (ax == 0 && ay == 0 && a == 0) return c
        // Continuous transition from bilinear to directional coverage.
        // Do not interpolate between disconnected diagonal islands.
        val edge = (abs(ax - ay) - abs(a - az)).coerceIn(-255,255)
        val cross = if (edge > 0) 48 - 44 * edge / 255 else 48 - 16 * edge / 255
        val diagonal = when {
            ax == 0 && ay == 0 -> 0
            edge < 0 -> 16 + 16 * edge / 255
            else -> 16 + 8 * edge / 255
        }
        return mix(c, x, y, z, cross, diagonal, pma)
    }

    private fun mix(c: Int, x: Int, y: Int, z: Int, cross: Int, diagonal: Int, pma: Boolean): Int {
        val wc = 256 - 2*cross - diagonal
        val ca = wc * (c ushr 24)
        val xa = cross * (x ushr 24)
        val ya = cross * (y ushr 24)
        val za = diagonal * (z ushr 24)
        val coverage = ca + xa + ya + za
        if (coverage == 0) return if (pma) 0 else c
        val a = (coverage + 128) ushr 8
        fun channel(shift: Int): Int {
            val cv = c ushr shift and 255
            val xv = x ushr shift and 255
            val yv = y ushr shift and 255
            val zv = z ushr shift and 255
            return if (pma) minOf(a, (wc*cv + cross*(xv+yv) + diagonal*zv + 128) ushr 8)
            else (ca*cv + xa*xv + ya*yv + za*zv + coverage/2)/coverage
        }
        return pack(a, channel(16), channel(8), channel(0))
    }
}
