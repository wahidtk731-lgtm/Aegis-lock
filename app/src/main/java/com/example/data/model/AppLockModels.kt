package com.example.data.model

enum class RelockMode(val storageKey: String) {
    IMMEDIATE("IMMEDIATE"),
    SCREEN_OFF("SCREEN_OFF"),
    TIMER("TIMER");

    companion object {
        fun fromKey(key: String?): RelockMode =
            entries.firstOrNull { it.storageKey == key } ?: IMMEDIATE
    }
}

enum class LockBackgroundStyle(val storageKey: String) {
    PITCH_BLACK("PITCH_BLACK"),
    MIDNIGHT_OBSIDIAN("MIDNIGHT_OBSIDIAN"),
    EMERALD_VAULT("EMERALD_VAULT"),
    DEEP_SAPPHIRE("DEEP_SAPPHIRE"),
    CUSTOM_IMAGE("CUSTOM_IMAGE");

    companion object {
        fun fromKey(key: String?): LockBackgroundStyle =
            entries.firstOrNull { it.storageKey == key } ?: PITCH_BLACK
    }
}

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val isSystemEssential: Boolean,
    val hasLauncherEntry: Boolean
)

data class SecuritySettings(
    val hasPin: Boolean = false,
    val pinLength: Int = 4,
    val biometricEnabled: Boolean = false,
    val cameraFaceEnabled: Boolean = false,
    val hasCameraFaceEnrolled: Boolean = false,
    val lockBackgroundStyle: LockBackgroundStyle = LockBackgroundStyle.PITCH_BLACK,
    val lockBackgroundDim: Float = 0.45f,
    val protectionEnabled: Boolean = true,
    val relockMode: RelockMode = RelockMode.IMMEDIATE,
    val relockTimerMinutes: Int = 5,
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L
)

data class PermissionSnapshot(
    val isAccessibilityEnabled: Boolean = false,
    val isDeviceAdminActive: Boolean = false,
    val isLauncherIconHidden: Boolean = false
)
