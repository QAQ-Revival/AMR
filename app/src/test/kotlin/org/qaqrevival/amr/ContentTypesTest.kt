package org.qaqrevival.amr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.qaqrevival.amr.library.ContentTypes
import org.qaqrevival.amr.library.ModFile

/** Bundle paths as the Android client lists them in `hot_update_list.json`. */
class ContentTypesTest {
    @Test
    fun classifiesByGamePath() {
        val expected = mapOf(
            "chararts/char_002_amiya.ab" to ContentTypes.ORIGINAL,
            "skinpack/char_002_amiya.ab" to ContentTypes.SKIN,
            "arts/dynchars/char_003_kalts_boc#6.ab" to ContentTypes.DYNAMIC,
            "arts/dynchars/effect.ab" to ContentTypes.EFFECT,
            "audio/sound_beta_2/voice_cn/char_002_amiya.ab" to ContentTypes.VOICE,
            "audio/sound_beta_2/music/m_sys_title.ab" to ContentTypes.MUSIC,
            "audio/sound_beta_2/avg_se_0.ab" to ContentTypes.SOUND,
            "charpack/char_002_amiya.ab" to ContentTypes.CHIBI,
            "avg/characters/char_002_amiya_1.ab" to ContentTypes.STORY,
            "avg/backgrounds/77_g6_funeralhome.ab" to ContentTypes.CG,
            "arts/ui/hometheme/common.ab" to ContentTypes.HOME,
            "battle/enm_pfb_0.ab" to ContentTypes.ENEMY,
            "spritepack/ui_char_avatar_7.ab" to ContentTypes.UI,
            "scenes/activities/a001/level_a001_01.ab" to ContentTypes.OTHER,
        )
        for ((path, type) in expected) assertEquals(path, type, ContentTypes.classify(path))
        assertEquals(ContentTypes.OTHER, ContentTypes.classify(null))
    }

    @Test
    fun namesVoiceFolderAndOrdersTypes() {
        assertEquals("voice", ContentTypes.voiceFolder("audio/sound_beta_2/voice/char_002_amiya.ab"))
        assertEquals("voice_custom", ContentTypes.voiceFolder("audio/sound_beta_2/voice_custom/char_010_chen_cn_topolect.ab"))
        assertNull(ContentTypes.voiceFolder("skinpack/char_002_amiya.ab"))
        val files = listOf("arts/dynchars/char_002_amiya_2.ab", "skinpack/char_002_amiya.ab", "skinpack/char_103_angel.ab").map { ModFile(path = it, logical = it) }
        assertEquals(listOf(ContentTypes.SKIN, ContentTypes.DYNAMIC), ContentTypes.of(files))
    }
}
