package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.library.*
import org.qaqrevival.amr.ui.Subject
import java.io.File
import kotlin.io.path.createTempDirectory

class PartSelectionTest {
    private val art = "art:char_377_gdglow_summer#12"
    private val battle = "battle:char_377_gdglow_summer#12"
    private val base = "base:char_377_gdglow_summer#12"
    private val all = setOf(art, battle, base)
    private val logical = "skinpack/char_377_gdglow.ab"
    private val file = ModFile(logical, logical, sha1 = "abc")
    private fun mod(id: String, state: ModState = ModState()) =
        LibraryMod(ModInfo(id, id, files = listOf(file)), state)

    @Test
    fun choosingOneVersionPreservesSiblingPartsAndRevertingClearsDraft() {
        val old = PartVersion(mod("a", ModState(enabled = true)), PartOption(art), all)
        val fresh = PartVersion(mod("b"), PartOption(art), all)
        val offers = listOf(old, fresh)
        val chosen = selectPart(emptyMap(), offers, fresh, true)
        assertEquals(setOf(battle, base), chosen["a"])
        assertEquals(setOf(art), chosen["b"])
        assertTrue(selectPart(chosen, offers, old, true).isEmpty())
        val partial = listOf(mod("a", ModState(true, parts = chosen["a"])), mod("b", ModState(true, parts = chosen["b"])))
        assertFalse(Subject(logical, logical, ContentTypes.SKIN, partial).stacked)
        assertTrue(Subject(logical, logical, ContentTypes.SKIN, partial + old.mod).stacked)
    }

    @Test
    fun aPickTakesEffectAsOneChangeAndRestoringLeavesOtherPartsAlone() {
        val whole = PartVersion(mod("a", ModState(enabled = true)), PartOption(art, setOf(art, battle)), all)
        val wholeBase = PartVersion(whole.mod, PartOption(base), all)
        val other = PartVersion(mod("b"), PartOption(battle), setOf(battle))
        val versions = listOf(whole, wholeBase, other)
        val slots = partSlots(versions)
        // The mod that changed an object two parts share offers both of them as one version.
        val battleSlot = slots.single { it.key == battle }
        assertEquals(listOf("a", "b"), battleSlot.offers.map { it.mod.id })
        assertEquals(listOf(whole), battleSlot.selected)
        val picked = partChanges(versions, other, true)
        assertEquals(setOf(base), picked["a"]!!.keys)
        assertEquals(setOf(battle), picked["b"]!!.keys)
        assertEquals("abc", picked["b"]!!.fileSha1)
        val restored = restoreChanges(versions, listOf(battleSlot))
        assertEquals(mapOf("a" to setOf(base)), restored.mapValues { it.value.keys })
        assertTrue(restoreChanges(versions, listOf(PartSlot(logical, battle, listOf(other)))).isEmpty())
    }

    @Test
    fun ofSeveralInUseTheLastLaidOnShowsAndKeepingOneLeavesTheOthersTheirOtherParts() {
        val first = mod("a", ModState(enabled = true, priority = 1))
        val second = mod("b", ModState(enabled = true, priority = 2))
        val versions = listOf(art, battle, base).flatMap { key -> listOf(PartVersion(first, PartOption(key), all), PartVersion(second, PartOption(key), all)) }
        val slots = partSlots(versions)
        assertTrue(slots.all { it.conflicting })
        assertEquals(listOf("b", "b", "b"), slots.map { it.effective!!.mod.id })
        // The older one is kept for the artwork alone; the newer keeps the models.
        val keep = keepChanges(versions, listOf(slots.single { it.key == art }.offers.first { it.mod.id == "a" }))
        assertEquals(mapOf("b" to setOf(battle, base)), keep.mapValues { it.value.keys })
        // What a change was worked out from goes with it, to be refused once the mod has moved on.
        assertEquals(all, keep.getValue("b").from)
        assertTrue(keepChanges(versions, emptyList()).isEmpty())
    }

    @Test
    fun changedSharedObjectsBindTheAffectedPartsTogether() {
        val groups = groupParts(mapOf(art to setOf(1L, 2L), battle to setOf(2L, 3L), base to setOf(4L)))
        assertEquals(2, groups.size)
        assertEquals(setOf(art, battle), groups.first { art in it.linked }.linked)
    }

    @Test
    fun selectedKeysSurviveRestartAndAnExplicitWholeToggleClearsTheMask() = runBlocking {
        val root = createTempDirectory("amr-parts").toFile()
        try {
            val library = ModLibrary(File(root, "library"), File(root, "states.json"))
            library.save(mod("a").info)
            library.setStates(mapOf("a" to { it.copy(enabled = true, parts = setOf(art, battle)) }))
            library.load()
            assertEquals(setOf(art, battle), library.get("a")!!.state.parts)
            assertEquals("a:abc:$art|$battle", library.get("a")!!.layerKey(file))
            library.setEnabled(mapOf("a" to true))
            assertNull(library.get("a")!!.state.parts)
            assertEquals("a:abc", library.get("a")!!.layerKey(file))
        } finally {
            root.deleteRecursively()
        }
    }
}
