package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AegisLockApplication
import com.example.data.model.InstalledAppInfo
import com.example.data.model.PermissionSnapshot
import com.example.data.model.ProfileWithApps
import com.example.data.model.RelockMode
import com.example.data.model.SecuritySettings
import com.example.security.BiometricAuthHelper
import com.example.security.PinVerifyResult
import com.example.service.AppLockMonitorService
import com.example.system.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppFilter {
    ALL, SYSTEM, USER, LOCKED
}

enum class VaultTab {
    VAULT, APPS, PROFILES, SETTINGS
}

sealed class PinChangeResult {
    data object Success : PinChangeResult()
    data class Error(val message: String) : PinChangeResult()
}

data class VaultUiState(
    val isInitialized: Boolean = false,
    val settings: SecuritySettings = SecuritySettings(),
    val isVaultUnlocked: Boolean = false,
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val isScanningApps: Boolean = true,
    val effectiveLockedPackages: Set<String> = emptySet(),
    val profiles: List<ProfileWithApps> = emptyList(),
    val activeProfile: ProfileWithApps? = null,
    val permissions: PermissionSnapshot = PermissionSnapshot(),
    val isServiceRunning: Boolean = false,
    val unlockedSessionCount: Int = 0,
    val biometricAvailable: Boolean = false,
    val searchQuery: String = "",
    val selectedFilter: AppFilter = AppFilter.ALL,
    val snackbarMessage: String? = null
) {
    val lockedSystemCount: Int
        get() = installedApps.count { it.isSystemApp && it.packageName in effectiveLockedPackages }

    val lockedUserCount: Int
        get() = installedApps.count { !it.isSystemApp && it.packageName in effectiveLockedPackages }

    val totalLockedCount: Int
        get() = effectiveLockedPackages.size

    val systemEssentials: List<InstalledAppInfo>
        get() = installedApps.filter { it.isSystemEssential }

    val filteredApps: List<InstalledAppInfo>
        get() {
            val q = searchQuery.trim().lowercase()
            return installedApps.filter { app ->
                val matchesFilter = when (selectedFilter) {
                    AppFilter.ALL -> true
                    AppFilter.SYSTEM -> app.isSystemApp
                    AppFilter.USER -> !app.isSystemApp
                    AppFilter.LOCKED -> app.packageName in effectiveLockedPackages
                }
                val matchesQuery = q.isEmpty() ||
                    app.label.lowercase().contains(q) ||
                    app.packageName.lowercase().contains(q)
                matchesFilter && matchesQuery
            }
        }
}

class VaultViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AegisLockApplication
    private val appLockRepo = app.appLockRepository
    private val securityPrefs = app.securityPrefsRepository
    private val pinManager = app.pinSecurityManager
    private val relockEngine = app.relockEngine
    val appsScanner = app.installedAppsScanner

    private val _isInitialized = MutableStateFlow(false)
    private val _isVaultUnlocked = MutableStateFlow(false)
    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    private val _isScanningApps = MutableStateFlow(true)
    private val _permissions = MutableStateFlow(PermissionHelper.snapshot(application))
    private val _biometricAvailable = MutableStateFlow(BiometricAuthHelper.canAuthenticate(application))
    private val _searchQuery = MutableStateFlow("")
    private val _selectedFilter = MutableStateFlow(AppFilter.ALL)
    private val _snackbarMessage = MutableStateFlow<String?>(null)

    private val coreDataFlow = combine(
        securityPrefs.settings,
        appLockRepo.effectiveLockedPackages,
        appLockRepo.profiles,
        appLockRepo.activeProfile,
        _installedApps
    ) { settings, lockedPackages, profiles, activeProfile, installed ->
        CoreData(settings, lockedPackages, profiles, activeProfile, installed)
    }

    private val metaStateFlow = combine(
        _isInitialized,
        _isVaultUnlocked,
        _isScanningApps,
        _permissions,
        _biometricAvailable
    ) { init, unlocked, scanning, perms, bioAvail ->
        MetaState(init, unlocked, scanning, perms, bioAvail)
    }

    private val uiFilterFlow = combine(
        AppLockMonitorService.isRunning,
        relockEngine.unlockedSessionCount,
        _searchQuery,
        _selectedFilter,
        _snackbarMessage
    ) { running, sessionCount, query, filter, snackbar ->
        FilterAndRuntime(running, sessionCount, query, filter, snackbar)
    }

    val uiState: StateFlow<VaultUiState> = combine(
        coreDataFlow,
        metaStateFlow,
        uiFilterFlow
    ) { core, meta, runtime ->
        VaultUiState(
            isInitialized = meta.isInitialized,
            settings = core.settings,
            isVaultUnlocked = meta.isVaultUnlocked,
            installedApps = core.installedApps,
            isScanningApps = meta.isScanningApps,
            effectiveLockedPackages = core.lockedPackages,
            profiles = core.profiles,
            activeProfile = core.activeProfile,
            permissions = meta.permissions,
            isServiceRunning = runtime.isServiceRunning,
            unlockedSessionCount = runtime.unlockedSessionCount,
            biometricAvailable = meta.biometricAvailable,
            searchQuery = runtime.searchQuery,
            selectedFilter = runtime.selectedFilter,
            snackbarMessage = runtime.snackbarMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = VaultUiState()
    )

    init {
        viewModelScope.launch {
            val initialSettings = securityPrefs.settings.first()
            _isInitialized.value = true
            if (initialSettings.protectionEnabled &&
                initialSettings.hasPin &&
                PermissionHelper.hasUsageStatsPermission(app)
            ) {
                AppLockMonitorService.start(app)
            }
        }
        refreshInstalledApps()
    }

    fun refreshPermissions() {
        val snapshot = PermissionHelper.snapshot(app)
        _permissions.value = snapshot
        _biometricAvailable.value = BiometricAuthHelper.canAuthenticate(app)

        viewModelScope.launch {
            val settings = securityPrefs.settings.first()
            if (settings.protectionEnabled && settings.hasPin && snapshot.hasUsageStats) {
                if (!AppLockMonitorService.isRunning.value) {
                    AppLockMonitorService.start(app)
                }
            }
        }
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _isScanningApps.value = true
            val scanned = appsScanner.scanInstalledApps()
            _installedApps.value = scanned
            _isScanningApps.value = false

            val settings = securityPrefs.settings.first()
            if (!settings.starterProfilesSeeded && scanned.isNotEmpty()) {
                appLockRepo.seedStarterProfilesIfEmpty(scanned)
                securityPrefs.markStarterProfilesSeeded()
            }
        }
    }

    suspend fun completePinSetup(pin: String, enableBiometrics: Boolean): Boolean {
        if (!pinManager.isValidPinFormat(pin)) return false
        pinManager.saveNewPin(pin)
        securityPrefs.setBiometricEnabled(enableBiometrics && _biometricAvailable.value)
        val perms = PermissionHelper.snapshot(app)
        _permissions.value = perms
        if (perms.hasUsageStats) {
            securityPrefs.setProtectionEnabled(true)
            AppLockMonitorService.start(app)
        }
        _isVaultUnlocked.value = true
        return true
    }

    suspend fun verifyVaultPin(pin: String): PinVerifyResult {
        val result = pinManager.verifyPin(pin)
        if (result is PinVerifyResult.Success) {
            _isVaultUnlocked.value = true
        }
        return result
    }

    fun unlockVaultWithBiometric() {
        _isVaultUnlocked.value = true
    }

    suspend fun changeMasterPin(currentPin: String, newPin: String): PinChangeResult {
        if (!pinManager.isValidPinFormat(newPin)) {
            return PinChangeResult.Error("New PIN must be 4 to 6 digits.")
        }
        return when (val check = pinManager.verifyPin(currentPin)) {
            is PinVerifyResult.Success -> {
                pinManager.saveNewPin(newPin)
                _snackbarMessage.value = "Master PIN updated"
                PinChangeResult.Success
            }
            is PinVerifyResult.Invalid -> {
                PinChangeResult.Error("Current PIN is incorrect (${check.attemptsRemaining} tries left).")
            }
            is PinVerifyResult.LockedOut -> {
                PinChangeResult.Error("Locked out for ${check.remainingSeconds}s after failed attempts.")
            }
        }
    }

    fun setProtectionEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val perms = PermissionHelper.snapshot(app)
            _permissions.value = perms
            if (enabled && !perms.hasUsageStats) {
                _snackbarMessage.value = "Enable Usage Access first to arm live protection."
                securityPrefs.setProtectionEnabled(false)
                return@launch
            }
            securityPrefs.setProtectionEnabled(enabled)
            if (enabled) {
                AppLockMonitorService.start(app)
                _snackbarMessage.value = "Aegis Shield armed"
            } else {
                AppLockMonitorService.stop(app)
                _snackbarMessage.value = "Aegis Shield paused"
            }
        }
    }

    fun lockAllNow() {
        relockEngine.lockAllNow()
        _snackbarMessage.value = "All unlocked app sessions sealed"
    }

    fun toggleAppLock(appInfo: InstalledAppInfo, locked: Boolean) {
        viewModelScope.launch {
            appLockRepo.toggleAppLock(appInfo.packageName, appInfo.isSystemApp, locked)
            if (locked) {
                relockEngine.lockAllNow()
            }
        }
    }

    fun lockAllSystemEssentials() {
        viewModelScope.launch {
            val essentials = _installedApps.value.filter { it.isSystemEssential }
            if (essentials.isNotEmpty()) {
                appLockRepo.lockMultipleApps(essentials)
                relockEngine.lockAllNow()
                _snackbarMessage.value = "Guarded ${essentials.size} system essential apps"
            }
        }
    }

    fun activateProfile(profileId: Long?) {
        viewModelScope.launch {
            appLockRepo.activateProfile(profileId)
            relockEngine.lockAllNow()
            val label = if (profileId == null) {
                "Switched to Custom Lock List"
            } else {
                val name = uiState.value.profiles.firstOrNull { it.profile.id == profileId }?.profile?.name
                "Profile activated: ${name ?: "Selected"}"
            }
            _snackbarMessage.value = label
        }
    }

    fun saveProfile(
        existingId: Long?,
        name: String,
        description: String,
        iconKey: String,
        packageNames: Set<String>
    ) {
        if (name.isBlank() || packageNames.isEmpty()) return
        viewModelScope.launch {
            appLockRepo.saveProfile(existingId, name, description, iconKey, packageNames)
            _snackbarMessage.value = if (existingId == null) {
                "Profile \"$name\" created"
            } else {
                "Profile \"$name\" updated"
            }
        }
    }

    fun deleteProfile(profileId: Long) {
        viewModelScope.launch {
            appLockRepo.deleteProfile(profileId)
            _snackbarMessage.value = "Profile deleted"
        }
    }

    fun setRelockMode(mode: RelockMode) {
        viewModelScope.launch {
            securityPrefs.setRelockMode(mode)
            relockEngine.lockAllNow()
        }
    }

    fun setRelockTimerMinutes(minutes: Int) {
        viewModelScope.launch {
            securityPrefs.setRelockTimerMinutes(minutes)
        }
    }

    fun setBiometricEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !_biometricAvailable.value) {
                _snackbarMessage.value = "No biometrics enrolled on this device"
                return@launch
            }
            securityPrefs.setBiometricEnabled(enabled)
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectFilter(filter: AppFilter) {
        _selectedFilter.value = filter
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    private data class CoreData(
        val settings: SecuritySettings,
        val lockedPackages: Set<String>,
        val profiles: List<ProfileWithApps>,
        val activeProfile: ProfileWithApps?,
        val installedApps: List<InstalledAppInfo>
    )

    private data class MetaState(
        val isInitialized: Boolean,
        val isVaultUnlocked: Boolean,
        val isScanningApps: Boolean,
        val permissions: PermissionSnapshot,
        val biometricAvailable: Boolean
    )

    private data class FilterAndRuntime(
        val isServiceRunning: Boolean,
        val unlockedSessionCount: Int,
        val searchQuery: String,
        val selectedFilter: AppFilter,
        val snackbarMessage: String?
    )
}
