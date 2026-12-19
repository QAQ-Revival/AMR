package org.qaqrevival.amr

import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.qaqrevival.amr.catalog.Operator
import org.qaqrevival.amr.catalog.indexOperators
import org.qaqrevival.amr.core.AppJson
import org.qaqrevival.amr.viewer.gameBundlePatterns
import java.io.File

class OperatorResourcesTest {
    @Test
    fun amiyasFormsUseOneOwnerAndAllTheirGameFiles() {
        val operators = AppJson.parseToJsonElement(File("src/main/assets/catalog/operators.json").readText())
            .jsonObject.getValue("operators").jsonArray.map { AppJson.decodeFromJsonElement<Operator>(it) }
        val index = indexOperators(operators)
        val amiya = index.getValue("char_002_amiya")
        assertEquals(amiya, index["char_1001_amiya2"])
        assertEquals(amiya, index["char_1037_amiya3"])
        assertEquals("char_1012_skadi2", index.getValue("char_1012_skadi2").id)

        val patterns = gameBundlePatterns(amiya.resourceIds)
        for (path in listOf(
            "chararts/char_002_amiya.ab", "chararts/char_1001_amiya2.ab", "skinpack/char_1037_amiya3.ab",
            "arts/dynchars/char_1037_amiya3_sale#13.ab", "avg/characters/avg_1037_amiya3_1.ab",
            "audio/sound_beta_2/voice_cn/char_1001_amiya2.ab", "audio/sound_beta_2/voice_jp/char_1037_amiya3.ab",
        )) assertTrue(path, patterns.any { it.matches(path) })
        assertFalse(patterns.any { it.matches("avg/characters/avg_1037_amiya30_1.ab") })
        assertFalse(patterns.any { it.matches("avg/characters/avg_npc_001.ab") })
    }
}
