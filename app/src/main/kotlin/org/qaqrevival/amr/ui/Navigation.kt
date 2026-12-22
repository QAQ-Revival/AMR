package org.qaqrevival.amr.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavKey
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

@Stable
class Navigator(val backStack: NavBackStack) {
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
    }

    fun pop() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    /** Closes [route] wherever it is, e.g. the page of a mod that was just deleted. */
    fun close(route: Route) {
        val index = backStack.indexOf(route)
        if (index > 0) backStack.removeAt(index)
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
