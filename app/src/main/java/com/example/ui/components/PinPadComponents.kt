package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.security.PinSecurityManager
import com.example.ui.theme.SpaceGroteskFamily
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun PinVaultGateLayout(
    title: String,
    subtitle: String,
    pin: String,
    expectedLength: Int,
    allowVariableLength: Boolean,
    errorMessage: String?,
    errorShakeKey: Int,
    lockoutRemainingSec: Long,
    showBiometricButton: Boolean,
    confirmButtonLabel: String? = null,
    headerContent: @Composable (() -> Unit)? = null,
    extraBottomContent: @Composable (() -> Unit)? = null,
    onDigitPress: (String) -> Unit,
    onBackspace: () -> Unit,
    onConfirm: () -> Unit,
    onBiometricClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shakeOffset = remember { Animatable(0f) }

    LaunchedEffect(errorShakeKey) {
        if (errorShakeKey > 0) {
            for (delta in listOf(-18f, 18f, -12f, 12f, -6f, 0f)) {
                shakeOffset.animateTo(delta, animationSpec = tween(42))
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Subtle atmospheric hero artwork at top
        Image(
            painter = painterResource(id = R.drawable.img_vault_shield_hero_1796631232619),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .alpha(0.28f)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.background.copy(alpha = 0.85f),
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 420.dp)
                .align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (headerContent != null) {
                    headerContent()
                } else {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = stringResource(R.string.app_name),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(24.dp))

                // PIN Indicator Dots
                val dotSlots = if (allowVariableLength) {
                    maxOf(PinSecurityManager.MIN_PIN_LENGTH, pin.length).coerceAtMost(PinSecurityManager.MAX_PIN_LENGTH)
                } else {
                    expectedLength.coerceIn(PinSecurityManager.MIN_PIN_LENGTH, PinSecurityManager.MAX_PIN_LENGTH)
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .offset { IntOffset(shakeOffset.value.roundToInt(), 0) }
                        .testTag("pin_dots_row")
                ) {
                    repeat(dotSlots) { index ->
                        val filled = index < pin.length
                        val isError = errorMessage != null || lockoutRemainingSec > 0
                        val dotColor by animateColorAsState(
                            targetValue = when {
                                isError -> MaterialTheme.colorScheme.error
                                filled -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            animationSpec = tween(150),
                            label = "pinDotColor"
                        )
                        val dotSize by animateDpAsState(
                            targetValue = if (filled) 16.dp else 13.dp,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "pinDotSize"
                        )
                        Box(
                            modifier = Modifier
                                .size(dotSize)
                                .clip(CircleShape)
                                .background(dotColor)
                                .border(
                                    width = 1.dp,
                                    color = if (filled) dotColor else MaterialTheme.colorScheme.outline,
                                    shape = CircleShape
                                )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Box(
                    modifier = Modifier.height(24.dp),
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
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Numeric Keypad
            NumericPinKeypad(
                enabled = lockoutRemainingSec <= 0,
                showBiometric = showBiometricButton,
                showInlineConfirm = !allowVariableLength && confirmButtonLabel == null && pin.length >= PinSecurityManager.MIN_PIN_LENGTH,
                onDigit = onDigitPress,
                onBackspace = onBackspace,
                onBiometric = onBiometricClick,
                onConfirm = onConfirm
            )

            Spacer(modifier = Modifier.height(18.dp))

            if (extraBottomContent != null) {
                extraBottomContent()
                Spacer(modifier = Modifier.height(14.dp))
            }

            if (confirmButtonLabel != null) {
                Button(
                    onClick = onConfirm,
                    enabled = pin.length >= PinSecurityManager.MIN_PIN_LENGTH && lockoutRemainingSec <= 0,
                    shape = RoundedCornerShape(16.dp),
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

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun NumericPinKeypad(
    enabled: Boolean,
    showBiometric: Boolean,
    showInlineConfirm: Boolean,
    onDigit: (String) -> Unit,
    onBackspace: () -> Unit,
    onBiometric: () -> Unit,
    onConfirm: () -> Unit
) {
    val rows = listOf(
        listOf("1", "2", "3"),
        listOf("4", "5", "6"),
        listOf("7", "8", "9")
    )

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

        // Bottom row: Biometric / Blank | 0 | Backspace
        Row(
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showBiometric) {
                KeypadActionButton(
                    enabled = enabled,
                    contentDescription = stringResource(R.string.action_biometric),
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
            } else if (showInlineConfirm) {
                KeypadActionButton(
                    enabled = enabled,
                    contentDescription = stringResource(R.string.action_confirm),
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
                Spacer(modifier = Modifier.size(72.dp))
            }

            KeypadDigitButton(
                digit = "0",
                enabled = enabled,
                onClick = { onDigit("0") }
            )

            KeypadActionButton(
                enabled = enabled,
                contentDescription = stringResource(R.string.action_backspace),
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
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(72.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
            .testTag("keypad_digit_$digit"),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = digit,
            fontFamily = SpaceGroteskFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 26.sp,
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
    contentDescription: String,
    testTag: String,
    accent: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(72.dp)
            .clip(CircleShape)
            .background(
                if (accent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                else MaterialTheme.colorScheme.surfaceContainerLow
            )
            .border(
                width = 1.dp,
                color = if (accent) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                else MaterialTheme.colorScheme.outlineVariant,
                shape = CircleShape
            )
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = ripple(color = MaterialTheme.colorScheme.primary),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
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
    var step by remember { mutableIntStateOf(0) } // 0 = create, 1 = confirm
    var firstPin by remember { mutableStateOf("") }
    var currentInput by remember { mutableStateOf("") }
    var enableBiometrics by remember { mutableStateOf(biometricAvailable) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var shakeKey by remember { mutableIntStateOf(0) }

    val mismatchError = stringResource(R.string.setup_pin_mismatch)
    val shortError = stringResource(R.string.setup_pin_too_short)

    PinVaultGateLayout(
        title = if (step == 0) stringResource(R.string.setup_title) else stringResource(R.string.setup_confirm_title),
        subtitle = if (step == 0) stringResource(R.string.setup_subtitle) else stringResource(R.string.setup_confirm_subtitle),
        pin = currentInput,
        expectedLength = if (step == 0) PinSecurityManager.MAX_PIN_LENGTH else firstPin.length,
        allowVariableLength = step == 0,
        errorMessage = errorMessage,
        errorShakeKey = shakeKey,
        lockoutRemainingSec = 0L,
        showBiometricButton = false,
        confirmButtonLabel = if (step == 0) {
            stringResource(R.string.setup_continue)
        } else {
            stringResource(R.string.setup_seal_vault)
        },
        extraBottomContent = {
            AnimatedVisibility(visible = step == 1 && biometricAvailable) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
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
                        Column {
                            Text(
                                text = stringResource(R.string.settings_biometric_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Quickly unlock guarded apps",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = enableBiometrics,
                        onCheckedChange = { enableBiometrics = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            checkedTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("setup_biometric_switch")
                    )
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
                    shakeKey++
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
                    shakeKey++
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
