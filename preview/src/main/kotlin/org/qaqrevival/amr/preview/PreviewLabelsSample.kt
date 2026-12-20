package org.qaqrevival.amr.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.ui.AmrTheme
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.viewer.PreviewPage
import org.qaqrevival.amr.ui.viewer.PreviewTabs
import org.qaqrevival.amr.ui.viewer.fileTabLabel
import org.qaqrevival.amr.ui.viewer.outfitName
import org.qaqrevival.amr.viewer.ViewerFile
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Short naming/marker check: no bundles need decoding for these resource headers. */
@Composable
fun PreviewLabelsSample(controller: FakeController) {
    AmrTheme(ThemeMode.LIGHT, glass = false) {
        CompositionLocalProvider(LocalAmr provides controller) {
            val ids = listOf("char_002_amiya", "char_1001_amiya2", "char_1037_amiya3", "char_103_angel")
            val defaults = ids.map { outfitName(it) }
            val forms = listOf(stringResource(R.string.viewer_amiya_caster), stringResource(R.string.profession_guard), stringResource(R.string.profession_medic))
            check(defaults == forms + stringResource(R.string.content_original))
            val japanese = stringResource(R.string.voice_jp)
            val chinese = stringResource(R.string.voice_cn)
            val voices = ids.map { fileTabLabel(ViewerFile(it, "audio/sound_beta_2/voice/$it.ab", "voice", 0) { ByteArray(0) }) }
            check(voices == forms.map { "$it $japanese" } + japanese)
            val ordinaryChinese = fileTabLabel(ViewerFile("cn", "audio/sound_beta_2/voice_cn/char_103_angel.ab", "voice", 0) { ByteArray(0) })
            check(ordinaryChinese == chinese)
            val skinVoice = fileTabLabel(ViewerFile("skin", "audio/sound_beta_2/voice/char_1001_amiya2_sale#16.d143b5.ab", "voice", 0) { ByteArray(0) })
            check(skinVoice == "${controller.skin("char_1001_amiya2_sale#16")!!.name} $japanese")
            // Any operator's outfit with lines of its own is named; the tag in the file name is not part of it.
            val later = fileTabLabel(ViewerFile("later", "audio/sound_beta_2/voice_cn/char_1016_agoat2_epoque#57.e645b1.ab", "voice", 0) { ByteArray(0) })
            check(later == "后来的故事 $chinese") { later }
            check(fileTabLabel(ViewerFile("plain", "audio/sound_beta_2/voice/char_1016_agoat2.ab", "voice", 0) { ByteArray(0) }) == japanese)
            // Chapter pictures keep both numbers, and a background says that it is one.
            val scenes = listOf("avg/images/avg_0_2.ab", "avg/images/avg_2_2.ab", "avg/bg/bg_0_babel.ab").map { org.qaqrevival.amr.ui.resourceName(it) }
            check(scenes == listOf(stringResource(R.string.resource_cg, "0-2"), stringResource(R.string.resource_cg, "2-2"), stringResource(R.string.resource_scene, "0_babel"))) { "$scenes" }
            // A name card is called what the game calls it, whatever mark its file name carries.
            val card = org.qaqrevival.amr.ui.resourceName("arts/ui/namecardskin/[uc]nc_5d5_1.ab")
            check(card == controller.resources.cards.getValue("nc_5d5_1")) { card }
            // The tables spell ids in mixed case, the files in lower case; a file without a name loses the mark at least.
            val mixed = org.qaqrevival.amr.ui.resourceName("arts/ui/namecardskin/[uc]nc_as2025_bloomsoftime.ab")
            check(mixed == controller.resources.cards.getValue("nc_as2025_BloomsofTime")) { mixed }
            check(org.qaqrevival.amr.ui.resourceName("arts/ui/hometheme/[uc]tm_dungeon_1.ab") == controller.resources.themes.getValue("tm_dungeon_1"))
            check(org.qaqrevival.amr.ui.resourceName("arts/ui/namecardskin/[uc]nc_unknown_9.ab") == "nc_unknown_9")
            var selected by remember { mutableIntStateOf(0) }
            val pages = defaults.mapIndexed { i, label -> PreviewPage(ids[i], label, setOf(ids[i])) {} }
            val modded = mapOf(ids[1] to listOf(controller.mods.value.first()), ids[2] to listOf(controller.mods.value.last()))
            Column(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).padding(top = 36.dp)) {
                Text("原皮：阿米娅三形态与普通干员", Modifier.padding(12.dp))
                PreviewTabs(pages, selected, modded, { selected = it })
                Text("阿米娅语音", Modifier.padding(12.dp))
                PreviewTabs(voices.take(3).mapIndexed { i, label -> PreviewPage("voice$i", label) {} }, 0, emptyMap(), {})
                Text("其他干员语音", Modifier.padding(12.dp))
                PreviewTabs(listOf(japanese, ordinaryChinese).map { PreviewPage(it, it) {} }, 0, emptyMap(), {})
                Text("阿米娅皮肤专用语音", Modifier.padding(12.dp))
                PreviewTabs(listOf(PreviewPage("skin-voice", skinVoice) {}), 0, emptyMap(), {})
            }
        }
    }
}
