package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.bundle.BundleFile
import org.qaqrevival.amr.viewer.part
import org.qaqrevival.amr.unity.assets.ObjectRef
import org.qaqrevival.amr.unity.assets.SpineEntry
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.spine.Animation
import org.qaqrevival.amr.unity.spine.SkeletonData
import org.qaqrevival.amr.viewer.LoadedSpine
import org.qaqrevival.amr.viewer.ViewerDecode
import org.qaqrevival.amr.viewer.animationNames
import org.qaqrevival.amr.viewer.startAnimation

class SpineSelectionTest {
    @Test
    fun battlePreviewUsesThePrefabOwnerWhenTheSkeletonIsSpelledDifferently() {
        val root = System.getProperty("amr.bundles")?.let(::File)
        val file = File(root, "chararts/char_107_liskam.ab")
        assumeTrue(root != null && file.isFile)
        val contents = BundleContents.read(BundleFile.read(file.readBytes()))
        val battle = contents.part(setOf("battle:char_107_liskam")).spines
        assertEquals(setOf(SpineRole.FRONT, SpineRole.BACK), battle.map { it.role }.toSet())
        assertEquals(2, battle.size)
        assertEquals(listOf(SpineRole.BASE), contents.part(setOf("base:char_107_liskam")).spines.map { it.role })
        assertEquals(0, contents.part(setOf("battle:char_107_other")).spines.size)
    }

    @Test
    fun distinguishPremultipliedEdgesFromStraightPagesWithBlackOrColouredPadding() {
        fun page(edge: Int, padding: Int) = IntArray(400) { if (it < 100) edge else padding }
        assertEquals(true, ViewerDecode.looksPremultiplied(page(0x40302211, 0)))
        assertEquals(false, ViewerDecode.looksPremultiplied(page(0x40E0C090, 0)))
        assertEquals(false, ViewerDecode.looksPremultiplied(page(0x40302211, 0x00E0C090)))
    }

    private fun spine(role: SpineRole, names: List<String>, selected: String = "Attack"): LoadedSpine {
        val data = SkeletonData("3.8")
        data.animations += names.map { Animation(it, emptyList(), if (it.equals("Default", true)) 0f else 1f) }
        return LoadedSpine(SpineEntry("sample", role, ObjectRef(0, 1), ObjectRef(0, 2), emptyList(), selected), data, emptyList())
    }

    @Test
    fun battleModelsListDefaultFirstButStartIdleInsteadOfThePrefabDefault() {
        for (role in listOf(SpineRole.FRONT, SpineRole.BACK)) {
            val spine = spine(role, listOf("Attack", "Default", "Idle", "Skill"), "Default")
            assertEquals(listOf("Default", "Attack", "Idle", "Skill"), animationNames(spine))
            assertEquals("Idle", startAnimation(spine))
            assertEquals(0f, spine.data.findAnimation("Default")!!.duration, 0f)
        }
    }

    @Test
    fun baseModelsPreferRelaxAndMissingIdleOrRelaxFallsBackToDefault() {
        assertEquals("Relax", startAnimation(spine(SpineRole.BASE, listOf("Attack", "Default", "Idle", "Relax"))))
        assertEquals("Default", startAnimation(spine(SpineRole.BASE, listOf("Attack", "Default", "Idle"))))
        assertEquals("Default", startAnimation(spine(SpineRole.FRONT, listOf("Attack", "Default", "Relax"))))
        assertEquals("idle", startAnimation(spine(SpineRole.BACK, listOf("default", "idle"))))
    }

    @Test
    fun dynamicArtworkRetainsItsOwnStartingAnimationAndActionOrder() {
        val spine = spine(SpineRole.DYNAMIC, listOf("Special", "Default", "Idle"), "Special")
        assertEquals("Special", startAnimation(spine))
        assertEquals(listOf("Special", "Default", "Idle"), animationNames(spine))
    }
}
