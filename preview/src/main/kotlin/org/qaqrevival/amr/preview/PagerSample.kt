package org.qaqrevival.amr.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.qaqrevival.amr.core.ThemeMode
import org.qaqrevival.amr.ui.AmrTheme
import org.qaqrevival.amr.ui.LocalAmr
import org.qaqrevival.amr.ui.PageTabs
import org.qaqrevival.amr.ui.viewer.ContentPager
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/** Checks actual measured height during a drag and a tab animation, without loading game assets. */
class PagerSample {
    private lateinit var pager: PagerState
    private var measuredHeight = 0
    private var density = 1f

    @Composable
    fun Content(controller: FakeController) {
        val state = rememberPagerState { 2 }
        val scope = rememberCoroutineScope()
        val scale = LocalDensity.current.density
        SideEffect { pager = state; density = scale }
        AmrTheme(ThemeMode.LIGHT, glass = false) {
            CompositionLocalProvider(LocalAmr provides controller) {
                LazyColumn(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface), contentPadding = PaddingValues(top = 48.dp)) {
                    item {
                        Card(Modifier.padding(horizontal = 12.dp).fillMaxWidth()) {
                            PageTabs(listOf("高页", "矮页"), state.currentPage, { scope.launch { state.animateScrollToPage(it) } })
                            ContentPager(state, Modifier.fillMaxWidth().onSizeChanged { measuredHeight = it.height }, pageSpacing = 10.dp) { page ->
                                Box(
                                    Modifier.fillMaxWidth().height((if (page == 0) 420 else 220).dp)
                                        .background(MiuixTheme.colorScheme.primary.copy(alpha = if (page == 0) 0.08f else 0.2f)),
                                    contentAlignment = Alignment.Center,
                                ) { Text(if (page == 0) "420 dp" else "220 dp") }
                            }
                        }
                    }
                    item {
                        Card(Modifier.padding(12.dp).fillMaxWidth()) {
                            Text("下方内容跟随卡片高度移动", Modifier.padding(24.dp))
                        }
                    }
                }
            }
        }
    }

    fun checkHeight(name: String, intermediate: Boolean = false) {
        val position = pager.currentPage + pager.currentPageOffsetFraction
        val expected = ((420 - 200 * position) * density).roundToInt()
        check(abs(measuredHeight - expected) <= 2) { "$name: height=$measuredHeight expected=$expected position=$position" }
        if (intermediate) check(position in 0.05f..0.95f) { "$name: expected an in-progress transition, got $position" }
        println("$name: position=$position height=$measuredHeight expected=$expected")
    }
}
