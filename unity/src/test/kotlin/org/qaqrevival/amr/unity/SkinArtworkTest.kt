package org.qaqrevival.amr.unity

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.bundle.BundleFile
import java.io.File

class SkinArtworkTest {
    @Test
    fun keepsBattleMasksOutOfSameNamedArtwork() {
        val root = System.getProperty("amr.samples")?.let(::File)
        val samples = listOf(
            "skinpack__char_1012_skadi2.ab" to "char_1012_skadi2_boc#4",
            "skinpack__char_1014_nearl2.ab" to "char_1014_nearl2_epoque#17",
        )
        assumeTrue("set -Pamr.samples to the skin samples", root != null && samples.all { File(root, it.first).isFile })
        for ((file, name) in samples) {
            val contents = BundleContents.read(BundleFile.read(File(root, file).readBytes()))
            val image = contents.images.single { it.name == name }
            assertNull("$name is a complete RGBA image, not the battle atlas", image.texture.alpha)
            assertTrue(image.primary)
            assertTrue(image.width >= 2000 && image.height >= 2000)
            val battle = contents.spines.filter { it.role in setOf(SpineRole.FRONT, SpineRole.BACK, SpineRole.BATTLE) }
            assertTrue(battle.isNotEmpty())
            assertTrue(contents.spines.none { it.role == SpineRole.OTHER })
            assertTrue("battle atlas masks must still be retained", battle.flatMap { it.pages }.any { it?.alpha != null })
            println("$file: artwork has its own alpha; battle roles=${battle.map { it.role }}")
        }
    }
}
