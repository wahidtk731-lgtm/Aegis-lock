package com.example.data.model

import com.example.data.local.LockProfileEntity

enum class RelockMode(val storageKey: String) {
    IMMEDIATE("IMMEDIATE"),
    SCREEN_OFF("SCREEN_OFF"),
    TIMER("TIMER");

    companion object {
        fun fromKey(key: String?): RelockMode =
            entries.firstOrNull { it.storageKey == key } ?: IMMEDIATE
    }
}

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val isSystemEssential: Boolean,
    val hasLauncherEntry: Boolean
)

data class ProfileWithApps(
    val profile: LockProfileEntity,
    val packageNames: Set<String>
)

data class SecuritySettings(
    val hasPin: Boolean = false,
    val pinLength: Int = 4,
    val biometricEnabled: Boolean = false,
    val protectionEnabled: Boolean = false,
    val relockMode: RelockMode = RelockMode.IMMEDIATE,
    val relockTimerMinutes: Int = 5,
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L,
    val starterProfilesSeeded: Boolean = false
)

data class PermissionSnapshot(
    val hasUsageStats: Boolean = false,
    val hasOverlay: Boolean = false,
    val hasNotifications: Boolean = true
) {
    val allCoreGranted: Boolean
        get() = hasUsageStats && hasOverlay
}
