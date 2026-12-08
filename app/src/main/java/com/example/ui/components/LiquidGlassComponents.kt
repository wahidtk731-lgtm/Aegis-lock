package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalLiquidGlass

/**
 * Pure Liquid Glass static atmospheric backdrop (zero animations, 60-120fps).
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
                        colors = listOf(glass.orbSky, Color.Transparent),
                        center = Offset(size.width * 0.14f, size.height * 0.08f),
                        radius = size.maxDimension * 0.48f
                    ),
                    radius = size.maxDimension * 0.48f,
                    center = Offset(size.width * 0.14f, size.height * 0.08f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glass.orbViolet, Color.Transparent),
                        center = Offset(size.width * 0.88f, size.height * 0.36f),
                        radius = size.maxDimension * 0.42f
                    ),
                    radius = size.maxDimension * 0.42f,
                    center = Offset(size.width * 0.88f, size.height * 0.36f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glass.orbAqua, Color.Transparent),
                        center = Offset(size.width * 0.25f, size.height * 0.86f),
                        radius = size.maxDimension * 0.44f
                    ),
                    radius = size.maxDimension * 0.44f,
                    center = Offset(size.width * 0.25f, size.height * 0.86f)
                )
            },
        content = content
    )
}

/**
 * Translucent frosted glass veil used over live Android 12+ OS FLAG_BLUR_BEHIND window blur.
 */
@Composable
fun LiquidGlassOverlayVeil(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val glass = LocalLiquidGlass.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(glass.overlayVeilTop, glass.overlayVeilBottom)
                )
            ),
        content = content
    )
}

/**
 * Pure Liquid Glass container with diagonal specular refraction rim and subtle upper caustic sheen.
 */
@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    elevated: Boolean = false,
    accentBorder: Color? = null,
    borderWidth: Dp = 1.15.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val glass = LocalLiquidGlass.current
    val fillBrush = Brush.linearGradient(
        colors = if (elevated) {
            listOf(glass.glassElevatedTop, glass.glassElevatedBottom)
        } else {
            listOf(glass.glassFillTop, glass.glassFillBottom)
        }
    )
    val rimBrush = if (accentBorder != null) {
        Brush.linearGradient(
            colors = listOf(
                accentBorder.copy(alpha = 0.82f),
                glass.rimBright.copy(alpha = 0.45f),
                accentBorder.copy(alpha = 0.28f)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                glass.rimBright,
                glass.rimSoft.copy(alpha = 0.35f),
                glass.rimBright.copy(alpha = if (glass.isDark) 0.18f else 0.55f)
            )
        )
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(fillBrush)
            .drawWithContent {
                drawContent()
                // Subtle top caustic light line for curved glass realism
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            glass.causticHighlight,
                            Color.Transparent
                        )
                    ),
                    start = Offset(size.width * 0.12f, 1.dp.toPx()),
                    end = Offset(size.width * 0.88f, 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
            }
            .border(width = borderWidth, brush = rimBrush, shape = shape),
        content = content
    )
}

/**
 * iOS 27-style Liquid Glass segmented control bar with floating crystal active capsule.
 */
@Composable
fun <T> LiquidGlassSegmentedBar(
    items: List<Pair<T, String>>,
    selectedItem: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    val glass = LocalLiquidGlass.current
    val trackShape = RoundedCornerShape(50)

    LiquidGlassCard(
        shape = trackShape,
        elevated = false,
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            items.forEach { (item, label) ->
                val isSelected = item == selectedItem
                val pillShape = RoundedCornerShape(50)
                val pillModifier = if (isSelected) {
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(pillShape)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    if (glass.isDark) Color(0x40FFFFFF) else Color(0xF5FFFFFF),
                                    if (glass.isDark) Color(0x1FFFFFFF) else Color(0xCCFFFFFF)
                                )
                            )
                        )
                        .border(
                            width = 1.dp,
                            brush = Brush.verticalGradient(
                                colors = listOf(glass.rimBright, glass.rimSoft)
                            ),
                            shape = pillShape
                        )
                } else {
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(pillShape)
                }

                Box(
                    modifier = pillModifier.clickable(
                        role = Role.Tab,
                        onClick = { onSelect(item) }
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Tactile, zero-lag iOS-style Pure Liquid Glass pill toggle switch.
 */
@Composable
fun LiquidGlassSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val glass = LocalLiquidGlass.current
    val shape = RoundedCornerShape(50)
    val trackBrush = when {
        !enabled -> Brush.horizontalGradient(
            listOf(
                glass.glassFillBottom.copy(alpha = 0.5f),
                glass.glassFillBottom.copy(alpha = 0.5f)
            )
        )
        checked -> Brush.horizontalGradient(
            listOf(
                MaterialTheme.colorScheme.primary,
                MaterialTheme.colorScheme.secondary
            )
        )
        else -> Brush.verticalGradient(
            listOf(glass.glassFillBottom, glass.glassFillTop)
        )
    }

    Box(
        modifier = modifier
            .size(width = 54.dp, height = 32.dp)
            .clip(shape)
            .background(trackBrush)
            .border(
                width = 1.dp,
                color = if (checked && enabled) {
                    Color.White.copy(alpha = 0.45f)
                } else {
                    glass.rimBright.copy(alpha = if (glass.isDark) 0.3f else 0.7f)
                },
                shape = shape
            )
            .clickable(
                enabled = enabled,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true),
                onClick = { onCheckedChange(!checked) }
            )
            .padding(3.dp)
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                .clip(CircleShape)
                .background(
                    if (enabled) Color.White else Color.White.copy(alpha = 0.55f)
                )
                .border(
                    width = 0.8.dp,
                    color = Color.Black.copy(alpha = 0.08f),
                    shape = CircleShape
                )
        )
    }
}

/**
 * Glossy Liquid Glass primary capsule CTA button.
 */
@Composable
fun LiquidGlassActionPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.82f)
                    )
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.55f), Color.Transparent)
                ),
                shape = shape
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimary
        )
    }
}
