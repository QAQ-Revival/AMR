package org.qaqrevival.amr.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.R
import org.qaqrevival.amr.ui.pages.AboutPage
import org.qaqrevival.amr.ui.pages.AccessPage
import org.qaqrevival.amr.ui.pages.AppliedPage
import org.qaqrevival.amr.ui.pages.CategoriesPage
import org.qaqrevival.amr.ui.pages.GlobalOverlays
import org.qaqrevival.amr.ui.pages.HomePage
import org.qaqrevival.amr.ui.pages.ImportsPage
import org.qaqrevival.amr.ui.pages.LogsPage
import org.qaqrevival.amr.ui.pages.ModPage
import org.qaqrevival.amr.ui.pages.ModsPage
import org.qaqrevival.amr.ui.pages.OperatorPage
import org.qaqrevival.amr.ui.pages.PartPage
import org.qaqrevival.amr.ui.pages.ScanFoldersPage
import org.qaqrevival.amr.ui.pages.SettingsPage
import org.qaqrevival.amr.ui.pages.StoryPage
import org.qaqrevival.amr.ui.pages.SubjectPage
import org.qaqrevival.amr.ui.pages.ViewerPage
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationRail
import top.yukonga.miuix.kmp.basic.NavigationRailDefaults
import top.yukonga.miuix.kmp.basic.NavigationRailItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Backup
import top.yukonga.miuix.kmp.icon.symbol.Desktop
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.Settings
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

    /** Set while a tab page's search covers it. */
    var searching by mutableStateOf(false)

    /** Set once the dialog of long work (an import) was put away; the home page then shows a ring that brings it back. */
    var progressHidden by mutableStateOf(false)

    /**
     * Set while what an operation left to ask (import the game's own files? keep mods that change
     * nothing?) is being asked. Unanswered questions wait behind a dot on the home page's ring.
     */
    var asking by mutableStateOf(false)

    /** What the navigation bar takes up from the bottom of the screen, margins and system bar included, as laid out. */
    var barHeight by mutableStateOf(0.dp)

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
        val panes = hasPanes()
        val navigator = remember(backStack) { Navigator(backStack, panes) }
        SideEffect { navigator.arrange(panes) }
        val stories = remember(controller) { StoryActions(controller) }
        val backdrop = rememberPageBackdrop()
        val chrome = rememberSaveable(saver = MainChrome.Saver) { MainChrome(startTab) }

        CompositionLocalProvider(
            LocalAmr provides controller,
            LocalNavigator provides navigator,
            LocalStoryActions provides stories,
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
                        backStack = navigator.shown,
                        modifier = Modifier.fillMaxSize(),
                        onBack = { navigator.pop() },
                        transition = NavTransitions.MiuixDefault,
                        effects = effects,
                    ) {
                        val swipe = NavSwipeDirection.LeftToRight
                        entry<Route.Main> { MainPage(chrome) }
                        entry<Route.Operator>(swipeDismiss = swipe) { OperatorPage(it.id) }
                        entry<Route.Mod>(swipeDismiss = swipe) { ModPage(it.id) }
                        entry<Route.Part>(swipeDismiss = swipe) { PartPage(it.logical, it.key) }
                        entry<Route.Compare> { org.qaqrevival.amr.ui.pages.TextureComparisonPage(it) }
                        entry<Route.Story>(swipeDismiss = swipe) { StoryPage(it.id) }
                        entry<Route.Subject>(swipeDismiss = swipe) { SubjectPage(it.key) }
                        entry<Route.Viewer>(swipeDismiss = swipe) { ViewerPage(it.target) }
                        entry<Route.Applied>(swipeDismiss = swipe) { AppliedPage() }
                        entry<Route.Imports>(swipeDismiss = swipe) { ImportsPage() }
                        entry<Route.Logs>(swipeDismiss = swipe) { LogsPage() }
                        entry<Route.Access>(swipeDismiss = swipe) { AccessPage() }
                        entry<Route.ScanFolders>(swipeDismiss = swipe) { ScanFoldersPage() }
                        entry<Route.About>(swipeDismiss = swipe) { AboutPage() }
                    }
                }
                stories.Dialog()
                // Floating notices sit above whatever bar the page in front has at the bottom.
                val onTabs = backStack.lastOrNull() == Route.Main && !hasRail()
                GlobalOverlays(bottomBar = if (onTabs) maxOf(chrome.barHeight, AmrDimens.NavBar) else null)
            }
        }
    }
}

@Composable
private fun MainPage(chrome: MainChrome) {
    val backdrop = rememberPageBackdrop()
    val density = LocalDensity.current
    val items = listOf(
        GlassNavigationItem(symbol(MiuixIcons.Symbol.Desktop), stringResource(R.string.tab_home)),
        GlassNavigationItem(symbol(MiuixIcons.Symbol.GridView), stringResource(R.string.tab_categories)),
        GlassNavigationItem(symbol(MiuixIcons.Symbol.Backup), stringResource(R.string.tab_mods)),
        GlassNavigationItem(symbol(MiuixIcons.Symbol.Settings), stringResource(R.string.tab_settings)),
    )
    // Back from another tab returns to the home tab before leaving the app.
    BackHandler(enabled = chrome.tab != MainTab.HOME) { chrome.select(MainTab.HOME) }
    val rail = hasRail()
    Row(Modifier.fillMaxSize()) {
        // With the room for it the tabs stand at the side: a bar as wide as a tablet is hard to reach across.
        if (rail) NavigationRail(
            header = { Icon(AmrIcons.Logo, contentDescription = null, modifier = Modifier.size(32.dp), tint = MiuixTheme.colorScheme.primary) },
            showDivider = false,
        ) {
            items.forEachIndexed { index, item ->
                NavigationRailItem(selected = chrome.tab == index, onClick = { chrome.select(index) }, icon = item.icon, label = item.label.orEmpty())
            }
        }
        val width = pageWidth() - if (rail) NavigationRailDefaults.MinWidth else 0.dp
        val side = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Start)
        Box(Modifier.weight(1f).fillMaxHeight().then(if (rail) Modifier.consumeWindowInsets(side) else Modifier)) {
            Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
                CompositionLocalProvider(LocalPageWidth provides width) { TabPages(chrome) }
            }
            if (!rail) GlassNavigationBar(
                items = items,
                selectedIndex = chrome.tab,
                onSelect = { chrome.select(it) },
                backdrop = backdrop,
                visible = !chrome.barHidden && !chrome.searching,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .onSizeChanged { chrome.barHeight = with(density) { it.height.toDp() } }
                    .fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}

@Composable
private fun TabPages(chrome: MainChrome) {
    val holder = rememberSaveableStateHolder()
    AnimatedContent(
        targetState = chrome.tab,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
        label = "tab",
    ) { current ->
        holder.SaveableStateProvider(current) {
            when (current) {
                MainTab.HOME -> HomePage()
                MainTab.OPERATORS -> CategoriesPage()
                MainTab.MODS -> ModsPage()
                else -> SettingsPage()
            }
        }
    }
}
