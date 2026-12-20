package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.library.FileKind
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.library.ModLibrary
import org.qaqrevival.amr.library.ModState
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.unity.bundle.BundleNode
import org.qaqrevival.amr.unity.compress.CompressionType
import java.io.File
import kotlin.io.path.createTempDirectory

class LibraryCompatibilityTest {
    @Test
    fun oldRawBundlesBecomePreviewableWithoutRewritingDataOrSwitches() = runBlocking {
        val dir = createTempDirectory("amr-library-compat").toFile()
        try {
            val library = ModLibrary(File(dir, "library"), File(dir, "state.json"))
            val bundle = ModFile("avg/characters/story.ab", logical = "avg/characters/story.ab", kind = FileKind.RAW)
            val raw = ModFile("other.ab", logical = "ui/other.ab", kind = FileKind.RAW)
            val info = ModInfo("old", "Old", description = "Keep this", files = listOf(bundle, raw))
            library.store(info)
            library.fileOf(info.id, bundle).apply {
                parentFile.mkdirs()
                writeBytes(BundleFile(6, "5.x.x", "2019.4.0f1", 0x43, mutableListOf(BundleNode("data", 0, byteArrayOf(1, 2))), CompressionType.LZ4).write())
            }
            library.fileOf(info.id, raw).writeText("ordinary raw data")
            val state = ModState(enabled = true, priority = 9, favorite = true, kept = true)
            library.setStates(mapOf(info.id to { state }))
            val metadata = File(library.dir(info.id), "mod.json").readText()

            library.load()

            val loaded = library.get(info.id)!!
            assertEquals(listOf(FileKind.BUNDLE, FileKind.RAW), loaded.info.files.map { it.kind })
            assertEquals(state, loaded.state)
            assertEquals(metadata, File(library.dir(info.id), "mod.json").readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun previewEditsCommitTogetherAndKeepSwitches() = runBlocking {
        val dir = createTempDirectory("amr-preview-edits").toFile()
        try {
            val library = ModLibrary(File(dir, "library"), File(dir, "state.json"))
            val old = ModInfo("one", "Name", previews = listOf("cover.webp", "keep.webp"))
            library.save(old)
            library.setEnabled(mapOf("one" to true))
            val before = library.get("one")!!.state
            for (name in listOf("cover.webp", "keep.webp", "new.webp")) {
                library.previewOf(old.id, name).apply { parentFile?.mkdirs(); writeText(name) }
            }
            val updated = old.copy(previews = listOf("new.webp", "keep.webp"))
            library.commitPreviews(old, updated)
            assertFalse(library.previewOf("one", "cover.webp").exists())
            assertTrue(library.previewOf("one", "keep.webp").exists())
            assertTrue(runCatching { library.commitPreviews(old, old.copy(previews = emptyList())) }.isFailure)
            library.load()
            assertEquals(updated, library.get("one")!!.info)
            assertEquals(before, library.get("one")!!.state)
            library.commitPreviews(updated, updated.copy(previews = emptyList()))
            library.load()
            assertTrue(library.get("one")!!.info.previews.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun savedSwitchChangesKeepPriorityAndPersistTogether() = runBlocking {
        val dir = createTempDirectory("amr-switches").toFile()
        try {
            val library = ModLibrary(File(dir, "library"), File(dir, "state.json"))
            for (id in listOf("a", "b", "c")) library.store(ModInfo(id, id))
            library.load()
            library.setStates(mapOf("a" to { ModState(enabled = true, priority = 7, favorite = true, kept = true) }))

            library.setEnabled(mapOf("a" to false, "b" to true, "c" to true))
            library.load()

            assertFalse(library.get("a")!!.enabled)
            assertEquals(ModState(false, 7, true, true), library.get("a")!!.state)
            assertTrue(library.get("b")!!.enabled)
            assertTrue(library.get("c")!!.enabled)
            assertEquals(8, library.get("b")!!.state.priority)
            assertEquals(8, library.get("c")!!.state.priority)
        } finally {
            dir.deleteRecursively()
        }
    }
}
