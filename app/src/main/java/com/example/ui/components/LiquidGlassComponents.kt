package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalLiquidGlass

/**
 * Static, zero-animation Liquid Glass ambient canvas.
 * Renders cleanly at 60-120fps with subtle refractive backdrop depth.
 */
@Composable
fun LiquidGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val glass = LocalLiquidGlass.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(glass.canvasTop, glass.canvasMid, glass.canvasBottom)
                    )
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glass.orbPrimary, Color.Transparent),
                        center = Offset(size.width * 0.15f, size.height * 0.12f),
                        radius = size.maxDimension * 0.45f
                    ),
                    radius = size.maxDimension * 0.45f,
                    center = Offset(size.width * 0.15f, size.height * 0.12f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glass.orbSecondary, Color.Transparent),
                        center = Offset(size.width * 0.88f, size.height * 0.78f),
                        radius = size.maxDimension * 0.48f
                    ),
                    radius = size.maxDimension * 0.48f,
                    center = Offset(size.width * 0.88f, size.height * 0.78f)
                )
            },
        content = content
    )
}

/**
 * Lightweight specular Liquid Glass surface with translucent vertical sheen and crisp rim highlight.
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    elevated: Boolean = false,
    accentBorder: Color? = null,
    borderWidth: Dp = 1.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val glass = LocalLiquidGlass.current
    val fillBrush = Brush.verticalGradient(
        colors = if (elevated) {
            listOf(glass.glassElevatedTop, glass.glassElevatedBottom)
        } else {
            listOf(glass.glassFillTop, glass.glassFillBottom)
        }
    )
    val rimBrush = if (accentBorder != null) {
        Brush.verticalGradient(
            colors = listOf(
                accentBorder.copy(alpha = 0.72f),
                accentBorder.copy(alpha = 0.25f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(glass.specularBorderTop, glass.specularBorderBottom)
        )
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(fillBrush)
            .border(width = borderWidth, brush = rimBrush, shape = shape),
        content = content
    )
}

/**
 * Pill-shaped interactive Liquid Glass filter button with instant state change (no animation lag).
 */
@Composable
fun LiquidGlassFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val glass = LocalLiquidGlass.current
    val shape = RoundedCornerShape(50)
    val fillBrush = if (selected) {
        Brush.verticalGradient(
            colors = listOf(
                MaterialTheme.colorScheme.primary.copy(alpha = if (glass.isDark) 0.34f else 0.18f),
                MaterialTheme.colorScheme.primary.copy(alpha = if (glass.isDark) 0.20f else 0.10f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(glass.glassFillTop, glass.glassFillBottom)
        )
    }
    val rimBrush = if (selected) {
        Brush.verticalGradient(
            colors = listOf(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(glass.specularBorderTop, glass.specularBorderBottom)
        )
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(fillBrush)
            .border(1.dp, rimBrush, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}
