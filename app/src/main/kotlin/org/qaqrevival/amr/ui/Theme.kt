package org.qaqrevival.amr.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.qaqrevival.amr.core.ThemeMode
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/** Whether glass surfaces sample their background (needs RuntimeShader, Android 13+). */
val LocalGlassEnabled = compositionLocalOf { true }

@Composable
fun AmrTheme(mode: ThemeMode, glass: Boolean, content: @Composable () -> Unit) {
    val scheme = when (mode) {
        ThemeMode.SYSTEM -> ColorSchemeMode.System
        ThemeMode.LIGHT -> ColorSchemeMode.Light
        ThemeMode.DARK -> ColorSchemeMode.Dark
        ThemeMode.MONET_SYSTEM -> ColorSchemeMode.MonetSystem
        ThemeMode.MONET_LIGHT -> ColorSchemeMode.MonetLight
        ThemeMode.MONET_DARK -> ColorSchemeMode.MonetDark
    }
    val dark = isSystemInDarkTheme()
    val controller = remember(scheme, dark) { ThemeController(scheme) }
    MiuixTheme(controller = controller) {
        CompositionLocalProvider(LocalGlassEnabled provides (glass && isRuntimeShaderSupported())) {
            content()
        }
    }
}

@Composable
@ReadOnlyComposable
fun isDarkTheme(): Boolean = MiuixTheme.colorScheme.surface.luminance() < 0.5f

/** A backdrop to record page content into, or null when glass is off or unsupported. */
@Composable
fun rememberPageBackdrop(): LayerBackdrop? {
    val enabled = LocalGlassEnabled.current
    val color = MiuixTheme.colorScheme.surface
    return if (enabled) rememberLayerBackdrop(backgroundColor = color) else null
}

/** Colors the miuix scheme has no role for. */
object AmrColors {
    val Success = Color(0xFF1FA463)
    val Warning = Color(0xFFE8890C)
    val Danger = Color(0xFFE5484D)
    val Favorite = Color(0xFFFF4D6A)

    /** The dot that says something waits for an answer. */
    val Pending = Color(0xFFFFB300)

    /** Rarity 1–6, as the game tints them. */
    val Rarity = listOf(
        Color(0xFF9E9E9E), Color(0xFF9E9E9E), Color(0xFFB8C24A), Color(0xFF2FA8E8),
        Color(0xFFB77BD6), Color(0xFFF2B100), Color(0xFFFF7A1A),
    )

    fun rarity(level: Int): Color = Rarity[level.coerceIn(0, Rarity.lastIndex)]
}

/** Layout constants shared by every page. */
object AmrDimens {
    /** Horizontal page margin, the same inset miuix gives its bars and cards; half of it between columns. */
    val Page: Dp
        @Composable @ReadOnlyComposable get() = LocalPageInset.current

    /** Gap between stacked cards. */
    val Gap = 12.dp

    /** Padding inside cards that lay out their own content. */
    val Card = 16.dp

    /** Height of the floating navigation bar plus its margins. */
    val NavBar = 78.dp
}
