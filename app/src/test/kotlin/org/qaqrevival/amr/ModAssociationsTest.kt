package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.ResourceCatalog
import org.qaqrevival.amr.game.AbInfo
import org.qaqrevival.amr.game.GameIndex
import org.qaqrevival.amr.library.*
import java.io.File
import kotlin.io.path.createTempDirectory

class ModAssociationsTest {
    private val chen = Operator("char_1013_chen2", "假日威龙陈")
    private val skadi = Operator("char_1012_skadi2", "浊心斯卡蒂")
    private val roster = listOf(chen, skadi)
    private val fallback = ResourceCatalog()

    private fun portrait(key: String, name: String, stale: String) = ModInfo(
        key, key, characters = listOf(stale),
        files = listOf(ModFile("$name.ab", logical = "avg/characters/$name.ab")),
    )

    @Test
    fun catalogEditsTargetOnlyDependentsAndReplaceOldOwners() {
        val lookup = ModAssociations()
        lookup.configure(roster, fallback, null)
        val a = lookup.attach(portrait("chen", "avg_1013_spchen_1", skadi.id))
        val b = lookup.attach(portrait("b", "avg_npc_083", skadi.id))
        assertEquals(listOf(chen.id), a.characters)
        assertTrue(b.characters.isEmpty())
        val mapped = ResourceCatalog(portraitOwners = mapOf("avg_npc_083" to chen.id))
        assertEquals(setOf("b"), lookup.configure(roster, mapped, null))
        val updated = lookup.attach(b)
        assertEquals(listOf(chen.id), updated.characters)
        assertTrue(lookup.configure(roster, mapped, null).isEmpty())
        assertEquals(setOf("b"), lookup.configure(roster, fallback, null))
        assertTrue(lookup.attach(updated).characters.isEmpty())
        lookup.forget("chen")
        assertTrue(lookup.configure(listOf(skadi), fallback, null).isEmpty())
    }

    @Test
    fun unresolvedFilesBecomeReachableOnNewListingWithoutReadingBundles() = runBlocking {
        val dir = createTempDirectory("amr-lookup").toFile()
        try {
            val library = ModLibrary(File(dir, "library"), File(dir, "state.json"))
            val mod = ModInfo("later", "Later", files = listOf(ModFile("missing.ab", origin = "pack/avg_1013_spchen_1.ab")),
                warnings = listOf(ModWarning(ModWarning.UNRESOLVED)))
            val empty = GameIndex("v", null, emptyMap())
            library.configure(roster, fallback, empty)
            library.save(mod)
            library.save(portrait("other", "avg_1012_skadisp_1", chen.id))
            library.setEnabled(mapOf("other" to true))
            val other = library.get("other")
            val path = "avg/characters/avg_1013_spchen_1.ab"
            val next = GameIndex("v2", null, mapOf(path to AbInfo(path, "m", 3)))
            assertEquals(1, library.configure(roster, fallback, next))
            assertSame(other, library.get("other"))
            val fixed = library.get("later")!!.info
            assertEquals(listOf(chen.id), fixed.characters)
            assertEquals(listOf(ContentTypes.STORY), fixed.tags)
            assertEquals(path, fixed.files.single().logical)
            assertTrue(fixed.warnings.isEmpty())
            assertEquals(0, library.configure(roster, fallback, next))
            assertFalse(library.fileOf("later", mod.files.first()).exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
