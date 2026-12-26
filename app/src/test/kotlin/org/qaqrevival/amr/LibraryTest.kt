package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.work.HeldImport
import org.qaqrevival.amr.work.SimilarImport
import org.qaqrevival.amr.work.ImportDecision
import org.qaqrevival.amr.library.Pieces
import org.qaqrevival.amr.library.PartRef
import org.qaqrevival.amr.library.partSlots
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import org.qaqrevival.amr.core.Hashes
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.merge.TextureReview
import org.qaqrevival.amr.unity.merge.TextureCodec
import org.qaqrevival.amr.unity.merge.BundleMerger
import org.qaqrevival.amr.unity.merge.BundleParts
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.library.ModLibrary
import java.io.File
import kotlin.io.path.createTempDirectory

/** Puts a version whose file holds [bytes] where the library keeps it, and lists it. */
internal suspend fun ModLibrary.add(info: ModInfo, bytes: ByteArray = byteArrayOf(1)): ModInfo {
    File(incoming(info.id), info.file.path).apply { parentFile!!.mkdirs(); writeBytes(bytes) }
    return store(info).also { adopt(listOf(it)) }
}

class LibraryTest {
    @Test fun openedNodesAreSharedButNeverTrustedAfterASameSizeEdit() = inLibrary { dir, library ->
        val input = File(dir, "local.ab")
        val source = ByteArray(8 shl 20)
        val bundle = BundleFile(7, "5.x.x", "2021.3.39f1", 0, mutableListOf(BundleNode("a", 4, source)), 0)
        input.writeBytes(bundle.write(0))
        val info = ModFile(input.name, size = input.length(), sha1 = Hashes.file("SHA-1", input))
        library.opened.offer(info.sha1, bundle)
        val preview = library.opened.open(input, info, true)
        assertTrue(preview.nodes.single().data === source)
        preview.nodes.single().data = ByteArray(0)
        assertTrue(library.opened.open(input, info, false).nodes.single().data === source)
        java.io.RandomAccessFile(input, "rw").use { it.seek(it.length() - 1); it.write(7) }
        assertEquals(7, library.opened.open(input, info, true).nodes.single().data.last().toInt())
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            library.opened.open(input, info, false) { error("changed cut") }
        }
        Unit
    }

    private fun version(id: String, logical: String, vararg parts: String, characters: List<String> = emptyList()) =
        ModInfo(id, id, characters = characters, file = ModFile(logical.substringAfterLast('/'), logical, sha1 = "sha-$id"), parts = parts.toList(), cut = parts.isNotEmpty())

    private fun inLibrary(block: suspend (File, ModLibrary) -> Unit) = runBlocking {
        val dir = createTempDirectory("amr-library").toFile()
        try {
            block(dir, ModLibrary(File(dir, "library"), File(dir, "parts.json")))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun everyKindOfVersionHasItsOwnPlaceByItemAndPart() = inLibrary { dir, library ->
        val amiya = "char_002_amiya"
        val expected = mapOf(
            version("a", "chararts/$amiya.ab", "art:${amiya}_1+") to "operators/$amiya/art-${amiya}_1+/a/char_002_amiya.ab",
            version("b", "audio/sound_beta_2/voice_cn/$amiya.ab") to "operators/$amiya/voice_cn/b/char_002_amiya.ab",
            version("c", "avg/characters/avg_npc_083_1.ab", "story:avg_npc_083_1") to "npcs/avg_npc_083/story-avg_npc_083_1/c/avg_npc_083_1.ab",
            version("d", "avg/characters/avg_002_amiya_1.ab", "story:avg_002_amiya_1", characters = listOf(amiya)) to "operators/$amiya/story-avg_002_amiya_1/d/avg_002_amiya_1.ab",
            version("e", "avg/imgs/avg_img_20_0.ab", "cg:20_i06") to "albums/avg_img_20_0/cg-20_i06/e/avg_img_20_0.ab",
            version("f", "avg/images/pic_rogue_6_2.ab", "cg:pic_rogue_6_2") to "pictures/pic_rogue_6_2/f/pic_rogue_6_2.ab",
            version("g", "arts/ui/namecardskin/[uc]nc_arc_1.ab") to "namecards/nc_arc_1/g/[uc]nc_arc_1.ab",
            version("h", "audio/sound_beta_2/music/m_sys.ab") to "audio/audio.sound_beta_2.music.m_sys/h/m_sys.ab",
        )
        for ((info, path) in expected) {
            library.add(info)
            assertTrue(path, File(dir, "library/$path").isFile)
        }
        library.load()
        assertEquals(expected.size, library.mods.value.size)
        library.delete(listOf("a"))
        // An item's folders go with its last version, and stay with any other.
        assertFalse(File(dir, "library/operators/$amiya/art-${amiya}_1+").exists())
        assertTrue(File(dir, "library/operators/$amiya/voice_cn/b/char_002_amiya.ab").isFile)
    }

    @Test
    fun oneVersionPerPartIsKeptAcrossARestart() = inLibrary { _, library ->
        val logical = "chararts/char_002_amiya.ab"
        library.load()
        for (info in listOf(version("a", logical, "battle:x"), version("b", logical, "battle:x"), version("c", logical, "base:x"))) library.add(info)
        library.choose(listOf("a", "c"))
        assertEquals(mapOf("a" to true, "b" to false), library.choose(listOf("b")))
        library.keep(listOf("c"))
        library.load()
        assertEquals(setOf("b", "c"), library.chosen().map { it.id }.toSet())
        assertEquals(listOf("c"), library.mods.value.filter { it.kept }.map { it.id })
        library.choose(emptyList(), listOf("b"))
        library.load()
        assertEquals(listOf("c"), library.chosen().map { it.id })
    }

    @Test
    fun previewEditsCommitTogetherAndKeepTheChoice() = inLibrary { _, library ->
        val old = library.add(version("one", "ui/a.ab").copy(previews = listOf("cover.webp", "keep.webp")))
        library.choose(listOf("one"))
        for (name in listOf("cover.webp", "keep.webp", "new.webp")) library.previewOf(old.id, name).apply { parentFile?.mkdirs(); writeText(name) }
        val updated = library.get("one")!!.info.copy(previews = listOf("new.webp", "keep.webp"))
        library.commitPreviews(library.get("one")!!.info, updated)
        assertFalse(library.previewOf("one", "cover.webp").exists())
        assertTrue(library.previewOf("one", "keep.webp").exists())
        assertTrue(runCatching { library.commitPreviews(old, old.copy(previews = emptyList())) }.isFailure)
        library.load()
        assertEquals(updated.previews, library.get("one")!!.info.previews)
        assertTrue(library.get("one")!!.inUse)
    }

    @Test fun decisionsAreCollectedOnceAndDoNotDecodeTheWholeBatch() = runBlocking {
        val pages = listOf("existing","new","both").map { id ->
            SimilarImport(id, "a.ab", "art:test", "old", id, "previous:hash") { error("unexpected load") }
        }
        val batch = HeldImport("demo", emptyList(), pages)
        assertFalse(batch.submit(listOf(null, ImportDecision.NEW, ImportDecision.BOTH)))
        assertFalse(batch.decision.isCompleted)
        assertTrue(batch.submit(ImportDecision.entries))
        assertEquals(ImportDecision.entries.toList(), batch.decision.await().values.toList())
        assertFalse(batch.submit(ImportDecision.entries))
    }

    @Test fun replacementIsRecoverableAndRetainsTheActiveSlot() = inLibrary { dir, library ->
        val logical = "chararts/char_123_test.ab"
        library.add(version("old", logical, "battle:x"), byteArrayOf(1))
        library.add(version("new", logical, "battle:x"), byteArrayOf(2))
        library.add(version("other", logical, "base:x"), byteArrayOf(3))
        library.choose(listOf("old", "other"))
        val key = library.get("old")!!.layerKey
        assertTrue(runCatching { library.archiveReplaced(key, "other") }.isFailure)
        assertTrue(library.archiveReplaced(key, "new"))
        library.load()
        assertEquals(setOf("new","other"), library.chosen().map { it.id }.toSet())
        assertEquals(null,library.get("old"))
        assertTrue(File(dir,"replaced-mods/new/char_123_test.ab").readBytes().contentEquals(byteArrayOf(1)))
    }

    @Test fun disjointVersionsPersistAndOnlyTheOverlappingVersionIsReplaced() = inLibrary { _, library ->
        val logical = "skinpack/token_10003_cgbird_bird.ab"
        fun layer(id: String, vararg ids: Long): ModInfo {
            val mod = version(id, logical)
            return mod.copy(file = mod.file.copy(delta = ids.toList(), deltaVersion = "same",
                comparisonVersion = org.qaqrevival.amr.library.COMPARISON_VERSION))
        }
        library.add(layer("witch", 1, 2))
        library.add(layer("sightseer", 3, 4))
        library.add(layer("alternative", 2, 5))
        library.add(layer("both", 1, 2, 3, 4))
        library.choose(listOf("witch", "sightseer"))
        library.load()
        assertEquals(setOf("witch", "sightseer"), partSlots(library.mods.value).single().active.map { it.id }.toSet())
        library.choose(listOf("alternative"))
        assertEquals(setOf("alternative", "sightseer"), library.chosen().map { it.id }.toSet())
        library.choose(emptyList(), listOf("alternative"))
        assertEquals("sightseer", library.chosen().single().id)
        library.choose(listOf("both"))
        assertEquals("both", library.chosen().single().id)
    }

    @Test fun partDeleteRefusesAnUnsplitRecordAndAStalePart() = inLibrary { _, library ->
        val logical = "skinpack/char_123_test.ab"
        val together = version("one", logical, "art:x", "base:x").copy(pending = true, cut = false)
        val separate = version("two", logical, "battle:x")
        library.add(together)
        library.add(separate)
        val art = PartRef(logical, "art:x")
        assertTrue(partSlots(library.mods.value, listOf(art)).single { it.ref == art }.offers.isEmpty())
        assertTrue(runCatching { library.delete(listOf("one"), art) }.isFailure)
        assertTrue(runCatching { library.delete(listOf("two"), art) }.isFailure)
        assertTrue(runCatching { library.delete(listOf("one", "two"), art) }.isFailure)
        library.load()
        assertEquals(setOf("one","two"), library.mods.value.map { it.id }.toSet())
    }

    @Test fun sameOutfitWithAlternativeBaseAnimationsKeepsOneCopyOfOtherParts() = inLibrary { _, library ->
        val root = System.getProperty("amr.bundles")?.let(::File)
        org.junit.Assume.assumeTrue(root != null && File(root,"logos-original.ab").isFile)
        val original = File(root,"logos-original.ab").readBytes()
        val logical = "skinpack/char_4133_logos.ab"
        suspend fun parts(id: String): Map<String,String> {
            val bytes = File(root,"logos-$id.ab").readBytes()
            val result = BundleMerger.delta(BundleFile.read(original), BundleFile.read(bytes))
            val source = version(id,logical)
            val file = source.file.copy(delta = result.delta.sorted())
            val plan = Pieces.plan(file,true) { BundleParts.inspect(bytes) }
            assertTrue(plan.all { it.cut && it.parts.size == 1 })
            val prints = mutableMapOf<String,String>()
            val fresh = mutableListOf<Pair<ModInfo,ByteArray>>()
            Pieces.cut(source.copy(file = file), bytes, plan) { info, slice ->
                assertEquals(info.parts, BundleParts.inspect(slice)!!.objects.keys.toList())
                prints[info.parts.single().substringBefore(':')] = info.fingerprint
                if (library.sameVersion(info) == null) fresh += info to slice
            }
            for ((info, slice) in fresh) library.add(info, slice)
            return prints
        }
        val a = parts("first")
        val b = parts("second")
        assertEquals(setOf("art","battle","base"),a.keys)
        assertEquals(a.keys, b.keys)
        assertEquals(a["art"],b["art"])
        assertEquals(a["battle"],b["battle"])
        assertTrue(a["base"] != b["base"])
        library.load()
        val versions = library.mods.value
        assertEquals(4, versions.size)
        val art = versions.single { it.info.parts.single().startsWith("art:") }
        val battle = versions.single { it.info.parts.single().startsWith("battle:") }
        library.choose(listOf(art.id, battle.id))
        library.delete(listOf(art.id), art.info.slots.single())
        library.load()
        assertEquals(listOf(battle.id), library.chosen().map { it.id })
        assertEquals(versions.map { it.id }.toSet() - art.id, library.mods.value.map { it.id }.toSet())
        assertTrue(library.mods.value.all { library.fileOf(it.info).isFile })
    }

    @Test fun boundedReviewCanStillShowLargeUncompressedArt() {
        val root = System.getProperty("amr.bundles")?.let(::File)
        org.junit.Assume.assumeTrue(root != null && File(root,"logos-first.ab").isFile)
        fun content(id: String) = BundleContents.read(BundleFile.read(File(root, "logos-$id.ab").readBytes()))
        val review = TextureReview(content("first"), content("second"), "art:char_4133_logos_ambiencesynesthesia#6",
            previewPage = { _, _ -> null })
        val page = review.options.indices.first { review.sourceSizes(it).first.first == 2380 }
        val frame = checkNotNull(review.load(page, TextureCodec { null }))
        assertTrue(frame.sampled)
        assertEquals(1190, frame.before.w)
        assertTrue(frame.before.data.contentEquals(frame.after.data))
        val hd = TextureReview(review.source, null, "art:char_4133_logos_ambiencesynesthesia#6", previewPage = { _, _ -> null })
        val fallback = checkNotNull(hd.load(hd.options.indices.first { hd.sourceSizes(it).first.first == 2380 }, TextureCodec { null }))
        assertTrue(fallback.sampled && fallback.before === fallback.after)
        assertEquals(0, fallback.factor)
    }

    @Test fun largeInlineTexturesAreReleasedOnCutAndArtIsNotDuplicated() {
        val root = System.getProperty("amr.bundles")?.let(::File)
        org.junit.Assume.assumeTrue(root != null && File(root, "cast3-game.ab").isFile && File(root,"cast3-mod.ab").isFile)
        val data = File(root, "cast3-mod.ab").readBytes()
        val opened = BundleFile.read(data)
        val diff = BundleMerger.delta(BundleFile.read(File(root, "cast3-game.ab").readBytes()), opened)
        val source = version("one", "chararts/char_286_cast3.ab")
        val file = source.file.copy(delta = diff.delta.sorted())
        val plan = Pieces.plan(file, true) { BundleParts.inspect(opened) }
        assertEquals(setOf("base", "battle"), plan.map { it.parts.single().substringBefore(':') }.toSet())
        Pieces.cut(source.copy(file = file), opened, plan) { info, slice ->
            assertTrue(opened.serializedNodes.single().data.isEmpty())
            assertEquals(info.parts, BundleParts.inspect(slice)!!.objects.keys.toList())
        }
    }

    @Test fun originalOutfitOnlyStoresChangedParts() {
        val root = System.getProperty("amr.bundles")?.let(::File)
        org.junit.Assume.assumeTrue(root != null && File(root,"ulpia-game.ab").isFile)
        val bytes = File(root,"ulpia-mod.ab").readBytes()
        val diff = BundleMerger.delta(BundleFile.read(File(root,"ulpia-game.ab").readBytes()), BundleFile.read(bytes))
        val source = version("one","chararts/char_4145_ulpia.ab")
        val file = source.file.copy(delta = diff.delta.sorted())
        val plan = Pieces.plan(file,true) { BundleParts.inspect(bytes) }
        assertEquals(4, plan.size)
        assertTrue(plan.all { it.cut && it.parts.size == 1 })
        Pieces.cut(source.copy(file = file), bytes, plan) { info, slice ->
            assertEquals(info.parts, BundleParts.inspect(slice)!!.objects.keys.toList())
        }
    }
}
