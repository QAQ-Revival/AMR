package org.qaqrevival.amr.unity.assets

import kotlin.math.abs

/** Advisory only. Never used by the merger, import selection, or library cleanup. */
object TextureDifference {
    enum class Kind { EXACT, NOISE, RESIZED, LOCAL, DIFFERENT, LAYOUT, UNAVAILABLE }

    /** x,y are the centre of the strongest residual on the larger grid, from the top left. */
    data class Result(val kind: Kind, val peak: Int = 0, val changed: Int = 0, val x: Int = 0, val y: Int = 0, val window: Int = 1)

    private val scales = intArrayOf(4, 8, 16, 32)
    private val limits = intArrayOf(42, 15, 7, 4)

    fun compare(
        a: IntArray, aw: Int, ah: Int, b: IntArray, bw: Int, bh: Int,
        check: () -> Unit = {},
    ): Result {
        require(aw in 1..8192 && ah in 1..8192 && bw in 1..8192 && bh in 1..8192)
        require(a.size == aw * ah && b.size == bw * bh)
        if (a.size < b.size) return compare(b, bw, bh, a, aw, ah, check)
        val resized = aw != bw || ah != bh
        if (!resized && a.contentEquals(b)) return Result(Kind.EXACT)
        if (minOf(aw, ah, bw, bh) < 32) return Result(Kind.UNAVAILABLE)
        if (bw > aw || bh > ah || abs(aw * bh - bw * ah) > aw || aw * 1000 > bw * 1064 || ah * 1000 > bh * 1064)
            return Result(Kind.LAYOUT)

        // Only ambiguous changes need the four spatial windows. An unchanged
        // channel contributes zero to every window and to the signed drift.
        var channels = -1
        if (!resized) {
            channels = 0
            var changed = 0
            var peak = 0
            var peakAt = 0
            var total = 0L
            var blue = 0L
            var green = 0L
            var red = 0L
            var alpha = 0L
            for (y in 0 until ah) {
                if (y and 31 == 0) check()
                for (i in y * aw until (y + 1) * aw) {
                    val p = a[i]
                    val q = b[i]
                    if (p == q) continue
                    channels = channels or (p xor q)
                    changed++
                    val db = (p and 255) - (q and 255)
                    val dg = (p ushr 8 and 255) - (q ushr 8 and 255)
                    val dr = (p ushr 16 and 255) - (q ushr 16 and 255)
                    val da = (p ushr 24) - (q ushr 24)
                    blue += db
                    green += dg
                    red += dr
                    alpha += da
                    val level = maxOf(maxOf(abs(db), abs(dg)), maxOf(abs(dr), abs(da)))
                    total += level
                    if (level > peak) {
                        peak = level
                        peakAt = i
                    }
                }
            }
            val n = a.size
            if (changed <= maxOf(32, n / 500)) return Result(Kind.LOCAL, peak, changed, peakAt % aw, peakAt / aw)
            val drift = maxOf(maxOf(abs(blue), abs(green)), maxOf(abs(red), abs(alpha)))
            if (total.toDouble() / n > 2.65 || drift > n * 1.6) return Result(Kind.DIFFERENT, peak, changed)
            // Even a solid patch cannot exceed the lowest window threshold.
            if (peak <= 2) return Result(Kind.NOISE, peak, changed)
        }

        // Compare at native resolution, not on the enhanced preview. Upsample only
        // the smaller input at matching texel centres. Keep all four channels,
        // including colour in padding that a separate mask can reveal.
        val xs = if (resized) coordinates(aw, bw) else null
        val ys = if (resized) coordinates(ah, bh) else null
        val sums = LongArray(4)
        val maxima = IntArray(4)
        val locations = IntArray(4)
        val stride = (aw + 1) * 4
        // Last 33 rows of the four summed-area tables. Subtraction modulo 2^32
        // is exact for each window (at most 32*32*255), even on a 4K page.
        val table = IntArray(33 * stride)
        val rows = IntArray(4)
        val runs = IntArray(4)
        val heights = ByteArray(aw * 4)
        val highRuns = IntArray(4)
        val highRows = ByteArray(aw * 4)
        val histogram = IntArray(256)
        var coherent = -1
        var highContrast = -1
        var total = 0L
        var peak = 0
        var peakAt = 0
        var changed = 0
        var strong = 0
        for (y in 0 until ah) {
            if (y and 31 == 0) check()
            val row = (y + 1) % 33 * stride
            val prior = y % 33 * stride
            for (i in scales.indices) rows[i] = (y + 34 - scales[i]) % 33 * stride
            runs.fill(0)
            highRuns.fill(0)
            val py = ys?.get(y) ?: 0
            val top = (py ushr 8) * bw
            val bottom = minOf(top + bw, (bh - 1) * bw)
            val fy = py and 255
            for (x in 0 until aw) {
                val index = y * aw + x
                val p = a[index]
                val px = xs?.get(x) ?: 0
                val left = px ushr 8
                val right = minOf(left + 1, bw - 1)
                val fx = px and 255
                val col = (x + 1) * 4
                var delta = 0
                for (c in 0..3) {
                    val shift = c * 8
                    if (channels ushr shift and 255 == 0) continue
                    val q = if (!resized) b[index] ushr shift and 255 else {
                        val u = (b[top + left] ushr shift and 255) * (256 - fx) + (b[top + right] ushr shift and 255) * fx
                        val v = (b[bottom + left] ushr shift and 255) * (256 - fx) + (b[bottom + right] ushr shift and 255) * fx
                        (u * (256 - fy) + v * fy + 32768) ushr 16
                    }
                    val diff = (p ushr shift and 255) - q
                    sums[c] += diff.toLong()
                    val magnitude = abs(diff)
                    delta = maxOf(delta, magnitude)
                    // Four adjacent pixels over four consecutive rows in the same
                    // channel, even if the signs cancel in a signed window.
                    runs[c] = if (magnitude > 5) runs[c] + 1 else 0
                    val h = col - 4 + c
                    val high = if (runs[c] >= 4) minOf(4, heights[h] + 1) else 0
                    heights[h] = high.toByte()
                    if (high == 4 && coherent == -1) coherent = index - aw - 1
                    highRuns[c] = if (magnitude > 24) highRuns[c] + 1 else 0
                    val severeRows = if (highRuns[c] >= 4) minOf(4, highRows[h] + 1) else 0
                    highRows[h] = severeRows.toByte()
                    if (severeRows == 4 && highContrast == -1) highContrast = index - aw - 1
                    val pos = col + c
                    val at = row + pos
                    val above = prior + pos
                    val current = table[at - 4] + table[above] - table[above - 4] + diff
                    table[at] = current
                    for (k in scales.indices) {
                        val size = scales[k]
                        if (x + 1 < size || y + 1 < size) break
                        val up = rows[k] + pos
                        val span = size * 4
                        val residual = abs(current - table[up] - table[at - span] + table[up - span])
                        if (residual > maxima[k]) {
                            maxima[k] = residual
                            locations[k] = index - (size / 2 - 1) * (aw + 1)
                        }
                    }
                }
                if (delta > 0) changed++
                histogram[delta]++
                if (delta > 32) strong++
                if (delta > peak) {
                    peak = delta
                    peakAt = index
                }
                total += delta
            }
        }
        val n = a.size
        val mean = total.toDouble() / n
        fun local(at: Int, size: Int = 1) = Result(Kind.LOCAL, peak, changed, at % aw, at / aw, size)
        if (changed in 1..maxOf(32, n / 500) && (!resized || peak > 3)) return local(peakAt)
        val drift = sums.any { abs(it) > n * 1.6 }
        if (mean > 2.65 || drift) return Result(Kind.DIFFERENT, peak, changed)
        if (highContrast != -1) return local(highContrast, 4)
        if (!resized && peak >= 4 && peak > mean * 3.5) {
            // A few clear outliers are still meaningful over an existing noise floor.
            var outliers = 0
            for (level in maxOf(3, peak * 2 / 3)..peak) outliers += histogram[level]
            if (outliers <= 8) return local(peakAt)
        }
        if (peak > 220 || strong in 1..8 && peak > 48 || peak > maxOf(12.0, mean * 12) && strong <= 8) return local(peakAt)
        for (k in scales.indices) {
            val size = scales[k]
            val threshold = if (mean < 0.05) 2 else limits[k]
            if (maxima[k] > threshold * size * size) return local(locations[k], size)
        }
        if (coherent != -1 && (mean < 1.2 || maxima[0] > 16 * 6)) return local(coherent, 4)
        if (strong > n * 0.003) return Result(Kind.DIFFERENT, peak, changed)
        return Result(if (resized) Kind.RESIZED else Kind.NOISE, peak, changed)
    }

    private fun coordinates(n: Int, src: Int) = IntArray(n) {
        (((it * 2L + 1) * src * 128 / n).toInt() - 128).coerceIn(0, (src - 1) * 256)
    }
}
