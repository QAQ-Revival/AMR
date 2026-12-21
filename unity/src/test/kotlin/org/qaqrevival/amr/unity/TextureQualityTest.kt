package org.qaqrevival.amr.unity

import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.*
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.merge.*
import org.qaqrevival.amr.unity.serialized.SerializedFile

class TextureQualityTest {
    @Test
    fun colourDoesNotLeakFromTransparentPadding() {
        val src = intArrayOf(0xffff0000.toInt(), 0x000000ff)
        val out = TextureQuality.enhance(src, 2, 1, 2, false)
        assertEquals(8, out.size)
        for (p in out) if (p ushr 24 > 0) assertEquals(0xff0000, p and 0xffffff)
        assertTrue(out[1] ushr 24 in 1..254)
        assertTrue(out[1] ushr 24 > out[2] ushr 24)
        val premultiplied = TextureQuality.enhance(intArrayOf(0x70700000, 0), 2, 1, 2, true)
        for (p in premultiplied) assertEquals(p ushr 24, p ushr 16 and 255)
        assertEquals(1, TextureQuality.scale(512, 512, 2048, fixed = true))
        assertEquals(2, TextureQuality.scale(512, 512, 2048))
        assertEquals(0, TextureQuality.scale(4096, 4096, 4096))
    }

    @Test
    fun smallLocalChangeIsNotHiddenByGlobalSimilarity() {
        val low = IntArray(256 * 256) { 0xff888888.toInt() }
        val high = IntArray(512 * 512) { 0xff898989.toInt() }
        assertTrue(TextureQuality.equivalent(low, 256, 256, high, 512, 512))
        val nearby = low.copyOf().also { it[4]++ }
        assertFalse(TextureQuality.equivalent(low, 256, 256, nearby, 256, 256))
        low[927] = 0xff88cc88.toInt()
        assertFalse(TextureQuality.equivalent(low, 256, 256, high, 512, 512))
        low.fill(0xff888888.toInt())
        for (i in 0 until 4) for (j in 0 until 4) low[i * 256 + j] = 0xff787878.toInt()
        assertFalse(TextureQuality.equivalent(low, 256, 256, high, 512, 512))
    }

    @Test
    fun rgbaAndSplitMaskRoundTripUnityRows() {
        val expected = intArrayOf(0x35763124, 0x4099aaee, 0x11030405, 0)
        val s = Surface(2, 2, expected, false)
        fun read(mask: Boolean, split: Boolean) = Textures.decodeSoftware(TextureData(1, "test", 2, 2,
            if (mask) TextureFormat.R8 else TextureFormat.RGBA32, s.encode(mask, split)))!!
        assertArrayEquals(expected, read(false, false))
        assertArrayEquals(expected, Textures.applyAlpha(read(false, true), read(true, true), 2, 2, 2, 2))
        assertEquals(listOf(0, 64, 191, 255), Textures.applyAlpha(IntArray(4), intArrayOf(0, 0xff0000), 4, 1, 2, 1).map { it ushr 24 })
    }

    @Test
    fun stockMatchRequiresExactObjectAndBytes() {
        fun tex(id: Long, last: Byte) = TextureData(id, "test", 1, 1, 4, byteArrayOf(2, 3, 4, last))
        val stock = StockTextures(StockTextures.digest("a.ab", tex(7, 1)))
        assertTrue(stock.contains("a.123456.ab", tex(7, 1)))
        assertFalse(stock.contains("a.ab", tex(8, 1)))
        assertFalse(stock.contains("a.ab", tex(7, 2)))
        assertTrue(stock.covers("a.ab", tex(7, 2)))
        assertFalse(stock.contains("b.ab", tex(7, 1)))
    }

