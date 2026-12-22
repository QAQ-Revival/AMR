package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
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
}
