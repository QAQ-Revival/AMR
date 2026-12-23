package org.qaqrevival.amr.unity

import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.*
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.io.UnityFormatException
import org.qaqrevival.amr.unity.merge.*
import org.qaqrevival.amr.unity.serialized.SerializedFile
import org.qaqrevival.amr.unity.serialized.UnityString

class TextureQualityTest {
    @Test
    fun splitCoverageLimitsAnOverbrightSeamWithoutChangingOpaqueDetails() {
        val fill = 0xffc89357.toInt()
        val data = intArrayOf(fill, 0x80807763.toInt(), 0, 0x40291917, 0x40291917)
        TextureQuality.repairSplitEdges(data, 5, 1)
        assertEquals(fill, data[0])
        assertEquals(128, data[1] ushr 24)
        assertTrue((data[1] ushr 16 and 255) in 100..104)
        assertTrue((data[1] ushr 8 and 255) in 72..76)
        assertTrue((data[1] and 255) in 42..46)
        assertEquals(0x40291917, data[3])
        assertEquals(0x40291917, data[4])
    }

    @Test
    fun stageTwoIsIndependentOfTheHalfPortraitAndModels() {
        val source = System.getProperty("amr.chararts")?.let(::File)
        assumeTrue(source != null)
        val bundle = BundleFile.read(source!!.readBytes())
        val sf = SerializedFile.read(bundle.serializedNodes.single().data)
        val pages = Pages(sf, bundle.resourceMap())
        val owner = pages.name.substringAfterLast('/').removeSuffix(".ab")
        val stage = LooseArtwork.key("illust_${owner}_2")!!
        val keys = LooseArtwork.keys(pages)
        assertTrue(keys.keys.toString(), stage in keys)
        val art = keys.getValue(stage).single()
        assertNull(art.spine)
        assertTrue(keys.getValue(stage + "b").single().ids.none { it in art.ids })
        val tex = pages.read(art.id)!!
        val sourcePixels = LooseArtwork.Pixels(tex.width, tex.height, IntArray(tex.width * tex.height) { -1 })
        val input = LooseArtwork.Input(stage, { sourcePixels })
        val codec = TextureCodec { t -> IntArray(t.width * t.height) { -1 } }
        assertNull(BundleMerger.prepareArtwork(bundle, pages.name, listOf(input), codec))
        sourcePixels.argb[563]--
        val patch = BundleMerger.prepareArtwork(bundle, pages.name, listOf(input), codec)!!
        assertEquals(art.ids, patch.second)
    }

    @Test
    fun looseArtworkUsesExactAndroidObjects() {
        val android = System.getProperty("amr.android")?.let(::File)
        assumeTrue(android != null)
        val base = BundleFile.read(android!!.readBytes())
        val sf = SerializedFile.read(base.serializedNodes.single().data)
        val layout = Pages(sf, base.resourceMap())
        val keys = LooseArtwork.available(base, layout.name)
        val expected = listOf("char_002_amiya_winter_1", "build_char_002_amiya_winter_1",
            "front_char_002_amiya_winter_1", "back_char_002_amiya_winter_1")
        assertTrue(keys.toString(), keys.containsAll(expected))
        assertEquals(expected[0], LooseArtwork.key("illust_char_002_amiya_winter#1"))
        assertEquals(expected[0], LooseArtwork.key("char_002_amiya__texture_char_002_amiya_winter@1[alpha]"))
        assertNotEquals(expected[0], LooseArtwork.key("char_002_amiya_winter@1b[alphe]"))
        val codec = TextureCodec { t -> IntArray(t.width * t.height) { 0xff000000.toInt() } }
        val pages = LooseArtwork.keys(layout)
        val inputs = expected.map { key ->
            val page = pages.getValue(key).single()
            val t = layout.read(page.id)!!
            val s = page.spine
            LooseArtwork.Input(key, read = {
                LooseArtwork.Pixels(t.width, t.height, IntArray(t.width * t.height) { if (it == 1) 0xff000001.toInt() else 0xff000000.toInt() })
            }, mask = { LooseArtwork.Pixels(2, 2, IntArray(4) { 0xff0000 }) },
                skeleton = s?.let { { layout.contents.textBytes(s.skel)!! } },
                atlas = s?.let { { layout.contents.textBytes(s.atlas)!! } })
        }
        val (bytes, ids) = BundleMerger.prepareArtwork(base, layout.name, inputs, codec)!!
        assertEquals(expected.flatMap { pages.getValue(it).single().ids }.toSet(), ids)
        val source = BundleFile.read(bytes)
        val preview = BundleContents.readTexturePatch(source, ids)
        assertEquals(1, preview.images.size)
        assertEquals(3, preview.spines.size)
        val merged = BundleMerger.merge(base, listOf(MergeLayer("png", { source }, ids, textureOnly = true)))
        assertEquals(ids, merged.layers.single().delta)
        val out = BundleFile.read(merged.bytes!!)
        val after = SerializedFile.read(out.serializedNodes.single().data)
        for (obj in sf.objects) {
            if (obj.classId != ClassId.TEXTURE_2D) {
                assertArrayEquals(obj.data, after.objectByPathId(obj.pathId)!!.data)
                continue
            }
            val t = Textures.extract(after, obj.pathId, out.resourceMap())!!
            if (obj.pathId !in ids) assertArrayEquals(Textures.extract(sf, obj.pathId, base.resourceMap())!!.data, t.data)
            else if (t.format == 4) assertEquals(1, Textures.decodeSoftware(t)!![1] and 255)
        }
        val wrong = LooseArtwork.Input(expected[1], read = { error("must validate the skeleton before decoding") },
            skeleton = { byteArrayOf(1) }, atlas = { byteArrayOf(2) })
        assertThrows(org.qaqrevival.amr.unity.io.UnityFormatException::class.java) {
            BundleMerger.prepareArtwork(base, layout.name, listOf(wrong), codec)
        }
        val failures = mutableListOf<String>()
        val remaining = BundleMerger.prepareArtwork(base, layout.name, listOf(wrong, inputs.first()), codec) { key, _ -> failures += key }
        assertEquals(listOf(expected[1]), failures)
        assertEquals(pages.getValue(expected[0]).single().ids, remaining!!.second)
    }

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
        assertFalse(TextureQuality.equivalent(low, 256, 256, high, 512, 512))
        assertTrue(TextureQuality.equivalent(low, 256, 256, low.copyOf(), 256, 256))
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
        val color = IntArray(4)
        Textures.applyAlphaInPlace(color, intArrayOf(0xff0000, 0xff000000.toInt()), 4, 1, 2, 1, fromAlpha = true)
        assertEquals(listOf(0, 64, 191, 255), color.map { it ushr 24 })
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

