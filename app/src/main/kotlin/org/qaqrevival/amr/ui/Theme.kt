package org.qaqrevival.amr.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import org.qaqrevival.amr.core.ThemeMode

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
fun isDarkSurface(): Boolean = MiuixTheme.colorScheme.surface.luminance() < 0.5f

/** A backdrop to record page content into, or null when glass is off or unsupported. */
@Composable
fun rememberPageBackdrop(): LayerBackdrop? {
    val enabled = LocalGlassEnabled.current
    val color = MiuixTheme.colorScheme.surface
    return if (enabled) rememberLayerBackdrop(backgroundColor = color) else null
}

object AmrColors {
    val Success = Color(0xFF2EAD5B)
    val Warning = Color(0xFFE59A1A)
    val Danger = Color(0xFFE5484D)
    val Rarity = listOf(
        Color(0xFF9E9E9E), Color(0xFF9E9E9E), Color(0xFFDCE775), Color(0xFF4FC3F7),
        Color(0xFFCE93D8), Color(0xFFFFCA28), Color(0xFFFF9800),
    )
}
