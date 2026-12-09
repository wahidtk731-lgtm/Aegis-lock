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

enum class AppStealthMode(val storageKey: String) {
    NORMAL("NORMAL"),
    CALCULATOR("CALCULATOR"),
    SYSTEM_UTILITY("SYSTEM_UTILITY"),
    HIDDEN("HIDDEN");

    companion object {
        fun fromKey(key: String?): AppStealthMode =
            entries.firstOrNull { it.storageKey == key } ?: NORMAL
    }
}

enum class RecentsPrivacyMode(val storageKey: String) {
    FULL_SHIELD("FULL_SHIELD"),
    PER_CARD("PER_CARD");

    companion object {
        fun fromKey(key: String?): RecentsPrivacyMode =
            entries.firstOrNull { it.storageKey == key } ?: FULL_SHIELD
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
    val recentsPrivacyMode: RecentsPrivacyMode = RecentsPrivacyMode.FULL_SHIELD,
    val protectionEnabled: Boolean = true,
    val relockMode: RelockMode = RelockMode.IMMEDIATE,
    val relockTimerMinutes: Int = 5,
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L
)

data class PermissionSnapshot(
    val isAccessibilityEnabled: Boolean = false,
    val isDeviceAdminActive: Boolean = false,
    val isBatteryUnrestricted: Boolean = false,
    val stealthMode: AppStealthMode = AppStealthMode.NORMAL
) {
    val isLauncherIconHidden: Boolean
        get() = stealthMode != AppStealthMode.NORMAL
}