    /** Optional: `amr.bundles` is the PC's bundle folder. Its own artwork stands in for the phone's. */
    @Test
    fun anEffectTheUpdatedGameMovedIsLeftToItAndThePartStaysInUse() {
        val original = System.getProperty("amr.bundles")?.let { File(it, "arts/dynchars/char_1012_skadi2_boc#4.ab") }
        assumeTrue(original != null && original.isFile)
        val codec = TextureCodec(StockTextures(File("../app/src/main/assets/stock_pc.bin").readBytes()))
        val pc = BundleFile.read(original!!.readBytes())
        val source = SerializedFile.read(pc.serializedNodes.single().data)
        val layout = Pages(source, pc.resourceMap())
        fun own(page: Page) = layout.named.getValue(layout.names.getValue(page.id)).size == 1
        val model = layout.entries.values.first { it.spine != null && it.primary && own(it) }
        val effect = layout.entries.values.first { it.spine == null && !it.primary && it.mask == null && own(it) }
        for (page in listOf(model, effect)) {
            val obj = ParsedObject(source, source.objectByPathId(page.id)!!)
            val ref = StreamRefs.find(obj.tree!!.root, obj.value).single { it.size > 0 }
            val data = pc.resourceMap().getValue(ref.nodeName)
            for (index in ref.offset.toInt() until (ref.offset + ref.size / 2).toInt() step 16) data[index] = (data[index].toInt() xor 0x33).toByte()
        }
        /** The game after an update that keeps the texture of this page elsewhere. */
        fun without(page: Page?) = BundleFile.read(original.readBytes()).also { game ->
            val file = SerializedFile.read(game.serializedNodes.single().data)
            file.targetPlatform = 13
            if (page != null) for (obj in file.objects.filter { it.classId == ClassId.TEXTURE_2D }) {
                val parsed = ParsedObject(file, obj)
                if (parsed.name != layout.names[page.id]) continue
                parsed.value["m_Name"] = UnityString.of("moved")
                obj.data = parsed.encode()
            }
            game.serializedNodes.single().data = file.write()
        }
        val delta = BundleMerger.delta(without(null), pc, codec).delta
        assertEquals(model.ids + effect.ids, delta)
        fun merge(page: Page?) = BundleMerger.merge(without(page), listOf(MergeLayer("test", pc, delta)), codec = codec)
        assertEquals(delta, merge(null).layers.single().delta)
        assertEquals(model.ids, merge(effect).layers.single().delta)
        assertThrows(UnityFormatException::class.java) { merge(model) }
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
