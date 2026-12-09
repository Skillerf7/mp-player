package com.mp.player.ui.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Secret Player Design System – „Aurora Pulse“
 *
 * Visuelle Identität: dunkle, immersive Musikoberfläche mit lebendigen
 * Akzenten, optional dynamisch aus Albumcover-Farben. Kein Material-Default-Look.
 */

enum class SpThemeMode {
    DARK,
    LIGHT,
    AMOLED,
    DYNAMIC
}

enum class SpAccent {
    AURORA,   // Cyan–Violet
    EMBER,    // Warm orange–magenta
    FOREST,   // Teal–green
    OCEAN,    // Deep blue
    CUSTOM
}

object SpThemePrefs {
    private const val P = "sp_theme"
    private const val KEY_MODE = "mode"
    private const val KEY_ACCENT = "accent"
    private const val KEY_PLAYER_LAYOUT = "player_layout"
    private const val KEY_REDUCE_MOTION = "reduce_motion"

    @Volatile var mode: SpThemeMode = SpThemeMode.DARK
        private set
    @Volatile var accent: SpAccent = SpAccent.AURORA
        private set
    @Volatile var playerLayout: String = "immersive"
        private set
    @Volatile var reduceMotion: Boolean = false
        private set

    /** Reactive token so Compose recomposes on theme change. */
    var revision by mutableStateOf(0)
        private set

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        mode = runCatching { SpThemeMode.valueOf(p.getString(KEY_MODE, SpThemeMode.DARK.name)!!) }
            .getOrDefault(SpThemeMode.DARK)
        accent = runCatching { SpAccent.valueOf(p.getString(KEY_ACCENT, SpAccent.AURORA.name)!!) }
            .getOrDefault(SpAccent.AURORA)
        playerLayout = p.getString(KEY_PLAYER_LAYOUT, "immersive") ?: "immersive"
        reduceMotion = p.getBoolean(KEY_REDUCE_MOTION, false)
        revision++
    }

    fun setMode(ctx: Context, m: SpThemeMode) {
        mode = m
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putString(KEY_MODE, m.name).apply()
        revision++
    }

    fun setAccent(ctx: Context, a: SpAccent) {
        accent = a
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putString(KEY_ACCENT, a.name).apply()
        revision++
    }

    fun setPlayerLayout(ctx: Context, layout: String) {
        playerLayout = layout
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putString(KEY_PLAYER_LAYOUT, layout).apply()
        revision++
    }

    fun setReduceMotion(ctx: Context, v: Boolean) {
        reduceMotion = v
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putBoolean(KEY_REDUCE_MOTION, v).apply()
        revision++
    }
}

/** Live palette driven by cover extraction (optional). */
object SpDynamicPalette {
    var primary by mutableStateOf(Color(0xFF6C8CFF))
    var secondary by mutableStateOf(Color(0xFFB388FF))
    var tertiary by mutableStateOf(Color(0xFF00E5C0))
    var surfaceTint by mutableStateOf(Color(0xFF1A1F2E))
    var active by mutableStateOf(false)

    fun applyFromRgb(r: Int, g: Int, b: Int) {
        val base = Color(r, g, b)
        primary = base.lighten(0.15f)
        secondary = base.shiftHue(40f).lighten(0.1f)
        tertiary = base.shiftHue(-50f).lighten(0.2f)
        surfaceTint = base.darken(0.75f)
        active = true
    }

    fun clear() {
        active = false
    }
}

private fun Color.lighten(f: Float): Color {
    return Color(
        red = (red + (1f - red) * f).coerceIn(0f, 1f),
        green = (green + (1f - green) * f).coerceIn(0f, 1f),
        blue = (blue + (1f - blue) * f).coerceIn(0f, 1f),
        alpha = alpha
    )
}

private fun Color.darken(f: Float): Color {
    return Color(red * (1f - f), green * (1f - f), blue * (1f - f), alpha)
}

/** Simple hue shift in RGB approximation. */
private fun Color.shiftHue(degrees: Float): Color {
    val k = degrees / 60f
    val r = red; val g = green; val b = blue
    return when {
        k >= 0 && k < 1 -> Color(r, g + (b - g) * 0f, b)
        k >= 1 && k < 2 -> Color(r * 0.85f + 0.15f, g, b * 0.9f)
        k >= 2 -> Color(r * 0.9f, g * 0.85f + 0.1f, b)
        k > -1 && k <= 0 -> Color(r, g * 0.9f, b * 0.85f + 0.1f)
        else -> Color(r * 0.9f + 0.05f, g, b * 0.95f)
    }.copy(alpha = alpha)
}

fun accentColors(accent: SpAccent): Triple<Color, Color, Color> = when (accent) {
    SpAccent.AURORA -> Triple(Color(0xFF6C8CFF), Color(0xFFB388FF), Color(0xFF00E5C0))
    SpAccent.EMBER -> Triple(Color(0xFFFF6B4A), Color(0xFFFF3D81), Color(0xFFFFC107))
    SpAccent.FOREST -> Triple(Color(0xFF26A69A), Color(0xFF66BB6A), Color(0xFFAEEA00))
    SpAccent.OCEAN -> Triple(Color(0xFF42A5F5), Color(0xFF5C6BC0), Color(0xFF26C6DA))
    SpAccent.CUSTOM -> Triple(SpDynamicPalette.primary, SpDynamicPalette.secondary, SpDynamicPalette.tertiary)
}

