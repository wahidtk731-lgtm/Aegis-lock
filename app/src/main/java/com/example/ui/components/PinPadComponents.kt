package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.security.PinSecurityManager
import com.example.ui.theme.LocalLiquidGlass
import com.example.ui.theme.SpaceGroteskFamily
import kotlinx.coroutines.delay

@Composable
fun PinVaultGateLayout(
    title: String,
    subtitle: String,
    pin: String,
    expectedLength: Int,
    allowVariableLength: Boolean,
    errorMessage: String?,
    lockoutRemainingSec: Long,
    showBiometricButton: Boolean,
    showFaceUnlockButton: Boolean = false,
    isOverlayMode: Boolean = false,
    lockBackgroundStyle: com.example.data.model.LockBackgroundStyle = com.example.data.model.LockBackgroundStyle.PITCH_BLACK,
    lockBackgroundDim: Float = 0.45f,
    customWallpaper: androidx.compose.ui.graphics.ImageBitmap? = null,
    confirmButtonLabel: String? = null,
    headerContent: @Composable (() -> Unit)? = null,
    extraBottomContent: @Composable (() -> Unit)? = null,
    onDigitPress: (String) -> Unit,
    onBackspace: () -> Unit,
    onConfirm: () -> Unit,
    onBiometricClick: () -> Unit,
    onFaceUnlockClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val contentBlock: @Composable () -> Unit = {
        PinGateInnerContent(
            title = title,
            subtitle = subtitle,
            pin = pin,
            expectedLength = expectedLength,
            allowVariableLength = allowVariableLength,
            errorMessage = errorMessage,
            lockoutRemainingSec = lockoutRemainingSec,
            showBiometricButton = showBiometricButton,
            showFaceUnlockButton = showFaceUnlockButton,
            confirmButtonLabel = confirmButtonLabel,
            headerContent = headerContent,
            extraBottomContent = extraBottomContent,
            onDigitPress = onDigitPress,
            onBackspace = onBackspace,
            onConfirm = onConfirm,
            onBiometricClick = onBiometricClick,
            onFaceUnlockClick = onFaceUnlockClick
        )
    }

    if (isOverlayMode) {
        LiquidGlassOverlayVeil(
            backgroundStyle = lockBackgroundStyle,
            backgroundDim = lockBackgroundDim,
            customWallpaper = customWallpaper,
            modifier = modifier
        ) {
            contentBlock()
        }
    } else {
        LiquidGlassBackdrop(modifier = modifier) {
            contentBlock()
        }
    }
}

