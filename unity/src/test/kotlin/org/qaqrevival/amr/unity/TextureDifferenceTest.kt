package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.*
import org.qaqrevival.amr.unity.assets.TextureDifference.Kind
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.*
import org.qaqrevival.amr.unity.serialized.SerializedFile
import java.io.File
import java.util.concurrent.CancellationException

class TextureDifferenceTest {
    private val n = 256
    private val base = IntArray(n*n) { 0x708090a0 }
    private fun compare(data: IntArray) = TextureDifference.compare(base, n, n, data, n, n)

    @Test fun exactNoiseAndLargeDifferencesAreDistinct() {
        assertEquals(Kind.EXACT, compare(base.copyOf()).kind)
        val noise = IntArray(base.size) { base[it] + (it * 37 % 5) - 2 }
        assertEquals(Kind.NOISE, compare(noise).kind)
        assertEquals(Kind.DIFFERENT, compare(IntArray(base.size) { base[it] + 40 }).kind)
        assertEquals(Kind.DIFFERENT, compare(IntArray(base.size) { base[it] + 2 }).kind)
        assertEquals(Kind.LAYOUT, TextureDifference.compare(base, n, n, base, n / 2, n * 2).kind)
    }

    @Test fun isolatedAlphaAndHiddenColourSurvive() {
        for (shift in listOf(0, 8, 16, 24)) {
            val point = base.copyOf()
            point[237*n+126] += 1 shl shift
            val result = compare(point)
            assertEquals(Kind.LOCAL, result.kind)
            assertEquals(1, result.peak)
            assertEquals(126, result.x)
            assertEquals(237, result.y)
        }
        val hidden = IntArray(n*n)
        val altered = hidden.copyOf().also { it[it.lastIndex] = 0x110000 }
        assertEquals(Kind.LOCAL, TextureDifference.compare(hidden, n, n, altered, n, n).kind)
    }

    @Test fun slidingWindowCrossesTileAndRingBoundaries() {
        val noisy = IntArray(base.size) { base[it] + (it % 3) - 1 }
        assertEquals(Kind.NOISE, compare(noisy).kind)
        assertEquals(Kind.LOCAL, compare(noisy.copyOf().also { it[434] += 5 shl 16 }).kind)
        for ((size, level) in listOf(4 to 8, 8 to 17, 16 to 9, 32 to 5)) {
            val copy = noisy.copyOf()
            val offset = 128 - size / 2
            for (y in offset until offset + size) for (x in offset until offset + size) copy[y*n+x] += level shl 8
            val report = compare(copy)
            assertEquals(report.toString(), Kind.LOCAL, report.kind)
            assertTrue(report.x in offset until offset + size && report.y in offset until offset + size)
        }
    }

    @Test fun opposedStrokesDoNotCancelEvenOnANoisyPlate() {
        val noisy = IntArray(base.size) { base[it] + (if (it % 2 == 0) 2 else -2) }
        assertEquals(Kind.NOISE, compare(noisy).kind)
        for (y in 31..34) for (x in 14..17) noisy[y*n+x] += (if ((x+y) % 2 == 0) 28 else -28) shl 16
        assertEquals(Kind.LOCAL, compare(noisy).kind)
    }

    @Test fun resizeIsSymmetricAndDoesNotHideARepair() {
        fun ramp(size: Int) = IntArray(size*size) { i -> 0xff803000.toInt() or ((i % size) * 240 / size) }
        val high = ramp(n)
        val low = ramp(244)
        fun diff() = TextureDifference.compare(high, n, n, low, 244, 244)
        assertEquals(Kind.RESIZED, diff().kind)
        assertEquals(diff(), TextureDifference.compare(low, 244, 244, high, n, n))
        low[22 * 244 + 220] = -1
        assertEquals(Kind.LOCAL, diff().kind)
        assertThrows(CancellationException::class.java) {
            TextureDifference.compare(high, n, n, low, 244, 244) { throw CancellationException() }
        }
    }

    @Test fun readsTheFarEdgeAtFullResolution() {
        val width = 2048
        val x = IntArray(width * width) { 0x33445566 }
        val y = IntArray(x.size) { x[it] + it % 3 - 1 }
        for (j in width - 6 until width) for (i in width - 6 until width) y[j * width + i] += 10 shl 24
        val result = TextureDifference.compare(x, width, width, y, width, width)
        assertEquals(Kind.LOCAL, result.kind)
        assertTrue(result.x >= width - 6 && result.y >= width - 6)
    }

    @Test fun samePartIncludesOnlyItsPagesAndChecksEachDirection() {
        val file = System.getProperty("amr.android")?.let(::File)
        assumeTrue(file != null)
        val bundle = BundleFile.read(file!!.readBytes())
        val sf = SerializedFile.read(bundle.serializedNodes.single().data)
        val pages = Pages(sf, bundle.resourceMap())
        val front = LooseArtwork.keys(pages).getValue("front_char_002_amiya_winter_1").single()
        val part = BundleParts.read(sf)!!.objects.entries.single { front.id in it.value }.key
        val reference = BundleContents.read(bundle)
        val codec = TextureCodec { tex ->
            Textures.decodeSoftware(tex) ?: IntArray(tex.width * tex.height) { -1 }
        }
        val input = LooseArtwork.Input("front_char_002_amiya_winter_1", {
            val tex = pages.read(front.id)!!
            LooseArtwork.Pixels(tex.width, tex.height, IntArray(tex.width * tex.height) { if (it == 19000) -2 else -1 })
        })
        val prepared = BundleMerger.prepareArtwork(bundle, pages.name, listOf(input), codec)!!
        val candidate = BundleContents.readTexturePatch(BundleFile.read(prepared.first), prepared.second)
        val results = PartDifferences.compare(reference, candidate, part, codec)
        assertEquals(results.toString(), listOf(Kind.LOCAL, Kind.EXACT), results.map { it.result.kind })
        assertEquals(1, results.first().result.changed)
        assertEquals(1, results.first().result.peak)
        assertEquals(Kind.UNAVAILABLE, PartDifferences.compare(reference, candidate, "bogus", codec).single().result.kind)
    }
}
