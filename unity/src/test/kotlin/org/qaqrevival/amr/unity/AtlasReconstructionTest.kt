package org.qaqrevival.amr.unity

import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.*
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.*
import org.qaqrevival.amr.unity.spine.SpineAtlas

class AtlasReconstructionTest {
    @Test fun diagonalCoverageTracksTheAnalyticEdge() {
        val n = 64
        val pixels = IntArray(n*n) { if (it % n <= it / n) 0xff785431.toInt() else 0 }
        val copy = pixels.copyOf()
        val old = TextureQuality.enhance(pixels, n, n, 2, true)
        val filtered = AtlasReconstruction.enhance(pixels, n, n, 2, true)
        fun error(data: IntArray): Int {
            var sum = 0
            for (y in 3 until 2*n-3) for (x in 3 until 2*n-3) {
                val expected = when {
                    x <= y -> 255
                    x == y+1 -> 128
                    else -> 0
                }
                sum += kotlin.math.abs((data[y*2*n+x] ushr 24) - expected)
            }
            return sum
        }
        println("Diagonal absolute coverage error: old=${error(old)}, new=${error(filtered)}")
        assertTrue(error(filtered) < error(old) / 2)
        assertArrayEquals(copy, pixels)
        assertTrue(filtered.all { AtlasReconstruction.bounded(it) == it })
    }

    @Test fun straightAndPremultipliedEdgesStayEquivalentWithoutWhiteMatte() {
        val w = 16
        val straight = IntArray(w*w) { i ->
            when (i % w) {
                in 0..6 -> 0xff804020.toInt()
                7 -> 0x80804020.toInt()
                else -> 0xffffff
            }
        }
        val pma = IntArray(w*w) { i ->
            when (i % w) {
                in 0..6 -> 0xff804020.toInt()
                7 -> 0x80402010.toInt()
                else -> 0xffffff
            }
        }
        for (factor in 1..2) {
            val a = AtlasReconstruction.enhance(straight, w, w, factor, false)
            val b = AtlasReconstruction.enhance(pma, w, w, factor, true)
            for (i in a.indices) {
                val alpha = a[i] ushr 24
                assertEquals(alpha, b[i] ushr 24)
                assertEquals(b[i], AtlasReconstruction.bounded(b[i]))
                if (alpha > 0) assertEquals(0x804020, a[i] and 0xffffff)
                for (k in 0..2) {
                    val v = ((a[i] ushr (k*8) and 255) * alpha + 127)/255
                    assertTrue(kotlin.math.abs(v - (b[i] ushr (k*8) and 255)) <= 1)
                }
            }
            val firstClear = a.indexOfFirst { it ushr 24 == 0 }
            assertEquals(0x804020, a[firstClear])
        }
    }

    @Test fun overbrightEmbeddedRgbIsRepairedWithoutChangingCoverage() {
        val fill = 0xff604020.toInt()
        val bad = intArrayOf(fill, 0x80ffffff.toInt(), 0x00ffffff)
        val clean = AtlasReconstruction.enhance(bad, 3, 1, 1, true)
        assertEquals(0x80302010.toInt(), clean[1])
        assertEquals(0, clean[2])
        val normal = AtlasReconstruction.enhance(bad, 3, 1, 1, false)
        assertEquals(0x80604020.toInt(), normal[1])
        assertEquals(0x604020, normal[2])
    }

    @Test fun atlasBoundsSeparateTouchingRotatedRegionsEvenWhenRescaled() {
        val atlas = SpineAtlas.parse("sheet.png\nsize: 32,16\nfirst\n  rotate: true\n  xy: 0,0\n  size: 16,12\nsecond\n  xy: 12,0\n  size: 20,16\n")
        val red = 0xffd01010.toInt()
        val blue = 0xff1010d0.toInt()
        val data = IntArray(16*8) { if (it%16 < 6) red else blue }
        val scaled = AtlasReconstruction.enhance(data, 16, 8, 2, false, atlas)
        for (i in scaled.indices) assertEquals(if (i % 32 < 12) red else blue, scaled[i])
        val diagonal = intArrayOf(red, 0, 0, blue)
        val result = AtlasReconstruction.enhance(diagonal, 2, 2, 2, false)
        assertEquals(red and 0xffffff, result[5] and 0xffffff)
        assertEquals(blue and 0xffffff, result[10] and 0xffffff)
    }

    @Test fun limitedLumaDoesNotCreateColourBlocksOrExceedSourceRange() {
        val src = IntArray(32*32) { i ->
            val gray = if (i%32 < 16) 40 else 172
            0xff201000.toInt() + (gray + (i/4)%3)*0x010101
        }
        val out = AtlasReconstruction.enhance(src, 32, 32, 2, false)
        for (pixel in out) {
            val b = pixel and 255
            assertTrue(b in 40..174)
            assertEquals(b + 16, pixel ushr 8 and 255)
            assertEquals(b + 32, pixel ushr 16 and 255)
        }
    }

    private data class Edges(val bright: Int, val observed: Int, val invalidPma: Int)

    /** Count a fringe only near an opaque reference and in the correct alpha convention. */
    private fun measure(s: Surface): Edges {
        var invalid = 0
        var observed = 0
        var bright = 0
        for (i in s.data.indices) {
            val p = s.data[i]
            val a = p ushr 24
            val peak = maxOf(p ushr 16 and 255, p ushr 8 and 255, p and 255)
            if (s.pma && peak > a) invalid++
            if (a !in 16..239) continue
            var local = -1
            for (y in maxOf(0, i/s.w - 1)..minOf(s.h - 1, i/s.w + 1)) {
                for (x in maxOf(0, i%s.w - 1)..minOf(s.w - 1, i%s.w + 1)) {
                    val q = s.data[y*s.w+x]
                    if (q ushr 24 >= 248) local = maxOf(local, maxOf(q ushr 16 and 255, q ushr 8 and 255, q and 255))
                }
            }
            if (local >= 0) {
                observed++
                if (peak > (if (s.pma) local*a/255 else local) + 8) bright++
            }
        }
        return Edges(bright, observed, invalid)
    }

    @Test fun desktopBattlePages() {
        val root = System.getProperty("amr.bundles")?.let(::File)
        assumeTrue(root != null && NativeKernels.available)
        for ((id, key) in listOf(
            "1020_reed2" to "battle:char_1020_reed2_epoque#30",
            "4163_rosesa" to "base:char_4163_rosesa_game#7",
            "002_amiya" to "battle:char_002_amiya_winter#1",
        )) {
            val source = File(root, "skinpack/char_$id.ab")
            assumeTrue(source.isFile)
            val contents = BundleContents.read(BundleFile.read(source.readBytes()))
            val review = TextureReview(contents, null, key)
            assertTrue(review.options.isNotEmpty())
            for ((i, option) in review.options.withIndex()) {
                val pair = review.load(i, TextureCodec())!!
                val original = pair.before
                val after = pair.after
                assertEquals(2, pair.factor)
                assertEquals(original.w * 2, after.w)
                assertEquals(original.pma, after.pma)
                val old = measure(original.enhance(2))
                val filtered = measure(after)
                println("$key ${option.role} ${original.w} -> ${after.w} PMA=${original.pma}: $old -> $filtered")
                assertEquals(0, filtered.invalidPma)
                assertTrue(filtered.observed > 0)
                assertTrue(filtered.bright * old.observed <= old.bright * filtered.observed)
                if (id == "1020_reed2") {
                    assertEquals(376, original.w)
                    assertNull(option.first.mask)
                }
            }
        }
    }
}
