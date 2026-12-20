package org.qaqrevival.amr.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.ui.AmrTheme
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.viewer.FullscreenHost
import org.qaqrevival.amr.ui.viewer.PagesCard
import org.qaqrevival.amr.ui.viewer.PreviewChoices
import org.qaqrevival.amr.ui.viewer.PreviewPage
import org.qaqrevival.amr.ui.viewer.ZoomState
import org.qaqrevival.amr.ui.viewer.rememberOpenPreview
import org.qaqrevival.amr.ui.viewer.zoomable
import top.yukonga.miuix.kmp.basic.Text

/** Exercises the same card, nested tabs, zoom and full-screen host with lightweight stand-ins. */
class PreviewSwipeSample {
    /** What is drawn over the whole screen: one page at rest, its neighbour too while a drag turns it. */
    private val active = LinkedHashSet<String>()
    fun expect(name: String?) = check(active == setOfNotNull(name)) { "Expected $name, showing $active" }

    @Composable
    private fun panel(name: String) {
        val open = rememberOpenPreview { modifier ->
            DisposableEffect(name) {
                active += name
                onDispose { active -= name }
            }
            Box(modifier, contentAlignment = Alignment.Center) { Text(name, color = Color.White) }
        }
        Box(Modifier.fillMaxWidth().height(330.dp).background(Color.LightGray).zoomable(remember { ZoomState() }, open),
            contentAlignment = Alignment.Center) { Text(name) }
    }

    /** A page whose row of choices is longer than the screen, beside another page. */
    @Composable
    fun Long(controller: FakeController) {
        val many = List(7) { "选项 ${it + 1}" }
        AmrTheme(ThemeMode.LIGHT, glass = false) {
            CompositionLocalProvider(LocalAmr provides controller) {
                FullscreenHost {
                    Box(Modifier.padding(top = 52.dp)) {
                        PagesCard(listOf(
                            PreviewPage("many", "甲") { PreviewChoices(many) { panel(many[it]) } },
                            PreviewPage("other", "乙") { panel("乙") },
                        ))
                    }
                }
            }
        }
    }

    @Composable
    fun Content(controller: FakeController, single: Boolean = false) {
        val art = listOf("精一", "精二")
        val views = listOf("战斗正面", "战斗背面", "基建")
        AmrTheme(ThemeMode.LIGHT, glass = false) {
            CompositionLocalProvider(LocalAmr provides controller) {
                FullscreenHost {
                    Box(Modifier.padding(top = 52.dp)) {
                        if (single) {
                            val skin = listOf("立绘") + views
                            PagesCard(listOf(PreviewPage("skin", "皮肤") {
                                PreviewChoices(skin) { panel(skin[it]) }
                            }))
                        } else PagesCard(listOf(
                            PreviewPage("art", "立绘") { PreviewChoices(art) { panel(art[it]) } },
                            PreviewPage("models", "小人") { PreviewChoices(views) { panel(views[it]) } },
                        ))
                    }
                }
            }
        }
    }
}
