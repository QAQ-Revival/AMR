package org.qaqrevival.amr.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.ui.pages.AboutPage
import org.qaqrevival.amr.ui.pages.AccessPage
import org.qaqrevival.amr.ui.pages.AppliedPage
import org.qaqrevival.amr.ui.pages.GlobalOverlays
import org.qaqrevival.amr.ui.pages.HomePage
import org.qaqrevival.amr.ui.pages.LogsPage
import org.qaqrevival.amr.ui.pages.ModPage
import org.qaqrevival.amr.ui.pages.ModsPage
import org.qaqrevival.amr.ui.pages.OperatorPage
import org.qaqrevival.amr.ui.pages.OperatorsPage
import org.qaqrevival.amr.ui.pages.ScanFoldersPage
import org.qaqrevival.amr.ui.pages.SettingsPage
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

object MainTab {
    const val HOME = 0
    const val OPERATORS = 1
    const val MODS = 2
    const val SETTINGS = 3
}

/** State of the tab frame that its pages may change. */
@Stable
class MainChrome(tab: Int = MainTab.HOME) {
    var tab by mutableIntStateOf(tab)

    /** Set while a page shows its own bottom bar (multi-select), which replaces the tabs. */
    var barHidden by mutableStateOf(false)

    /** Set while the sheet that asks between files and a folder to import is open. */
    var importChooser by mutableStateOf(false)

    fun select(tab: Int) {
        this.tab = tab
    }

    companion object {
        val Saver: Saver<MainChrome, Int> = Saver(save = { it.tab }, restore = { MainChrome(it) })
    }
}

val LocalMainChrome = staticCompositionLocalOf { MainChrome() }

/**
 * @param startTab tab shown first.
 * @param startRoutes pages opened above the tabs at start.
 */
@Composable
fun AmrRoot(controller: AmrController, startTab: Int = MainTab.HOME, startRoutes: List<Route> = emptyList()) {
    val settings by controller.settings.collectAsState()
    AmrTheme(settings.themeMode, settings.glassEffects) {
        val backStack = rememberNavBackStack<Route>(Route.Main, *startRoutes.toTypedArray())
        val navigator = remember(backStack) { Navigator(backStack) }
        val backdrop = rememberPageBackdrop()
        val chrome = rememberSaveable(saver = MainChrome.Saver) { MainChrome(startTab) }

        CompositionLocalProvider(
            LocalAmr provides controller,
            LocalNavigator provides navigator,
            LocalRootBackdrop provides backdrop,
            LocalMainChrome provides chrome,
        ) {
            val corner = rememberNavSystemCornerRadius()
            val surface = MiuixTheme.colorScheme.surface
            val effects = remember(corner, surface) {
                NavDisplayEffects(enableCornerClip = true, cornerClipRadius = corner, dimAmount = 0.5f, backdropColor = surface)
            }
            Scaffold(containerColor = surface, contentWindowInsets = WindowInsets(0)) {
                Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
                    NavDisplay(
                        backStack = backStack,
                        modifier = Modifier.fillMaxSize(),
                        onBack = { navigator.pop() },
                        transition = NavTransitions.MiuixDefault,
                        effects = effects,
                    ) {
                        val swipe = NavSwipeDirection.LeftToRight
                        entry<Route.Main> { MainPage(chrome) }
                        entry<Route.Operator>(swipeDismiss = swipe) { OperatorPage(it.id) }
                        entry<Route.Mod>(swipeDismiss = swipe) { ModPage(it.id) }
                        entry<Route.Applied>(swipeDismiss = swipe) { AppliedPage() }
                        entry<Route.Logs>(swipeDismiss = swipe) { LogsPage() }
                        entry<Route.Access>(swipeDismiss = swipe) { AccessPage() }
                        entry<Route.ScanFolders>(swipeDismiss = swipe) { ScanFoldersPage() }
                        entry<Route.About>(swipeDismiss = swipe) { AboutPage() }
                    }
                }
                // Floating notices sit above whatever bar the page in front has at the bottom.
                val onTabs = backStack.lastOrNull() == Route.Main
                GlobalOverlays(bottomBar = if (onTabs) AmrDimens.NavBar else 0.dp)
            }
        }
    }
}

@Composable
private fun MainPage(chrome: MainChrome) {
    val backdrop = rememberPageBackdrop()
    val holder = rememberSaveableStateHolder()
    val items = listOf(
        GlassNavigationItem(symbol(MiuixIcons.Symbol.HomeScreen), stringResource(R.string.tab_home)),
        GlassNavigationItem(symbol(MiuixIcons.Symbol.Contacts), stringResource(R.string.tab_operators)),
        GlassNavigationItem(symbol(MiuixIcons.Symbol.Layers), stringResource(R.string.tab_mods)),
        GlassNavigationItem(symbol(MiuixIcons.Symbol.AppSettings), stringResource(R.string.tab_settings)),
    )
    // Back from another tab returns to the home tab before leaving the app.
    BackHandler(enabled = chrome.tab != MainTab.HOME) { chrome.select(MainTab.HOME) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
            AnimatedContent(
                targetState = chrome.tab,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                label = "tab",
            ) { current ->
                holder.SaveableStateProvider(current) {
                    when (current) {
                        MainTab.HOME -> HomePage()
                        MainTab.OPERATORS -> OperatorsPage()
                        MainTab.MODS -> ModsPage()
                        else -> SettingsPage()
                    }
                }
            }
        }
        GlassNavigationBar(
            items = items,
            selectedIndex = chrome.tab,
            onSelect = { chrome.select(it) },
            backdrop = backdrop,
            visible = !chrome.barHidden,
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        )
    }
}
