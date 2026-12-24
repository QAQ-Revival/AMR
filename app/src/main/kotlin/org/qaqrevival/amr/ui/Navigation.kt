package org.qaqrevival.amr.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.Serializable
import org.qaqrevival.amr.library.hasParts
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.gesture.PredictiveBackHandler

@Serializable
sealed interface Route : NavKey {
    @Serializable data object Main : Route
    @Serializable data class Operator(val id: String) : Route
    @Serializable data class Story(val id: String) : Route
    @Serializable data class Mod(val id: String) : Route
    /** One part of the game file [logical] and the versions mods offer of it; @param key as [org.qaqrevival.amr.library.PartSlot] has it. */
    @Serializable data class Part(val logical: String, val key: String) : Route
    /** Compare a candidate with the active version, or preview HD when [candidate] is null. */
    @Serializable data class Compare(
        val logical: String, val key: String?, val source: String, val candidate: String? = null,
        val active: Boolean = false,
    ) : Route
    /** A game file and the mods for it; @param key a [org.qaqrevival.amr.ui.Subject] key. */
    @Serializable data class Subject(val key: String) : Route
    /** @param target a [org.qaqrevival.amr.viewer.ViewerTarget]. */
    @Serializable data class Viewer(val target: String) : Route
    @Serializable data object Applied : Route
    @Serializable data object Imports : Route
    @Serializable data object Logs : Route
    @Serializable data object Access : Route
    @Serializable data object ScanFolders : Route
    @Serializable data object About : Route
}

/** A page that lists parts, and can show the page of one of them beside the list. */
private val NavKey.listsParts: Boolean
    get() = this is Route.Operator || this is Route.Story || this is Route.Subject && hasParts(key)

/**
 * The pages opened so far, [backStack], and those of them that are pages of their own on screen,
 * [shown]: with room for two [panes], a part opened from a list of parts is a pane of that list.
 * Both follow from the one stack, so turning the device keeps what is open.
 */
@Stable
class Navigator(val backStack: NavBackStack, panes: Boolean = false) {
    var panes by mutableStateOf(panes)
        private set

    val shown: NavBackStack = navBackStackOf(*onScreen().toTypedArray())

    private fun onScreen(): List<NavKey> = if (!panes) backStack.toList() else backStack.filterIndexed { i, route ->
        !(route is Route.Part && i > 0 && backStack[i - 1].listsParts)
    }

    /** Brings [shown] up to date by its end only, so pages that stay are left alone. */
    private fun sync() {
        val next = onScreen()
        val same = shown.zip(next).takeWhile { (a, b) -> a == b }.size
        while (shown.size > same) shown.removeAt(shown.lastIndex)
        shown.addAll(next.drop(same))
    }

    fun arrange(panes: Boolean) {
        if (this.panes == panes) return
        this.panes = panes
        sync()
    }

    /** The part open beside [list], where there are two panes. */
    fun partBeside(list: Route): Route.Part? =
        if (panes) backStack.getOrNull(backStack.indexOf(list) + 1) as? Route.Part else null

    /** Opens [part] from [list]: in the pane beside it if there is one, in place of the part there. */
    fun openPart(list: Route, part: Route.Part) {
        val at = backStack.indexOf(list)
        if (!panes || at < 0) return push(part)
        while (backStack.lastIndex > at) backStack.removeAt(backStack.lastIndex)
        // Beside a list further down it is not on screen, and the stack holds a page once.
        backStack.remove(part)
        backStack.add(part)
        sync()
    }

    // Only visits to catalogue entries affect the common order. Keep a
    // bounded session history and leave saved Mod order untouched.
    private val visits = linkedMapOf<String, Int>()
    private var sequence = 0
    fun recent() = visits.toMap()

    /**
     * Opens [route]. A route that is already open somewhere below is returned to instead: the
     * back stack cannot hold the same page twice, and operator ↔ mod links would otherwise
     * stack up endlessly.
     */
    fun push(route: Route) {
        val visited = when (route) {
            is Route.Subject -> route.key
            is Route.Story -> route.id
            is Route.Operator -> route.id
            else -> null
        }
        if (visited != null) {
            visits.remove(visited)
            visits[visited] = ++sequence
            if (visits.size > 200) visits.remove(visits.keys.first())
        }
        val existing = backStack.indexOf(route)
        if (existing >= 0) {
            while (backStack.lastIndex > existing) backStack.removeAt(backStack.lastIndex)
        } else {
            backStack.add(route)
        }
        sync()
    }

    /** Leaves the page in front, with the part in its second pane. */
    fun pop() {
        val pages = onScreen().size
        while (backStack.size > 1 && onScreen().size == pages) backStack.removeAt(backStack.lastIndex)
        sync()
    }

    /** Closes [route] wherever it is, e.g. the page of a mod that was just deleted. */
    fun close(route: Route) {
        val index = backStack.indexOf(route)
        if (index > 0) backStack.removeAt(index)
        sync()
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator") }

/**
 * Handles system back while [enabled]. It registers with the same dispatcher as the navigation
 * host, so a handler on a page that is covered by another page stays silent.
 */
@Composable
fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
    PredictiveBackHandler(
        enabled = enabled,
        onProgress = { events -> events.collect { } },
        onCommit = onBack,
        onCancel = {},
    )
}