data class SpColors(
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val surfaceGlass: Color,
    val onBackground: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val outline: Color,
    val danger: Color,
    val success: Color
) {
    fun ambientBrush(): Brush = Brush.verticalGradient(
        listOf(background, surfaceTinted(), background)
    )

    fun surfaceTinted(): Color = surface.copy(alpha = 1f)

    fun playerGradient(): Brush = Brush.verticalGradient(
        colors = listOf(
            primary.copy(alpha = 0.35f),
            background.copy(alpha = 0.92f),
            background
        )
    )

    fun accentGlow(): Brush = Brush.radialGradient(
        colors = listOf(primary.copy(alpha = 0.45f), Color.Transparent)
    )
}

fun resolveSpColors(mode: SpThemeMode, accent: SpAccent, systemDark: Boolean): SpColors {
    val (p, s, t) = if (mode == SpThemeMode.DYNAMIC && SpDynamicPalette.active) {
        Triple(SpDynamicPalette.primary, SpDynamicPalette.secondary, SpDynamicPalette.tertiary)
    } else {
        accentColors(accent)
    }
    return when (mode) {
        SpThemeMode.LIGHT -> SpColors(
            background = Color(0xFFF4F6FB),
            surface = Color(0xFFFFFFFF),
            surfaceHigh = Color(0xFFE8ECF6),
            surfaceGlass = Color(0xCCFFFFFF),
            onBackground = Color(0xFF12141A),
            onSurface = Color(0xFF1A1D26),
            onSurfaceMuted = Color(0xFF5C6378),
            primary = p,
            secondary = s,
            tertiary = t,
            outline = Color(0xFFD0D5E2),
            danger = Color(0xFFE53935),
            success = Color(0xFF43A047)
        )
        SpThemeMode.AMOLED -> SpColors(
            background = Color(0xFF000000),
            surface = Color(0xFF0A0A0A),
            surfaceHigh = Color(0xFF161616),
            surfaceGlass = Color(0xCC0A0A0A),
            onBackground = Color(0xFFF2F2F2),
            onSurface = Color(0xFFEAEAEA),
            onSurfaceMuted = Color(0xFF9A9A9A),
            primary = p,
            secondary = s,
            tertiary = t,
            outline = Color(0xFF2A2A2A),
            danger = Color(0xFFEF5350),
            success = Color(0xFF66BB6A)
        )
        SpThemeMode.DYNAMIC -> SpColors(
            background = if (SpDynamicPalette.active) SpDynamicPalette.surfaceTint else Color(0xFF0B0E14),
            surface = Color(0xFF141A24),
            surfaceHigh = Color(0xFF1C2433),
            surfaceGlass = Color(0xB3141A24),
            onBackground = Color(0xFFF0F3FA),
            onSurface = Color(0xFFE6EAF5),
            onSurfaceMuted = Color(0xFF9AA3B8),
            primary = p,
            secondary = s,
            tertiary = t,
            outline = Color(0xFF2A3344),
            danger = Color(0xFFEF5350),
            success = Color(0xFF66BB6A)
        )
        SpThemeMode.DARK -> SpColors(
            background = Color(0xFF0B0E14),
            surface = Color(0xFF141A24),
            surfaceHigh = Color(0xFF1C2433),
            surfaceGlass = Color(0xB3141A24),
            onBackground = Color(0xFFF0F3FA),
            onSurface = Color(0xFFE6EAF5),
            onSurfaceMuted = Color(0xFF9AA3B8),
            primary = p,
            secondary = s,
            tertiary = t,
            outline = Color(0xFF2A3344),
            danger = Color(0xFFEF5350),
            success = Color(0xFF66BB6A)
        )
    }
}

val SpTypography = Typography(
    displayLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Bold, fontSize = 34.sp, letterSpacing = (-0.5).sp),
    headlineLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 28.sp),
    headlineMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 18.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 18.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 16.sp),
    titleSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 12.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.4.sp)
)

@Composable
fun SecretPlayerTheme(content: @Composable () -> Unit) {
    val rev = SpThemePrefs.revision
    val systemDark = isSystemInDarkTheme()
    val colors = resolveSpColors(SpThemePrefs.mode, SpThemePrefs.accent, systemDark)
    val scheme = if (SpThemePrefs.mode == SpThemeMode.LIGHT) {
        lightColorScheme(
            primary = colors.primary,
            secondary = colors.secondary,
            tertiary = colors.tertiary,
            background = colors.background,
            surface = colors.surface,
            onPrimary = Color.White,
            onSecondary = Color.White,
            onBackground = colors.onBackground,
            onSurface = colors.onSurface,
            surfaceVariant = colors.surfaceHigh,
            onSurfaceVariant = colors.onSurfaceMuted,
            outline = colors.outline
        )
    } else {
        darkColorScheme(
            primary = colors.primary,
            secondary = colors.secondary,
            tertiary = colors.tertiary,
            background = colors.background,
            surface = colors.surface,
            onPrimary = Color.White,
            onSecondary = Color.White,
            onBackground = colors.onBackground,
            onSurface = colors.onSurface,
            surfaceVariant = colors.surfaceHigh,
            onSurfaceVariant = colors.onSurfaceMuted,
            outline = colors.outline
        )
    }
    // Touch rev so theme changes recompose
    @Suppress("UNUSED_EXPRESSION") rev
    MaterialTheme(colorScheme = scheme, typography = SpTypography, content = content)
}

/** Access resolved SP colors from composition. */
@Composable
@ReadOnlyComposable
fun spColors(): SpColors {
    val systemDark = isSystemInDarkTheme()
    return resolveSpColors(SpThemePrefs.mode, SpThemePrefs.accent, systemDark)
}
