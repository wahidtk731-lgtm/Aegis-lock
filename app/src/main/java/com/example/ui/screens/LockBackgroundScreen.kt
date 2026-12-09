package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.LockBackgroundStyle
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LockBackgroundSurface
import com.example.ui.theme.SpaceGroteskFamily
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * Interactive Lock Screen Background customizer with a real-time miniature lock screen preview,
 * Pitch Black default, curated dark presets, zero-permission Gallery Photo Picker, and Dim slider.
 */
@Composable
fun LockBackgroundScreen(
    currentStyle: LockBackgroundStyle,
    currentDim: Float,
    savedWallpaper: ImageBitmap?,
    onDecodePreviewUri: suspend (Uri) -> ImageBitmap?,
    onApplyBackground: suspend (style: LockBackgroundStyle, dim: Float, pendingUri: Uri?) -> Boolean,
    onResetToBlack: suspend () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var draftStyle by remember(currentStyle) { mutableStateOf(currentStyle) }
    var draftDim by remember(currentDim) { mutableFloatStateOf(currentDim) }
    var pendingPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var draftWallpaper by remember(savedWallpaper) { mutableStateOf(savedWallpaper) }
    var isSaving by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val decoded = onDecodePreviewUri(uri)
                if (decoded != null) {
                    pendingPhotoUri = uri
                    draftWallpaper = decoded
                    draftStyle = LockBackgroundStyle.CUSTOM_IMAGE
                    if (draftDim < 0.15f) {
                        draftDim = 0.45f
                    }
                }
            }
        }
    }

    fun launchPhotoPicker() {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                LiquidGlassCard(
                    shape = CircleShape,
                    elevated = true,
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(onClick = onBack)
                        .testTag("bg_picker_back_button")
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.bg_picker_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.bg_picker_preview_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Live Miniature Lock Screen Preview
            LiveLockScreenPreview(
                style = draftStyle,
                dimAlpha = draftDim,
                wallpaper = draftWallpaper
            )

            // Style & Gallery Picker Card
            LiquidGlassCard(
                shape = RoundedCornerShape(24.dp),
                elevated = true,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Style",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .clickable { launchPhotoPicker() }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("bg_picker_choose_photo_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoLibrary,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.bg_picker_choose_photo),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    val presets = remember {
                        listOf(
                            LockBackgroundStyle.PITCH_BLACK,
                            LockBackgroundStyle.MIDNIGHT_OBSIDIAN,
                            LockBackgroundStyle.EMERALD_VAULT,
                            LockBackgroundStyle.DEEP_SAPPHIRE,
                            LockBackgroundStyle.CUSTOM_IMAGE
                        )
                    }

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(presets, key = { it.storageKey }) { style ->
                            val selected = draftStyle == style
                            PresetSwatchTile(
                                style = style,
                                selected = selected,
                                customWallpaper = draftWallpaper,
                                onClick = {
                                    if (style == LockBackgroundStyle.CUSTOM_IMAGE && draftWallpaper == null) {
                                        launchPhotoPicker()
                                    } else {
                                        draftStyle = style
                                    }
                                }
                            )
                        }
                    }

                    // Dim slider (active for non-Pitch Black styles so keypad stays ultra-readable)
                    if (draftStyle != LockBackgroundStyle.PITCH_BLACK) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.bg_picker_dim_label),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${(draftDim * 100f).roundToInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = draftDim,
                                onValueChange = { draftDim = it },
                                valueRange = 0f..0.85f,
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.testTag("bg_picker_dim_slider")
                            )
                        }
                    }
                }
            }

            // Action Buttons: Reset to Pitch Black + Apply Background
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    enabled = !isSaving,
                    onClick = {
                        isSaving = true
                        scope.launch {
                            onResetToBlack()
                            draftStyle = LockBackgroundStyle.PITCH_BLACK
                            draftDim = 0.45f
                            pendingPhotoUri = null
                            draftWallpaper = null
                            isSaving = false
                            onBack()
                        }
                    },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("bg_picker_reset_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.bg_picker_reset_black),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                Button(
                    enabled = !isSaving,
                    onClick = {
                        isSaving = true
                        scope.launch {
                            val ok = onApplyBackground(draftStyle, draftDim, pendingPhotoUri)
                            isSaving = false
                            if (ok) onBack()
                        }
                    },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1.25f)
                        .height(50.dp)
                        .testTag("bg_picker_apply_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.bg_picker_apply),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun LiveLockScreenPreview(
    style: LockBackgroundStyle,
    dimAlpha: Float,
    wallpaper: ImageBitmap?
) {
    val frameShape = RoundedCornerShape(30.dp)
    Box(
        modifier = Modifier
            .width(226.dp)
            .height(378.dp)
            .clip(frameShape)
            .border(
                width = 2.dp,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0x80FFFFFF), Color(0x20FFFFFF), Color(0x55FFFFFF))
                ),
                shape = frameShape
            )
            .testTag("bg_live_preview_card")
    ) {
        LockBackgroundSurface(
            style = style,
            dimAlpha = dimAlpha,
            customWallpaper = wallpaper
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // Miniature camera pill
                    Box(
                        modifier = Modifier
                            .size(width = 44.dp, height = 6.dp)
                            .clip(CircleShape)
                            .background(Color(0x55FFFFFF))
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0x2EFFFFFF))
                            .border(1.dp, Color(0x66FFFFFF), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = Color(0xFF34D399),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Locked App",
                        fontFamily = SpaceGroteskFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Enter PIN or Fingerprint",
                        fontSize = 9.sp,
                        color = Color(0xCCCBD5E1),
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    // Mini PIN dots capsule
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x28FFFFFF))
                            .border(0.8.dp, Color(0x55FFFFFF), RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        repeat(4) { idx ->
                            val filled = idx < 2
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (filled) Color(0xFF34D399) else Color.Transparent)
                                    .border(
                                        1.dp,
                                        if (filled) Color(0xFF34D399) else Color(0x99FFFFFF),
                                        CircleShape
                                    )
                            )
                        }
                    }
                }

                // Miniature Liquid Glass 3x4 keypad
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val rows = listOf(
                        listOf("1", "2", "3"),
                        listOf("4", "5", "6"),
                        listOf("7", "8", "9")
                    )
                    rows.forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { digit ->
                                MiniGlassOrb {
                                    Text(
                                        text = digit,
                                        fontFamily = SpaceGroteskFamily,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MiniGlassOrb(accent = true) {
                            Icon(
                                imageVector = Icons.Rounded.Fingerprint,
                                contentDescription = null,
                                tint = Color(0xFF34D399),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        MiniGlassOrb {
                            Text(
                                text = "0",
                                fontFamily = SpaceGroteskFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White
                            )
                        }
                        MiniGlassOrb {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Backspace,
                                contentDescription = null,
                                tint = Color(0xCCFFFFFF),
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniGlassOrb(
    accent: Boolean = false,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(if (accent) Color(0x3310B981) else Color(0x28FFFFFF))
            .border(
                width = 0.8.dp,
                color = if (accent) Color(0x8034D399) else Color(0x55FFFFFF),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

@Composable
private fun PresetSwatchTile(
    style: LockBackgroundStyle,
    selected: Boolean,
    customWallpaper: ImageBitmap?,
    onClick: () -> Unit
) {
    val label = when (style) {
        LockBackgroundStyle.PITCH_BLACK -> "Pitch Black"
        LockBackgroundStyle.MIDNIGHT_OBSIDIAN -> "Obsidian"
        LockBackgroundStyle.EMERALD_VAULT -> "Emerald"
        LockBackgroundStyle.DEEP_SAPPHIRE -> "Sapphire"
        LockBackgroundStyle.CUSTOM_IMAGE -> "Photo"
    }

    val tileShape = RoundedCornerShape(16.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clickable(onClick = onClick)
            .testTag("bg_preset_${style.storageKey.lowercase()}")
    ) {
        Box(
            modifier = Modifier
                .size(width = 68.dp, height = 84.dp)
                .clip(tileShape)
                .border(
                    width = if (selected) 2.2.dp else 1.dp,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        Color(0x45FFFFFF)
                    },
                    shape = tileShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (style == LockBackgroundStyle.CUSTOM_IMAGE && customWallpaper != null) {
                Image(
                    bitmap = customWallpaper,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else if (style == LockBackgroundStyle.CUSTOM_IMAGE) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF151C28)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoLibrary,
                        contentDescription = label,
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(24.dp)
                    )
                }
            } else {
                LockBackgroundSurface(style = style, dimAlpha = 0f) {}
            }

            if (selected) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}
