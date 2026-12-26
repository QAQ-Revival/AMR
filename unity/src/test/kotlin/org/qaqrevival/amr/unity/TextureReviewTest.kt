package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.TextureCodec
import org.qaqrevival.amr.unity.merge.TextureReview
import org.qaqrevival.amr.unity.assets.TextureQuality
import org.qaqrevival.amr.unity.merge.DifferenceMask
import org.qaqrevival.amr.unity.merge.Surface

class TextureReviewTest {
    @Test fun dynamicPreviewUsesABoundedPairAndNeverDiscardsBasedOnSamples() {
        val root = System.getProperty("amr.samples")?.let(::File)
        val file = File(root, "arts__dynchars__char_1041_angel2_iteration#6.ab")
        assumeTrue(root != null && file.isFile)
        fun read() = BundleContents.read(BundleFile.read(file), consume = true)
        // ASTC normally goes through GLES. Use equal samples to exercise the
        // low-memory route without requiring an Android graphics context.
        val review = TextureReview(read(), read(), "dynamic:char_1041_angel2_iteration#6", previewPage = { texture, limit ->
            assertTrue(limit in 384..1536)
            val side = minOf(texture.width, texture.height, limit)
            Surface(side, side, IntArray(side * side), false)
        })
        val page = review.options.indices.first { review.sourceSizes(it).first.first > 3000 }
        val codec = TextureCodec { null }
        val frame = checkNotNull(review.load(page, codec))
        assertTrue(frame.sampled && frame.before.w <= 1536 && frame.after.w <= 1536)
        assertNotEquals(org.qaqrevival.amr.unity.merge.ImportMatch.EXACT,
            review.importMatch(codec, emptySet(), emptySet()) {})
    }

    /** Optional numerical check, no files written. Use the PC master to model a
     * smaller input at the Android dimensions. No claim of reconstructing lost detail. */
    @Test fun baseModelResolutionAndContrast() {
        val root = System.getProperty("amr.bundles")?.let(::File)
        val file = File(root, "skinpack/char_4163_rosesa.ab")
        assumeTrue(root != null && file.isFile && NativeKernels.available)
        val review = TextureReview(BundleContents.read(BundleFile.read(file.readBytes())), null, "base:char_4163_rosesa_game#7")
        val pc = review.load(0, TextureCodec())!!.before
        assertEquals(812, pc.w)
        fun resize(s: Surface, n: Int): Surface {
            val x = DoubleArray(n) { ((it + 0.5) * s.w / n - 0.5).coerceIn(0.0, s.w - 1.0) }
            val out = IntArray(n*n)
            for (j in x.indices) for (i in x.indices) {
                val a = x[i].toInt()
                val b = x[j].toInt()
                val fx = x[i] - a
                val fy = x[j] - b
                var v = 0
                for (c in 0..3) {
                    val shift = c*8
                    fun row(y: Int): Double {
                        val l = s.data[y*s.w+a] ushr shift and 255
                        val r = s.data[y*s.w+minOf(s.w-1,a+1)] ushr shift and 255
                        return l + fx*(r-l)
                    }
                    v = v or (((1-fy)*row(b) + fy*row(minOf(b+1,s.h-1))).roundToInt() shl shift)
                }
                out[j*n+i] = v
            }
            return Surface(n, n, out, s.pma)
        }
        fun contrast(s: Surface): Double {
            var sum = 0L
            var count = 0L
            for (i in s.w until s.data.size) {
                if (i % s.w == 0 || s.data[i] ushr 24 < 248 || s.data[i-1] ushr 24 < 248 || s.data[i-s.w] ushr 24 < 248) continue
                for (c in 0..2) {
                    val m = s.data[i] ushr (c*8) and 255
                    sum += abs(m - (s.data[i-1] ushr (c*8) and 255)) + abs(m - (s.data[i-s.w] ushr (c*8) and 255))
                    count += 2
                }
            }
            return sum.toDouble() / count
        }
        val low = resize(pc, 592)
        val page = review.options.first().first
        val hd = page.enhance(low, TextureQuality.scale(low.w, low.h, 2048))
        assertEquals(1184, hd.w)
        fun error(s: Surface): Double {
            var sum = 0L
            var count = 0L
            for (i in s.data.indices) {
                if (pc.data[i] ushr 24 < 248) continue
                for (c in 0..2) {
                    val delta = (s.data[i] ushr (c*8) and 255) - (pc.data[i] ushr (c*8) and 255)
                    sum += delta * delta
                    count++
                }
            }
            return kotlin.math.sqrt(sum.toDouble() / count)
        }
        val ref = contrast(pc)
        val normal = contrast(resize(low, pc.w))
        val enhanced = contrast(resize(hd, pc.w))
        println("Role BASE: 592 -> ${hd.w}, mean opaque-channel gradient at 812: PC=$ref, bilinear=$normal, processed=$enhanced")
        val beforeError = error(resize(low, pc.w))
        val afterError = error(resize(hd, pc.w))
        println("Opaque channel RMSE: bilinear=$beforeError, processed=$afterError")
        assertTrue(enhanced > normal)
        assertTrue(afterError <= beforeError)
    }

    @Test fun overlaysShowVisibleDifferencesOnly() {
        val left = Surface(2, 2, intArrayOf(0xff0000, 0x80800000.toInt(), -1, -1), false)
        val right = Surface(2, 2, intArrayOf(0, 0x80400000.toInt(), -2, -1), true)
        val result = DifferenceMask.between(left, right)!!
        assertEquals(1, result.changed)
        assertEquals(1, result.peak)
        assertEquals(0.25f, result.x)
        assertEquals(0.75f, result.y)
        assertEquals(1, result.overlay(0).count { it != 0 })
        assertTrue(result.overlay(1).all { it == 0 })
        assertArrayEquals(result.overlay(0), DifferenceMask.between(right, left)!!.overlay(0))
    }

    @Test fun sensitivityAndFilteringOnlyChangeHeatColours() {
        val a = Surface(4,1,IntArray(4) { 0xff000000.toInt() },false)
        val b = Surface(4,1,intArrayOf(0,5,32,255).map { 0xff000000.toInt() or it }.toIntArray(),false)
        val mask = DifferenceMask.between(a,b)!!
        val normal = mask.overlay(0)
        val strong = mask.overlay(6,4)
        assertEquals(0, normal[0])
        assertEquals(0, strong[1])
        assertTrue((strong[2] ushr 24) > (normal[2] ushr 24))
        assertEquals(0xffffe645.toInt(), strong[3])
        assertArrayEquals(normal, mask.overlay(0))
        assertEquals(3, mask.changed)
    }

    @Test fun hdComparisonAlignsTheGridAndKeepsTheOriginal() {
        val data = IntArray(64 * 64) { 0xff304050.toInt() }
        val left = Surface(64, 64, data, false)
        val double = left.enhance(2)
        assertEquals(0, DifferenceMask.between(left, double)!!.peak)
        data[29 * 64 + 16] = -1
        val original = data.copyOf()
        val changed = DifferenceMask.between(left, left.enhance(2))!!
        assertTrue(changed.changed in 1..64)
        assertArrayEquals(original, data)
        assertNull(DifferenceMask.between(left, Surface(3, 5, IntArray(15), false)))
        assertEquals(1, TextureQuality.scale(2048, 2048, 2048))
    }
}
