package org.qaqrevival.amr.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavKey

@Serializable
sealed interface Route : NavKey {
    @Serializable data object Main : Route
    @Serializable data class Character(val id: String) : Route
    @Serializable data class Mod(val id: String) : Route
    @Serializable data object Applied : Route
    @Serializable data object Logs : Route
    @Serializable data object Access : Route
    @Serializable data object About : Route
}

@Stable
class Navigator(val backStack: NavBackStack) {
    fun push(route: Route) {
        if (backStack.lastOrNull() != route) backStack.add(route)
    }

    fun pop() {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    fun popToRoot() {
        while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("No navigator") }