@Composable
private fun PinGateInnerContent(
    title: String,
    subtitle: String,
    pin: String,
    expectedLength: Int,
    allowVariableLength: Boolean,
    errorMessage: String?,
    lockoutRemainingSec: Long,
    showBiometricButton: Boolean,
    showFaceUnlockButton: Boolean,
    confirmButtonLabel: String?,
    headerContent: @Composable (() -> Unit)?,
    extraBottomContent: @Composable (() -> Unit)?,
    onDigitPress: (String) -> Unit,
    onBackspace: () -> Unit,
    onConfirm: () -> Unit,
    onBiometricClick: () -> Unit,
    onFaceUnlockClick: () -> Unit
) {
    val glass = LocalLiquidGlass.current

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 26.dp, vertical = 22.dp)
                .widthIn(max = 400.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(modifier = Modifier.height(10.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (headerContent != null) {
                    headerContent()
                } else {
                    LiquidGlassCard(
                        shape = CircleShape,
                        elevated = true,
                        modifier = Modifier.size(68.dp)
                    ) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = stringResource(R.string.app_name),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(24.dp))

                // Crisp Pure Liquid Glass PIN Dots (zero animation lag)
                val dotSlots = if (allowVariableLength) {
                    maxOf(PinSecurityManager.MIN_PIN_LENGTH, pin.length)
                        .coerceAtMost(PinSecurityManager.MAX_PIN_LENGTH)
                } else {
                    expectedLength.coerceIn(
                        PinSecurityManager.MIN_PIN_LENGTH,
                        PinSecurityManager.MAX_PIN_LENGTH
                    )
                }

                LiquidGlassCard(
                    shape = RoundedCornerShape(50),
                    elevated = false,
                    modifier = Modifier.testTag("pin_dots_row")
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp)
                    ) {
                        repeat(dotSlots) { index ->
                            val filled = index < pin.length
                            val isError = errorMessage != null || lockoutRemainingSec > 0
                            val dotFill = when {
                                isError -> MaterialTheme.colorScheme.error
                                filled -> MaterialTheme.colorScheme.primary
                                else -> Color.Transparent
                            }
                            val dotBorder = when {
                                isError -> MaterialTheme.colorScheme.error
                                filled -> MaterialTheme.colorScheme.primary
                                else -> glass.rimBright
                            }
                            Box(
                                modifier = Modifier
                                    .size(13.dp)
                                    .clip(CircleShape)
                                    .background(dotFill)
                                    .border(1.5.dp, dotBorder, CircleShape)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Box(
                    modifier = Modifier.height(22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        lockoutRemainingSec > 0 -> {
                            Text(
                                text = stringResource(R.string.unlock_cooldown_active, lockoutRemainingSec),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("pin_cooldown_text")
                            )
                        }
                        errorMessage != null -> {
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.testTag("pin_error_text")
                            )
                        }
                        allowVariableLength -> {
                            Text(
                                text = "${pin.length} / ${PinSecurityManager.MAX_PIN_LENGTH} digits (min 4)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Pure Liquid Glass Circular Orbs Keypad
            NumericPinKeypad(
                enabled = lockoutRemainingSec <= 0,
                showBiometric = showBiometricButton,
                showFaceFallbackInSlot = !showBiometricButton && showFaceUnlockButton,
                showInlineConfirm = !allowVariableLength &&
                    confirmButtonLabel == null &&
                    pin.length >= PinSecurityManager.MIN_PIN_LENGTH,
                onDigit = onDigitPress,
                onBackspace = onBackspace,
                onBiometric = onBiometricClick,
                onFaceUnlock = onFaceUnlockClick,
                onConfirm = onConfirm
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (showBiometricButton && showFaceUnlockButton && lockoutRemainingSec <= 0) {
                    LiquidGlassCard(
                        shape = RoundedCornerShape(50),
                        elevated = true,
                        modifier = Modifier
                            .clickable(onClick = onFaceUnlockClick)
                            .testTag("keypad_face_unlock_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Face,
                                contentDescription = stringResource(R.string.action_face_unlock),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = stringResource(R.string.action_face_unlock),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                if (extraBottomContent != null) {
                    extraBottomContent()
                }
                if (confirmButtonLabel != null) {
                    Button(
                        onClick = onConfirm,
                        enabled = pin.length >= PinSecurityManager.MIN_PIN_LENGTH && lockoutRemainingSec <= 0,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("pin_confirm_button")
                    ) {
                        Text(
                            text = confirmButtonLabel,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun NumericPinKeypad(
    enabled: Boolean,
    showBiometric: Boolean,
    showFaceFallbackInSlot: Boolean,
    showInlineConfirm: Boolean,
    onDigit: (String) -> Unit,
    onBackspace: () -> Unit,
    onBiometric: () -> Unit,
    onFaceUnlock: () -> Unit,
    onConfirm: () -> Unit
) {
    val rows = remember {
        listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9")
        )
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        rows.forEach { row ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                row.forEach { digit ->
                    KeypadDigitButton(
                        digit = digit,
                        enabled = enabled,
                        onClick = { onDigit(digit) }
                    )
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showBiometric) {
                KeypadActionButton(
                    enabled = enabled,
                    testTag = "keypad_biometric_button",
                    accent = true,
                    onClick = onBiometric
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fingerprint,
                        contentDescription = stringResource(R.string.action_biometric),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(30.dp)
                    )
                }
            } else if (showFaceFallbackInSlot) {
                KeypadActionButton(
                    enabled = enabled,
                    testTag = "keypad_face_button",
                    accent = true,
                    onClick = onFaceUnlock
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Face,
                        contentDescription = stringResource(R.string.action_face_unlock),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            } else if (showInlineConfirm) {
                KeypadActionButton(
                    enabled = enabled,
                    testTag = "keypad_confirm_button",
                    accent = true,
                    onClick = onConfirm
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = stringResource(R.string.action_confirm),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp)
                    )
                }
            } else {
                Spacer(modifier = Modifier.size(74.dp))
            }

            KeypadDigitButton(
                digit = "0",
                enabled = enabled,
                onClick = { onDigit("0") }
            )

            KeypadActionButton(
                enabled = enabled,
                testTag = "keypad_backspace_button",
                accent = false,
                onClick = onBackspace
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Backspace,
                    contentDescription = stringResource(R.string.action_backspace),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
private fun KeypadDigitButton(
    digit: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val glass = LocalLiquidGlass.current
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .size(74.dp)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(glass.glassElevatedTop, glass.glassElevatedBottom)
                )
            )
            .border(
                width = 1.2.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        glass.rimBright,
                        glass.rimSoft.copy(alpha = 0.35f),
                        glass.rimBright.copy(alpha = if (glass.isDark) 0.25f else 0.65f)
                    )
                ),
                shape = CircleShape
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                onClick = onClick
            )
            .testTag("keypad_digit_$digit"),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = digit,
            fontFamily = SpaceGroteskFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 27.sp,
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            }
        )
    }
}

@Composable
private fun KeypadActionButton(
    enabled: Boolean,
    testTag: String,
    accent: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    val glass = LocalLiquidGlass.current
    val interactionSource = remember { MutableInteractionSource() }

    val fillBrush = if (accent) {
        Brush.linearGradient(
            colors = listOf(
                MaterialTheme.colorScheme.primaryContainer,
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(glass.glassFillTop, glass.glassFillBottom)
        )
    }
    val rimBrush = if (accent) {
        Brush.linearGradient(
            colors = listOf(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
                MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(glass.rimBright, glass.rimSoft)
        )
    }

    Box(
        modifier = Modifier
            .size(74.dp)
            .clip(CircleShape)
            .background(fillBrush)
            .border(1.2.dp, rimBrush, CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                onClick = onClick
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        icon()
    }
}

@Composable
fun PinSetupScreen(
    biometricAvailable: Boolean,
    onSetupComplete: (pin: String, enableBiometrics: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var step by remember { mutableIntStateOf(0) }
    var firstPin by remember { mutableStateOf("") }
    var currentInput by remember { mutableStateOf("") }
    var enableBiometrics by remember { mutableStateOf(biometricAvailable) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val mismatchError = stringResource(R.string.setup_pin_mismatch)
    val shortError = stringResource(R.string.setup_pin_too_short)

    PinVaultGateLayout(
        title = if (step == 0) stringResource(R.string.setup_title) else stringResource(R.string.setup_confirm_title),
        subtitle = if (step == 0) stringResource(R.string.setup_subtitle) else stringResource(R.string.setup_confirm_subtitle),
        pin = currentInput,
        expectedLength = if (step == 0) PinSecurityManager.MAX_PIN_LENGTH else firstPin.length,
        allowVariableLength = step == 0,
        errorMessage = errorMessage,
        lockoutRemainingSec = 0L,
        showBiometricButton = false,
        isOverlayMode = false,
        confirmButtonLabel = if (step == 0) {
            stringResource(R.string.setup_continue)
        } else {
            stringResource(R.string.setup_done)
        },
        extraBottomContent = {
            if (step == 1 && biometricAvailable) {
                LiquidGlassCard(
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Fingerprint,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = stringResource(R.string.settings_biometric_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        LiquidGlassSwitch(
                            checked = enableBiometrics,
                            onCheckedChange = { enableBiometrics = it },
                            modifier = Modifier.testTag("setup_biometric_switch")
                        )
                    }
                }
            }
        },
        onDigitPress = { digit ->
            errorMessage = null
            if (currentInput.length < PinSecurityManager.MAX_PIN_LENGTH) {
                currentInput += digit
            }
        },
        onBackspace = {
            errorMessage = null
            if (currentInput.isNotEmpty()) {
                currentInput = currentInput.dropLast(1)
            }
        },
        onConfirm = {
            if (step == 0) {
                if (currentInput.length < PinSecurityManager.MIN_PIN_LENGTH) {
                    errorMessage = shortError
                } else {
                    firstPin = currentInput
                    currentInput = ""
                    errorMessage = null
                    step = 1
                }
            } else {
                if (currentInput == firstPin) {
                    onSetupComplete(firstPin, enableBiometrics)
                } else {
                    errorMessage = mismatchError
                    currentInput = ""
                }
            }
        },
        onBiometricClick = {},
        modifier = modifier
    )
}

@Composable
fun rememberCooldownRemainingSeconds(lockoutUntilEpochMs: Long): Long {
    var remaining by remember(lockoutUntilEpochMs) {
        mutableStateOf(
            ((lockoutUntilEpochMs - System.currentTimeMillis()).coerceAtLeast(0L) + 999L) / 1000L
        )
    }

    LaunchedEffect(lockoutUntilEpochMs) {
        while (true) {
            val diff = lockoutUntilEpochMs - System.currentTimeMillis()
            if (diff <= 0L) {
                remaining = 0L
                break
            }
            remaining = (diff + 999L) / 1000L
            delay(500L)
        }
    }
    return remaining
}
