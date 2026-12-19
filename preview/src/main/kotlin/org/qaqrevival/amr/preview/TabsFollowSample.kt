package org.qaqrevival.amr.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.ui.AmrTheme
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.PageScaffold
import org.qaqrevival.amr.ui.viewer.ContentPager
import org.qaqrevival.amr.ui.viewer.PreviewPage
import org.qaqrevival.amr.ui.viewer.PreviewTabs
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Exercises off-screen selection under the real collapsing header, with lightweight content. */
class TabsFollowSample {
    private lateinit var pager: PagerState
    private lateinit var scope: CoroutineScope

    @Composable
    fun Content(controller: FakeController) {
        val pages = remember { (1..6).map { PreviewPage("page$it", "第 $it 组游戏资源", setOf("page$it")) {} } }
        val state = rememberPagerState { pages.size }
        val coroutineScope = rememberCoroutineScope()
        SideEffect { pager = state; scope = coroutineScope }
        AmrTheme(ThemeMode.LIGHT, glass = true) {
            CompositionLocalProvider(LocalAmr provides controller) {
                PageScaffold(
                    title = "资源预览", subtitle = "游戏内资源", onBack = {},
                    pinned = {
                        PreviewTabs(
                            pages, state.currentPage,
                            pages.take(2).associate { it.key to listOf(controller.mods.value.first()) },
                            { index -> coroutineScope.launch { state.animateScrollToPage(index) } },
                            Modifier.padding(bottom = 8.dp),
                        )
                    },
                ) { padding, modifier ->
                    ContentPager(state, modifier, key = { pages[it].key }, matchContentHeight = false) { page ->
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                            item {
                                Box(Modifier.fillMaxWidth().height(1200.dp).background(MiuixTheme.colorScheme.primary.copy(alpha = 0.03f))) {
                                    Text("第 ${page + 1} 页内容", Modifier.padding(24.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun checkPage(expected: Int) {
        check(pager.currentPage == expected) { "expected page $expected, got ${pager.currentPage}" }
        println("Selected content page $expected")
    }

    fun selectFirst() { scope.launch { pager.animateScrollToPage(0) } }
}