    /** Optional real-layout test. Only modify a copy in memory, then check IDs and bytes. */
    @Test
    fun androidKeepsItsOwnLayoutAndSkipsStockPcPages() {
        val android = System.getProperty("amr.android")?.let(::File)
        val windows = System.getProperty("amr.bundles")?.let(::File)
        assumeTrue(android != null && windows != null && NativeKernels.available)
        val stock = StockTextures(File("../app/src/main/assets/stock_pc.bin").readBytes())
        val codec = TextureCodec(stock) { tex ->
            // The exact index must protect a one-byte edit even when all decoded
            // colour values would compare equal at lower precision.
            Textures.decodeSoftware(tex) ?: error("An indexed PC edit should not decode its Android counterpart")
        }
        val base = BundleFile.read(android!!.readBytes())
        val sf = SerializedFile.read(base.serializedNodes.single().data)
        val bundleName = AssetBundleInfo.read(sf)!!.name
        val pc = BundleFile.read(File(windows, bundleName).readBytes())
        assertTrue(BundleMerger.delta(base, pc, codec).delta.isEmpty())
        val src = SerializedFile.read(pc.serializedNodes.single().data)
        val layout = Pages(src, pc.resourceMap())
        val choices = layout.entries.values.filter { it.spine != null }
        val split = choices.first { it.mask != null && layout.read(it.id)!!.format == 10 }
        val bc7 = choices.first { it.mask == null && layout.read(it.id)!!.format == 25 }
        val art = layout.entries.values.first { it.spine == null && it.primary && layout.read(it.id)!!.width == 2048 }
        for (page in listOf(split, bc7, art)) {
            val obj = ParsedObject(src, src.objectByPathId(page.id)!!)
            val ref = StreamRefs.find(obj.tree!!.root, obj.value).single { it.size > 0 }
            val data = pc.resourceMap().getValue(ref.nodeName)
            val index = (ref.offset + ref.size / 2).toInt()
            data[index] = (data[index].toInt() xor 0x33).toByte()
        }
        val changed = BundleMerger.delta(base, pc, codec).delta
        assertEquals(split.ids + bc7.ids + art.ids, changed)
        val key = BundleParts.read(src)!!.objects.entries.first { split.id in it.value }.key
        val partial = BundleMerger.merge(base, listOf(MergeLayer("test", pc, changed, setOf(key))),
            codec = TextureCodec(stock), enhance = true)
        assertEquals(split.ids, partial.layers.single().delta)
        assertEquals(1, partial.enhancedPages)
        val enhanced = BundleFile.read(partial.bytes!!)
        val hd = SerializedFile.read(enhanced.serializedNodes.single().data)
        assertEquals(layout.read(split.id)!!.width * 2, Textures.extract(hd, split.id, enhanced.resourceMap())!!.width)
        val result = BundleMerger.merge(base, listOf(MergeLayer("test", pc, changed)), codec = codec)
        val output = BundleFile.read(result.bytes!!)
        val after = SerializedFile.read(output.serializedNodes.single().data)
        assertEquals(13, after.targetPlatform)
        assertEquals(sf.objects.map { it.pathId }, after.objects.map { it.pathId })
        val dest = Pages(sf, base.resourceMap()).entries
        for (obj in sf.objects) {
            if (obj.classId != ClassId.TEXTURE_2D) {
                assertArrayEquals(obj.data, after.objectByPathId(obj.pathId)!!.data)
                continue
            }
            val got = Textures.extract(after, obj.pathId, output.resourceMap())!!
            if (obj.pathId !in changed) {
                assertArrayEquals(Textures.extract(sf, obj.pathId, base.resourceMap())!!.data, got.data)
            } else {
                val page = listOf(split, bc7, art).first { obj.pathId in it.ids }
                assertEquals(if (obj.pathId == dest.getValue(page.id).mask) 63 else 4, got.format)
                assertEquals(layout.read(page.id)!!.width, got.width)
                assertEquals(got.width * got.height * (if (got.format == 63) 1 else 4), got.data.size)
            }
        }
    }
}
