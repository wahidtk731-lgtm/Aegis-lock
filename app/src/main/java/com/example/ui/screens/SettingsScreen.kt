package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.AppStealthMode
import com.example.data.model.LockBackgroundStyle
import com.example.data.model.RecentsPrivacyMode
import com.example.security.BiometricCapability
import com.example.ui.PinChangeResult
import com.example.ui.VaultUiState
import com.example.ui.components.LiquidGlassCard
import com.example.ui.components.LiquidGlassSwitch
import com.example.ui.theme.LocalLiquidGlass
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    uiState: VaultUiState,
    onBack: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onSelectRecentsMode: (RecentsPrivacyMode) -> Unit,
    onOpenBatterySettings: () -> Unit,
    onToggleUninstallProtection: (Boolean) -> Unit,
    onSelectStealthMode: (AppStealthMode) -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onOpenSystemBiometricSettings: () -> Unit,
    onToggleCameraFace: (Boolean) -> Unit,
    onEnrollCameraFace: () -> Unit,
    onRemoveCameraFace: () -> Unit,
    onOpenLockBackground: () -> Unit,
    onOpenAbout: () -> Unit,
    onChangePin: suspend (currentPin: String, newPin: String) -> PinChangeResult,
    modifier: Modifier = Modifier
) {
    val glass = LocalLiquidGlass.current
    var showChangePinDialog by remember { mutableStateOf(false) }
    var showStealthDialog by remember { mutableStateOf(false) }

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
            verticalArrangement = Arrangement.spacedBy(16.dp)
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
                        .testTag("settings_back_button")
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
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            // Grouped Pure Liquid Glass Settings Panel
            LiquidGlassCard(
                shape = RoundedCornerShape(26.dp),
                elevated = true,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // 1. App Lock Guard (Zero-Notification Accessibility + Recents Shield)
                    GlassSettingRow(
                        icon = Icons.Rounded.Shield,
                        title = stringResource(R.string.settings_guard_title),
                        subtitle = if (uiState.isGuardActive) {
                            stringResource(R.string.settings_guard_on)
                        } else {
                            stringResource(R.string.settings_guard_off)
                        },
                        onClick = onOpenAccessibilitySettings,
                        testTag = "settings_guard_row",
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (uiState.isGuardActive) glass.statusActive
                                            else glass.statusWarning
                                        )
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    )

                    GlassHairlineDivider()

                    // 2. Recents Privacy Shield Mode (Full Shield default vs Per-Card Smart)
                    val isFullRecents =
                        uiState.settings.recentsPrivacyMode == RecentsPrivacyMode.FULL_SHIELD
                    GlassSettingRow(
                        icon = Icons.Rounded.Layers,
                        title = stringResource(R.string.settings_recents_mode_title),
                        subtitle = if (isFullRecents) {
                            stringResource(R.string.settings_recents_mode_full)
                        } else {
                            stringResource(R.string.settings_recents_mode_per_card)
                        },
                        onClick = {
                            onSelectRecentsMode(
                                if (isFullRecents) RecentsPrivacyMode.PER_CARD
                                else RecentsPrivacyMode.FULL_SHIELD
                            )
                        },
                        testTag = "settings_recents_mode_row",
                        trailing = {
                            LiquidGlassSwitch(
                                checked = isFullRecents,
                                onCheckedChange = { useFull ->
                                    onSelectRecentsMode(
                                        if (useFull) RecentsPrivacyMode.FULL_SHIELD
                                        else RecentsPrivacyMode.PER_CARD
                                    )
                                },
                                modifier = Modifier.testTag("settings_recents_mode_switch")
                            )
                        }
                    )

                    GlassHairlineDivider()

                    // 3. Background Protection (Unrestricted Battery Status)
                    GlassSettingRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = stringResource(R.string.settings_battery_title),
                        subtitle = if (uiState.isBatteryUnrestricted) {
                            stringResource(R.string.settings_battery_unrestricted)
                        } else {
                            stringResource(R.string.settings_battery_restricted)
                        },
                        onClick = onOpenBatterySettings,
                        testTag = "settings_battery_row",
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (uiState.isBatteryUnrestricted) glass.statusActive
                                            else glass.statusWarning
                                        )
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    )

                    GlassHairlineDivider()

                    // 4. Uninstall Protection (Device Admin Guard)
                    GlassSettingRow(
                        icon = Icons.Rounded.AdminPanelSettings,
                        title = stringResource(R.string.settings_uninstall_title),
                        subtitle = if (uiState.isUninstallProtected) {
                            stringResource(R.string.settings_uninstall_on)
                        } else {
                            stringResource(R.string.settings_uninstall_off)
                        },
                        onClick = { onToggleUninstallProtection(!uiState.isUninstallProtected) },
                        testTag = "settings_uninstall_row",
                        trailing = {
                            LiquidGlassSwitch(
                                checked = uiState.isUninstallProtected,
                                onCheckedChange = onToggleUninstallProtection,
                                modifier = Modifier.testTag("settings_uninstall_switch")
                            )
                        }
                    )

                    GlassHairlineDivider()

                    // 5. App Stealth & Disguise (Calculator / Device Services / Hide Icon / Normal)
                    val stealthSubtitle = when (uiState.stealthMode) {
                        AppStealthMode.NORMAL -> stringResource(R.string.settings_stealth_normal)
                        AppStealthMode.CALCULATOR -> stringResource(R.string.settings_stealth_calculator)
                        AppStealthMode.SYSTEM_UTILITY -> stringResource(R.string.settings_stealth_system)
                        AppStealthMode.HIDDEN -> stringResource(R.string.settings_stealth_hidden)
                    }
                    GlassSettingRow(
                        icon = Icons.Rounded.VisibilityOff,
                        title = stringResource(R.string.settings_stealth_title),
                        subtitle = stealthSubtitle,
                        onClick = { showStealthDialog = true },
                        testTag = "settings_stealth_row",
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (uiState.stealthMode != AppStealthMode.NORMAL) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(glass.statusActive)
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    )

                    GlassHairlineDivider()

                    // 6. Fingerprint & System Face (Samsung-fixed multi-tier detection)
                    val bioCap = uiState.biometricCapability
                    GlassSettingRow(
                        icon = Icons.Rounded.Fingerprint,
                        title = stringResource(R.string.settings_biometric_title),
                        subtitle = when (bioCap) {
                            BiometricCapability.READY -> stringResource(R.string.settings_biometric_desc)
                            BiometricCapability.NONE_ENROLLED -> stringResource(R.string.settings_biometric_enroll_prompt)
                            BiometricCapability.UNAVAILABLE -> stringResource(R.string.settings_biometric_unavailable)
                        },
                        onClick = {
                            when (bioCap) {
                                BiometricCapability.READY ->
                                    onToggleBiometric(!uiState.settings.biometricEnabled)
                                BiometricCapability.NONE_ENROLLED ->
                                    onOpenSystemBiometricSettings()
                                BiometricCapability.UNAVAILABLE -> Unit
                            }
                        },
                        testTag = "settings_biometric_row",
                        trailing = {
                            when (bioCap) {
                                BiometricCapability.READY -> {
                                    LiquidGlassSwitch(
                                        checked = uiState.settings.biometricEnabled,
                                        onCheckedChange = onToggleBiometric,
                                        modifier = Modifier.testTag("settings_biometric_switch")
                                    )
                                }
                                BiometricCapability.NONE_ENROLLED -> {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = "Set up biometrics",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                BiometricCapability.UNAVAILABLE -> {
                                    LiquidGlassSwitch(
                                        checked = false,
                                        enabled = false,
                                        onCheckedChange = {},
                                        modifier = Modifier.testTag("settings_biometric_switch")
                                    )
                                }
                            }
                        }
                    )

                    GlassHairlineDivider()

                    // 7. Camera Face Unlock (On-device front-camera fallback)
                    val faceEnrolled = uiState.settings.hasCameraFaceEnrolled
                    GlassSettingRow(
                        icon = Icons.Rounded.Face,
                        title = stringResource(R.string.settings_camera_face_title),
                        subtitle = when {
                            faceEnrolled && uiState.settings.cameraFaceEnabled ->
                                stringResource(R.string.settings_camera_face_ready)
                            faceEnrolled ->
                                stringResource(R.string.settings_camera_face_off)
                            else ->
                                stringResource(R.string.settings_camera_face_setup)
                        },
                        onClick = {
                            if (faceEnrolled) {
                                onToggleCameraFace(!uiState.settings.cameraFaceEnabled)
                            } else {
                                onEnrollCameraFace()
                            }
                        },
                        testTag = "settings_camera_face_row",
                        trailing = {
                            if (faceEnrolled) {
                                LiquidGlassSwitch(
                                    checked = uiState.settings.cameraFaceEnabled,
                                    onCheckedChange = onToggleCameraFace,
                                    modifier = Modifier.testTag("settings_camera_face_switch")
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = "Enroll face",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    )

                    if (faceEnrolled) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 72.dp, end = 18.dp, bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            TextButton(
                                onClick = onEnrollCameraFace,
                                modifier = Modifier.testTag("settings_face_reenroll_button")
                            ) {
                                Text(stringResource(R.string.settings_camera_face_re_enroll))
                            }
                            TextButton(
                                onClick = onRemoveCameraFace,
                                modifier = Modifier.testTag("settings_face_remove_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_camera_face_remove),
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }

                    GlassHairlineDivider()

                    // 8. Lock Screen Background (Live Preview Customizer, Pitch Black Default)
                    val bgSubtitle = when (uiState.settings.lockBackgroundStyle) {
                        LockBackgroundStyle.PITCH_BLACK -> stringResource(R.string.settings_lock_bg_pitch_black)
                        LockBackgroundStyle.MIDNIGHT_OBSIDIAN -> stringResource(R.string.settings_lock_bg_obsidian)
                        LockBackgroundStyle.EMERALD_VAULT -> stringResource(R.string.settings_lock_bg_emerald)
                        LockBackgroundStyle.DEEP_SAPPHIRE -> stringResource(R.string.settings_lock_bg_sapphire)
                        LockBackgroundStyle.CUSTOM_IMAGE -> stringResource(R.string.settings_lock_bg_custom)
                    }
                    GlassSettingRow(
                        icon = Icons.Rounded.Wallpaper,
                        title = stringResource(R.string.settings_lock_bg_title),
                        subtitle = bgSubtitle,
                        onClick = onOpenLockBackground,
                        testTag = "settings_lock_bg_row",
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )

                    GlassHairlineDivider()

                    // 9. Change PIN
                    GlassSettingRow(
                        icon = Icons.Rounded.Password,
                        title = stringResource(R.string.settings_change_pin),
                        subtitle = stringResource(R.string.settings_change_pin_desc),
                        onClick = { showChangePinDialog = true },
                        testTag = "settings_change_pin_row",
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )

                    GlassHairlineDivider()

                    // 10. About Aegis Lock (Made by Wahidk + GitHub & Instagram links)
                    GlassSettingRow(
                        icon = Icons.Rounded.Info,
                        title = stringResource(R.string.settings_about_title),
                        subtitle = stringResource(R.string.settings_about_subtitle),
                        onClick = onOpenAbout,
                        testTag = "settings_about_row",
                        trailing = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showStealthDialog) {
        StealthModeDialog(
            currentMode = uiState.stealthMode,
            onDismiss = { showStealthDialog = false },
            onSelectMode = { mode ->
                showStealthDialog = false
                onSelectStealthMode(mode)
            }
        )
    }

    if (showChangePinDialog) {
        ChangePinDialog(
            onDismiss = { showChangePinDialog = false },
            onSubmit = onChangePin
        )
    }
}

@Composable
private fun StealthModeDialog(
    currentMode: AppStealthMode,
    onDismiss: () -> Unit,
    onSelectMode: (AppStealthMode) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.settings_stealth_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.settings_stealth_dialog_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                StealthOptionCard(
                    title = stringResource(R.string.settings_stealth_opt_calculator_title),
                    desc = stringResource(R.string.settings_stealth_opt_calculator_desc),
                    selected = currentMode == AppStealthMode.CALCULATOR,
                    testTag = "stealth_option_calculator",
                    onClick = { onSelectMode(AppStealthMode.CALCULATOR) }
                )
                StealthOptionCard(
                    title = stringResource(R.string.settings_stealth_opt_system_title),
                    desc = stringResource(R.string.settings_stealth_opt_system_desc),
                    selected = currentMode == AppStealthMode.SYSTEM_UTILITY,
                    testTag = "stealth_option_system",
                    onClick = { onSelectMode(AppStealthMode.SYSTEM_UTILITY) }
                )
                StealthOptionCard(
                    title = stringResource(R.string.settings_stealth_opt_hidden_title),
                    desc = stringResource(R.string.settings_stealth_opt_hidden_desc),
                    selected = currentMode == AppStealthMode.HIDDEN,
                    testTag = "stealth_option_hidden",
                    onClick = { onSelectMode(AppStealthMode.HIDDEN) }
                )
                StealthOptionCard(
                    title = stringResource(R.string.settings_stealth_opt_normal_title),
                    desc = stringResource(R.string.settings_stealth_opt_normal_desc),
                    selected = currentMode == AppStealthMode.NORMAL,
                    testTag = "stealth_option_normal",
                    onClick = { onSelectMode(AppStealthMode.NORMAL) }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun StealthOptionCard(
    title: String,
    desc: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            )
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Selected",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun GlassSettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String,
    trailing: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(21.dp)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        trailing()
    }
}

@Composable
private fun GlassHairlineDivider() {
    val glass = LocalLiquidGlass.current
    Spacer(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .height(1.dp)
            .background(glass.rimSoft.copy(alpha = if (glass.isDark) 0.55f else 0.45f))
    )
}

@Composable
private fun ChangePinDialog(
    onDismiss: () -> Unit,
    onSubmit: suspend (currentPin: String, newPin: String) -> PinChangeResult
) {
    val scope = rememberCoroutineScope()
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(stringResource(R.string.settings_change_pin)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = currentPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) currentPin = it },
                    label = { Text("Current PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("change_pin_current_input")
                )
                OutlinedTextField(
                    value = newPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) newPin = it },
                    label = { Text("New PIN (4–6 digits)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("change_pin_new_input")
                )
                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) confirmPin = it },
                    label = { Text("Confirm New PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("change_pin_confirm_input")
                )
                if (errorMsg != null) {
                    Text(
                        text = errorMsg.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (newPin.length < 4) {
                        errorMsg = "New PIN must be 4 to 6 digits."
                        return@Button
                    }
                    if (newPin != confirmPin) {
                        errorMsg = "New PIN confirmation does not match."
                        return@Button
                    }
                    scope.launch {
                        when (val res = onSubmit(currentPin, newPin)) {
                            is PinChangeResult.Success -> onDismiss()
                            is PinChangeResult.Error -> errorMsg = res.message
                        }
                    }
                },
                modifier = Modifier.testTag("change_pin_submit_button")
            ) {
                Text("Update PIN")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
