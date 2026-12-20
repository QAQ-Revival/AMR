package org.qaqrevival.amr.unity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.bundle.BundleFile
import java.io.File

class StoryPortraitTest {
    private fun portrait(name: String): BundleContents {
        val file = System.getProperty("amr.samples")?.let { File(it, "avg__characters__$name.ab") }?.takeIf { it.isFile }
            ?: System.getProperty("amr.bundles")?.let { File(it, "avg/characters/$name.ab") }?.takeIf { it.isFile }
        assumeTrue("set -Pamr.samples or -Pamr.bundles with $name.ab", file != null)
        return BundleContents.read(BundleFile.read(file!!.readBytes()))
    }

    @Test
    fun nianWholePortraitsUseExpressionNumbersWithoutDependingOnTheirPrefix() {
        val contents = portrait("char_2014_nian_1")
        val set = contents.faces.single()
        assertEquals((1..5).map(Int::toString), set.faces.map { it.label })
        assertTrue(set.faces.all { it.wholeBody && it.image.texture.alpha != null })
        assertSame(set.body, set.faces.first().image)
        assertEquals(5, set.faces.map { it.image.texture.color }.distinct().size)
        assertTrue(contents.images.isEmpty())
    }

    @Test
    fun nianOverlayPortraitKeepsItsBodyAndFacePlacement() {
        val contents = portrait("avgnew_2014_nian_1")
        val set = contents.faces.single()
        assertEquals("avgnew_2014_nian_1\$1", set.body.name)
        assertEquals((1..8).map(Int::toString), set.faces.map { it.label })
        assertTrue(set.faces.none { it.wholeBody })
        assertEquals(73f, set.width, 0f)
        assertEquals(84f, set.height, 0f)
        assertTrue(contents.images.isEmpty())
    }

    @Test
    fun legacyFacesUseTheBodyPlacementAndSharedAlpha() {
        val contents = portrait("avg_421_laplum_1")
        val set = contents.faces.single()
        assertEquals("avg_421_laplum_1", set.body.name)
        assertEquals(1024, set.body.width)
        assertEquals(1024, set.body.height)
        assertEquals(540f, set.x, 0f)
        assertEquals(153f, set.y, 0f)
        assertEquals(100f, set.width, 0f)
        assertEquals(111f, set.height, 0f)
        assertEquals((1..7).map(Int::toString), set.faces.map { it.label })
        assertTrue(set.faces.none { it.wholeBody })
        val alpha = set.faces.map { it.image.texture.alpha }.distinct().single()
        assertNotNull(alpha)
        assertNotNull(set.body.texture.alpha)
        assertTrue(contents.images.isEmpty())
    }

    @Test
    fun wholePortraitExpressionsKeepTheFirstPicture() {
        val contents = portrait("avg_1012_skadisp_1")
        val set = contents.faces.single()
        assertEquals((1..8).map(Int::toString), set.faces.map { it.label })
        assertEquals((1..8).map { "avg_1012_skadisp_$it" }, set.faces.map { it.image.name })
        assertTrue(set.faces.all { it.wholeBody && it.image.texture.alpha != null })
        assertSame(set.body, set.faces.first().image)
        assertTrue(contents.images.isEmpty())
    }

    @Test
    fun groupedPortraitsKeepTheirOverlayAndWholeBodyExpressions() {
        val contents = portrait("avg_4014_lunacu_1")
        assertEquals(listOf("1", "2"), contents.faces.map { it.label })
        for (set in contents.faces) {
            assertEquals("avg_4014_lunacu_1\$${set.label}", set.body.name)
            assertEquals((1..10).map(Int::toString), set.faces.map { it.label })
            assertEquals(listOf("5", "6", "7"), set.faces.filter { it.wholeBody }.map { it.label })
            assertTrue(set.width > 0 && set.height > 0)
        }
        assertTrue(contents.images.isEmpty())
    }
}
