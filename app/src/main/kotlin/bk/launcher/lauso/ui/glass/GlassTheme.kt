package bk.launcher.lauso.ui.glass

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import bk.launcher.lauso.ControlGlassStyle
import bk.launcher.lauso.LocalRulePressColor

/** Colours belong to the scene, not to the Launcher menu's persisted material choice. */
@Immutable
internal data class GlassPalette(
    val dark: Boolean,
    val background: Color,
    val surface: Color,
    val ink: Color,
    val muted: Color,
    val primary: Color,
    val selected: Color,
    val divider: Color,
    val rim: Color,
    val ambient: Color,
    val coolLight: Color,
    val warmLight: Color,
    val roseLight: Color,
    val danger: Color,
    val success: Color,
)

private fun palette(dark: Boolean, primary: Color): GlassPalette = if (dark) {
    GlassPalette(
        dark = true,
        background = Color(ControlGlassStyle.background(dark)), surface = Color(ControlGlassStyle.surface(dark)),
        ink = Color(0xFFF0F3FA), muted = Color(0xFFB8C3D5), primary = primary,
        selected = lerp(Color(0xFF647DA7), primary, 0.18f), divider = Color(0xFF65718A),
        rim = Color(ControlGlassStyle.rim(dark)), ambient = Color(ControlGlassStyle.ambient(dark)),
        coolLight = Color(ControlGlassStyle.cool(dark)), warmLight = Color(ControlGlassStyle.warm(dark)),
        roseLight = Color(ControlGlassStyle.rose(dark)),
        danger = Color(0xFFFFB4AB), success = Color(0xFF91D4B1),
    )
} else {
    GlassPalette(
        dark = false,
        background = Color(ControlGlassStyle.background(dark)), surface = Color(ControlGlassStyle.surface(dark)),
        ink = Color(0xFF1B2638), muted = Color(0xFF4C5B70), primary = primary,
        selected = lerp(Color(0xFFBDD0F4), primary, 0.12f), divider = Color(0xFF9DADC9),
        rim = Color(ControlGlassStyle.rim(dark)), ambient = Color(ControlGlassStyle.ambient(dark)),
        coolLight = Color(ControlGlassStyle.cool(dark)), warmLight = Color(ControlGlassStyle.warm(dark)),
        roseLight = Color(ControlGlassStyle.rose(dark)),
        danger = Color(0xFF9C302B), success = Color(0xFF246744),
    )
}

internal val LocalGlassPalette = staticCompositionLocalOf { palette(false, Color(0xFF465D91)) }

@Composable
internal fun GlassTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val primary = MiuixTheme.colorScheme.primary
    val colors = remember(dark, primary) { palette(dark, primary) }
    CompositionLocalProvider(LocalGlassPalette provides colors, LocalContentColor provides colors.ink,
        LocalRulePressColor provides colors.primary) {
        content()
    }
}
