package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class LiquidGlassPalette(
    val isDark: Boolean,
    val canvasTop: Color,
    val canvasMid: Color,
    val canvasBottom: Color,
    val orbSky: Color,
    val orbViolet: Color,
    val orbAqua: Color,
    val glassFillTop: Color,
    val glassFillBottom: Color,
    val glassElevatedTop: Color,
    val glassElevatedBottom: Color,
    val rimBright: Color,
    val rimSoft: Color,
    val causticHighlight: Color,
    val overlayVeilTop: Color,
    val overlayVeilBottom: Color,
    val statusActive: Color,
    val statusWarning: Color
)

private val LightLiquidGlass = LiquidGlassPalette(
    isDark = false,
    canvasTop = LightCanvasTop,
    canvasMid = LightCanvasMid,
    canvasBottom = LightCanvasBottom,
    orbSky = LightOrbSky,
    orbViolet = LightOrbViolet,
    orbAqua = LightOrbAqua,
    glassFillTop = LightGlassFillTop,
    glassFillBottom = LightGlassFillBottom,
    glassElevatedTop = LightGlassElevatedTop,
    glassElevatedBottom = LightGlassElevatedBottom,
    rimBright = LightGlassRimBright,
    rimSoft = LightGlassRimSoft,
    causticHighlight = LightGlassCaustic,
    overlayVeilTop = LightOverlayVeilTop,
    overlayVeilBottom = LightOverlayVeilBottom,
    statusActive = GlassActiveGreen,
    statusWarning = GlassWarningAmber
)

private val DarkLiquidGlass = LiquidGlassPalette(
    isDark = true,
    canvasTop = DarkCanvasTop,
    canvasMid = DarkCanvasMid,
    canvasBottom = DarkCanvasBottom,
    orbSky = DarkOrbSky,
    orbViolet = DarkOrbViolet,
    orbAqua = DarkOrbAqua,
    glassFillTop = DarkGlassFillTop,
    glassFillBottom = DarkGlassFillBottom,
    glassElevatedTop = DarkGlassElevatedTop,
    glassElevatedBottom = DarkGlassElevatedBottom,
    rimBright = DarkGlassRimBright,
    rimSoft = DarkGlassRimSoft,
    causticHighlight = DarkGlassCaustic,
    overlayVeilTop = DarkOverlayVeilTop,
    overlayVeilBottom = DarkOverlayVeilBottom,
    statusActive = GlassActiveGreen,
    statusWarning = GlassWarningAmber
)

val LocalLiquidGlass = staticCompositionLocalOf { DarkLiquidGlass }

private val AegisLightColorScheme = lightColorScheme(
    primary = LightAccentBlue,
    onPrimary = Color.White,
    primaryContainer = LightAccentContainer,
    onPrimaryContainer = LightAccentBlue,
    secondary = GlassActiveGreen,
    onSecondary = Color.White,
    secondaryContainer = LightGlassElevatedBottom,
    onSecondaryContainer = LightTextPrimary,
    tertiary = GlassWarningAmber,
    onTertiary = Color.White,
    background = LightCanvasMid,
    onBackground = LightTextPrimary,
    surface = LightGlassSurfaceSolid,
    onSurface = LightTextPrimary,
    surfaceVariant = LightGlassElevatedBottom,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLowest = LightCanvasMid,
    surfaceContainerLow = LightGlassSurfaceSolid,
    surfaceContainer = LightGlassElevatedBottom,
    surfaceContainerHigh = LightGlassElevatedTop,
    outline = LightGlassRimSoft,
    outlineVariant = LightGlassRimSoft,
    error = LightErrorRed,
    onError = Color.White,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightErrorRed
)

private val AegisDarkColorScheme = darkColorScheme(
    primary = DarkAccentBlue,
    onPrimary = DarkCanvasTop,
    primaryContainer = DarkAccentContainer,
    onPrimaryContainer = DarkAccentBlue,
    secondary = GlassActiveGreen,
    onSecondary = DarkCanvasTop,
    secondaryContainer = DarkGlassElevatedBottom,
    onSecondaryContainer = DarkTextPrimary,
    tertiary = GlassWarningAmber,
    onTertiary = DarkCanvasTop,
    background = DarkCanvasMid,
    onBackground = DarkTextPrimary,
    surface = DarkGlassSurfaceSolid,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkGlassElevatedBottom,
    onSurfaceVariant = DarkTextSecondary,
    surfaceContainerLowest = DarkCanvasTop,
    surfaceContainerLow = DarkGlassSurfaceSolid,
    surfaceContainer = DarkGlassElevatedBottom,
    surfaceContainerHigh = DarkGlassElevatedTop,
    outline = DarkGlassRimBright,
    outlineVariant = DarkGlassRimSoft,
    error = DarkErrorRed,
    onError = DarkCanvasTop,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkErrorRed
)

val AegisShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(34.dp)
)

@Composable
fun AegisLockTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) AegisDarkColorScheme else AegisLightColorScheme
    val glassPalette = if (darkTheme) DarkLiquidGlass else LightLiquidGlass

    CompositionLocalProvider(LocalLiquidGlass provides glassPalette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AegisTypography,
            shapes = AegisShapes,
            content = content
        )
    }
}
