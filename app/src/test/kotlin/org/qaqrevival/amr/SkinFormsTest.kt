package org.qaqrevival.amr

import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.skinByName
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.unity.assets.BundleContents
import org.qaqrevival.amr.unity.assets.SpineRole
import org.qaqrevival.amr.unity.bundle.BundleFile
import java.io.File

class SkinFormsTest {
    private val skin by lazy {
        AppJson.parseToJsonElement(File("src/main/assets/catalog/operators.json").readText()).jsonObject.getValue("operators").jsonArray
            .map { AppJson.decodeFromJsonElement<Operator>(it) }.flatMap { it.skins }.single { it.id == "char_1041_angel2@iteration#6" }
    }
    private val names by lazy { (skin.aliases + skin.id.lowercase()).associateWith { skin } }

    @Test
    fun specialArtworkNamesResolveToTheSameOutfit() {
        assertSame(skin, names.skinByName("char_1041_angel2_iteration#6_sp"))
        assertSame(skin, names.skinByName("sp_dyn_illust_char_1041_angel2_iteration#6"))
        assertSame(skin, names.skinByName("CHAR_1041_ANGEL2_ITERATION#6_SP"))
        assertEquals("exact", mapOf("look" to "base", "look_sp" to "exact").skinByName("look_sp"))
    }

    @Test
    fun bothRealFormsRemainArtworkAndKeepTheirCameraBounds() {
        val samples = System.getProperty("amr.bundles")?.let(::File)
        val dynamicFile = samples?.resolve("arts__dynchars__char_1041_angel2_iteration#6.ab")
        val skinFile = samples?.resolve("skinpack__char_1041_angel2.ab")
        assumeTrue("set -Pamr.bundles to the two form samples", dynamicFile?.isFile == true && skinFile?.isFile == true)

        val dynamic = BundleContents.read(BundleFile.read(dynamicFile!!.readBytes()))
        val forms = dynamic.spines.filter { it.role == SpineRole.DYNAMIC }
        assertEquals(2, forms.size)
        assertEquals(setOf("char_1041_angel2_iteration#6", "char_1041_angel2_iteration#6_sp"), forms.map { it.subject }.toSet())
        forms.forEach { assertNotNull(it.view); assertSame(skin, names.skinByName(it.subject)) }
        assertTrue(dynamic.spines.none { it.role in setOf(SpineRole.FRONT, SpineRole.BACK, SpineRole.BASE, SpineRole.OTHER) })
        assertEquals(1, dynamic.spines.count { it.role == SpineRole.PORTRAIT })

        val pictures = BundleContents.read(BundleFile.read(skinFile!!.readBytes())).images.filter { it.primary }
        assertEquals(2, pictures.size)
        pictures.forEach { assertSame(skin, names.skinByName(it.name)) }
    }
}
