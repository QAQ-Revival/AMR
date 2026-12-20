package org.qaqrevival.amr

import org.junit.Assert.*
import org.junit.Test
import org.qaqrevival.amr.engine.AppliedBundle
import org.qaqrevival.amr.engine.AppliedState
import org.qaqrevival.amr.library.LibraryMod
import org.qaqrevival.amr.library.ModInfo
import org.qaqrevival.amr.library.ModFile
import org.qaqrevival.amr.library.ModState
import org.qaqrevival.amr.ui.*

class ConflictStateTest {
    private val path = "skinpack/test.ab"
    private fun mod(id: String, logical: String = path) = LibraryMod(ModInfo(id, id, files = listOf(ModFile(logical, logical = logical, sha1 = "hash"))), ModState(enabled = true))
    private fun record(logical: String = path, ids: List<String> = listOf("old", "new", "safe")) = AppliedBundle(
        logical, logical, "original", 1, outputMd5 = "output", outputSize = 2,
        layers = ids.map { "$it:hash" }, versionId = "v1", appliedAt = 1,
        conflicts = listOf("overlap"), conflictMods = listOf("old", "new"), activeMods = listOf("new", "safe"),
    )

    @Test
    fun showsOnlyRelevantConflictsAndDistinguishesTheAppliedWinner() {
        val mods = listOf(mod("old"), mod("new"), mod("safe"), mod("other", "chararts/other.ab"))
        val state = AppliedState(bundles = mapOf(path to record(), "chararts/other.ab" to record("chararts/other.ab", listOf("other")).copy(conflicts = emptyList(), conflictMods = emptyList(), activeMods = listOf("other"))))
        val groups = conflictGroups(mods, state, listOf(path))
        assertEquals(listOf(path), groups.keys.toList())
        assertEquals(listOf("old", "new"), groups.getValue(path).map { it.id })
        assertEquals(ModStatus.OVERRIDDEN, statusOf(mods[0], state, null))
        assertEquals(ModStatus.ACTIVE, statusOf(mods[1], state, null))
        assertTrue(hasConflict(mods[0], state))
        assertTrue(hasConflict(mods[1], state))
        assertFalse(hasConflict(mods[2], state))
        assertTrue(conflictGroups(mods.map { if (it.id == "old") it.copy(state = it.state.copy(enabled = false)) else it }, state).isEmpty())
    }

    @Test
    fun selectionIsExclusiveAndDoesNotWriteUntilSaved() {
        val old = mod("old")
        val newest = mod("new")
        val groups = mapOf(path to listOf(old, newest))
        assertEquals(mapOf("old" to true, "new" to true), initialModSelection(groups, false))
        val draft = initialModSelection(groups, true).toMutableMap()
        assertEquals(mapOf("old" to false, "new" to true), draft)
        selectModForFiles(draft, groups, "old", true)
        assertEquals(mapOf("old" to true, "new" to false), draft)
        assertTrue(old.enabled && newest.enabled)
        selectModForFiles(draft, groups, "old", false)
        assertTrue(draft.values.none { it })
    }

    @Test
    fun oldAppliedRecordsStillShowAConflictAndTheLastLayerAsWinner() {
        val state = AppliedState(bundles = mapOf(path to record(ids = listOf("old", "new")).copy(conflictMods = null, activeMods = null)))
        assertEquals(ModStatus.OVERRIDDEN, statusOf(mod("old"), state, null))
        assertEquals(ModStatus.ACTIVE, statusOf(mod("new"), state, null))
        assertEquals(2, conflictGroups(listOf(mod("old"), mod("new")), state).getValue(path).size)
    }
}
