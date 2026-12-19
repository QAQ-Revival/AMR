package org.qaqrevival.amr.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.qaqrevival.amr.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import org.qaqrevival.amr.AmrApplication
import org.qaqrevival.amr.ExternalRequest
import org.qaqrevival.amr.ui.pages.CharacterPage
import org.qaqrevival.amr.ui.pages.CharactersPage
import org.qaqrevival.amr.ui.pages.HomePage
import org.qaqrevival.amr.ui.pages.AccessPage
import org.qaqrevival.amr.ui.pages.AppliedPage
import org.qaqrevival.amr.ui.pages.AboutPage
import org.qaqrevival.amr.ui.pages.GlobalOverlays
import org.qaqrevival.amr.ui.pages.LogsPage
import org.qaqrevival.amr.ui.pages.ModPage
import org.qaqrevival.amr.ui.pages.ModsPage
import org.qaqrevival.amr.ui.pages.SettingsPage
import org.qaqrevival.amr.ui.pages.rememberImportLauncher
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AppSettings
import top.yukonga.miuix.kmp.icon.symbol.Contacts
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavTransitions
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Lets pages switch the main tab (e.g. Home → MOD list). */
class MainTabs(val select: (Int) -> Unit)

val LocalMainTabs = staticCompositionLocalOf { MainTabs {} }

@Composable
fun AmrRoot(requests: SharedFlow<ExternalRequest>) {
    val graph = AmrApplication.graph
    val settings by graph.settings.settings.collectAsState()
    AmrTheme(settings.themeMode, settings.glassEffects) {
        val backStack = rememberNavBackStack<Route>(Route.Main)
        val navigator = remember(backStack) { Navigator(backStack) }
        val importLauncher = rememberImportLauncher()

        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            graph.scope.launch {
                graph.games.refresh()
                graph.operations.checkForUpdates()
                graph.appUpdates.check()
            }
        }
        LaunchedEffect(requests) {
            requests.collect { request ->
                when (request) {
                    ExternalRequest.PickImport -> importLauncher()
                    ExternalRequest.Repair -> graph.operations.repair()
                    ExternalRequest.Launch -> graph.operations.launchGame()
                }
            }
        }

        CompositionLocalProvider(LocalNavigator provides navigator) {
            val corner = rememberNavSystemCornerRadius()
            val surface = MiuixTheme.colorScheme.surface
            val effects = remember(corner, surface) {
                NavDisplayEffects(enableCornerClip = true, cornerClipRadius = corner, dimAmount = 0.5f, backdropColor = surface)
            }
            Scaffold(containerColor = Color.Transparent, contentWindowInsets = WindowInsets(0)) {
                NavDisplay(
                    backStack = backStack,
                    modifier = Modifier.fillMaxSize(),
                    onBack = { navigator.pop() },
                    transition = NavTransitions.MiuixDefault,
                    effects = effects,
                ) {
                    val swipe = NavSwipeDirection.LeftToRight
                    entry<Route.Main> { MainPager(importLauncher) }
                    entry<Route.Character>(swipeDismiss = swipe) { CharacterPage(it.id) }
                    entry<Route.Mod>(swipeDismiss = swipe) { ModPage(it.id) }
                    entry<Route.Applied>(swipeDismiss = swipe) { AppliedPage() }
                    entry<Route.Logs>(swipeDismiss = swipe) { LogsPage() }
                    entry<Route.Access>(swipeDismiss = swipe) { AccessPage() }
                    entry<Route.About>(swipeDismiss = swipe) { AboutPage() }
                }
                GlobalOverlays()
            }
        }
    }
}

@Composable
private fun MainPager(importLauncher: () -> Unit) {
    val pager = rememberPagerState(pageCount = { 4 })
    val scope = rememberCoroutineScope()
    val backdrop = rememberPageBackdrop()
    var selected by remember { mutableStateOf(0) }
    LaunchedEffect(pager.currentPage) { selected = pager.currentPage }
    val tabs = MainTabs { index -> selected = index; scope.launch { pager.animateScrollToPage(index) } }
    val items = listOf(
        GlassNavigationItem(symbol(MiuixIcons.Symbol.HomeScreen), stringResource(R.string.tab_home)),
        GlassNavigationItem(symbol(MiuixIcons.Symbol.Contacts), stringResource(R.string.tab_operators)),
        GlassNavigationItem(symbol(MiuixIcons.Symbol.Layers), stringResource(R.string.tab_mods)),
        GlassNavigationItem(symbol(MiuixIcons.Symbol.AppSettings), stringResource(R.string.tab_settings)),
    )
    // Back from another tab returns to the home tab before leaving the app.
    BackHandler(enabled = selected != 0) { tabs.select(0) }
    CompositionLocalProvider(LocalMainTabs provides tabs) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
                HorizontalPager(state = pager, userScrollEnabled = false, beyondViewportPageCount = 1, modifier = Modifier.fillMaxSize()) { page ->
                    when (page) {
                        0 -> HomePage(importLauncher)
                        1 -> CharactersPage()
                        2 -> ModsPage(importLauncher)
                        else -> SettingsPage()
                    }
                }
            }
            GlassNavigationBar(
                items = items,
                selectedIndex = selected,
                onSelect = { tabs.select(it) },
                backdrop = backdrop,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}

/** Space the floating navigation bar takes at the bottom of main pages. */
val NavBarSpace = 84.dp
