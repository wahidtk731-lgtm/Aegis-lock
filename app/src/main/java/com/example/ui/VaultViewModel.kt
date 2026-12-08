package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AegisLockApplication
import com.example.data.model.InstalledAppInfo
import com.example.data.model.PermissionSnapshot
import com.example.data.model.SecuritySettings
import com.example.security.BiometricAuthHelper
import com.example.security.PinVerifyResult
import com.example.service.AppLockAccessibilityService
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
    val permissions: PermissionSnapshot = PermissionSnapshot(),
    val biometricAvailable: Boolean = false,
    val searchQuery: String = "",
    val selectedFilter: AppFilter = AppFilter.ALL,
    val snackbarMessage: String? = null
) {
    val totalLockedCount: Int
        get() = effectiveLockedPackages.size

    val lockedSystemCount: Int
        get() = installedApps.count { it.isSystemApp && it.packageName in effectiveLockedPackages }

    val systemAppCount: Int
        get() = installedApps.count { it.isSystemApp }

    val userAppCount: Int
        get() = installedApps.size - systemAppCount

    val isGuardActive: Boolean
        get() = permissions.isAccessibilityEnabled

    val isUninstallProtected: Boolean
        get() = permissions.isDeviceAdminActive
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

    private val coreFlow = combine(
        securityPrefs.settings,
        appLockRepo.effectiveLockedPackages,
        _installedApps,
        _permissions,
        AppLockAccessibilityService.isConnected
    ) { settings, lockedPackages, installed, perms, serviceConnected ->
        CoreData(
            settings = settings,
            lockedPackages = lockedPackages,
            installedApps = installed,
            permissions = perms.copy(
                isAccessibilityEnabled = serviceConnected || perms.isAccessibilityEnabled
            )
        )
    }

    private val uiMetaFlow = combine(
        _isInitialized,
        _isVaultUnlocked,
        _isScanningApps,
        _searchQuery,
        _selectedFilter
    ) { init, unlocked, scanning, query, filter ->
        UiMeta(init, unlocked, scanning, query, filter)
    }

    val uiState: StateFlow<VaultUiState> = combine(
        coreFlow,
        uiMetaFlow,
        _biometricAvailable,
        _snackbarMessage
    ) { core, meta, bioAvail, snackbar ->
        VaultUiState(
            isInitialized = meta.isInitialized,
            settings = core.settings,
            isVaultUnlocked = meta.isVaultUnlocked,
            installedApps = core.installedApps,
            isScanningApps = meta.isScanningApps,
            effectiveLockedPackages = core.lockedPackages,
            permissions = core.permissions,
            biometricAvailable = bioAvail,
            searchQuery = meta.searchQuery,
            selectedFilter = meta.selectedFilter,
            snackbarMessage = snackbar
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = VaultUiState()
    )

    init {
        viewModelScope.launch {
            securityPrefs.settings.first()
            _isInitialized.value = true
        }
        refreshInstalledApps()
    }

    fun refreshPermissions() {
        val prevAdmin = _permissions.value.isDeviceAdminActive
        val snapshot = PermissionHelper.snapshot(app)
        _permissions.value = snapshot
        _biometricAvailable.value = BiometricAuthHelper.canAuthenticate(app)

        // When user newly activates Device Admin Uninstall Protection, automatically guard
        // Settings and Package Installer so nobody can disable or uninstall Aegis Lock.
        if (!prevAdmin && snapshot.isDeviceAdminActive) {
            autoGuardUninstallPaths()
        }
    }

    fun refreshInstalledApps() {
        viewModelScope.launch {
            _isScanningApps.value = true
            _installedApps.value = appsScanner.scanInstalledApps()
            _isScanningApps.value = false
        }
    }

    suspend fun completePinSetup(pin: String, enableBiometrics: Boolean): Boolean {
        if (!pinManager.isValidPinFormat(pin)) return false
        pinManager.saveNewPin(pin)
        securityPrefs.setBiometricEnabled(enableBiometrics && _biometricAvailable.value)
        _permissions.value = PermissionHelper.snapshot(app)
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
                _snackbarMessage.value = "PIN updated"
                PinChangeResult.Success
            }
            is PinVerifyResult.Invalid -> {
                PinChangeResult.Error("Wrong current PIN (${check.attemptsRemaining} tries left).")
            }
            is PinVerifyResult.LockedOut -> {
                PinChangeResult.Error("Wait ${check.remainingSeconds}s before trying again.")
            }
        }
    }

    fun disableUninstallProtection() {
        PermissionHelper.disableDeviceAdmin(app)
        _permissions.value = PermissionHelper.snapshot(app)
        _snackbarMessage.value = "Uninstall protection turned off"
    }

    fun toggleAppLock(appInfo: InstalledAppInfo, locked: Boolean) {
        viewModelScope.launch {
            appLockRepo.toggleAppLock(appInfo.packageName, appInfo.isSystemApp, locked)
            if (locked) {
                relockEngine.lockAllNow()
            }
        }
    }

    fun setBiometricEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !_biometricAvailable.value) {
                _snackbarMessage.value = "No biometrics set up on this device."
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

    private fun autoGuardUninstallPaths() {
        viewModelScope.launch {
            val guardKeywords = listOf("com.android.settings", "packageinstaller")
            val candidates = _installedApps.value.filter { appInfo ->
                guardKeywords.any { key -> appInfo.packageName.contains(key, ignoreCase = true) }
            }
            candidates.forEach { appInfo ->
                appLockRepo.toggleAppLock(appInfo.packageName, appInfo.isSystemApp, true)
            }
            if (candidates.isNotEmpty()) {
                _snackbarMessage.value = "Uninstall Protection active — Settings & Installer locked"
            } else {
                _snackbarMessage.value = "Uninstall Protection active"
            }
        }
    }

    private data class CoreData(
        val settings: SecuritySettings,
        val lockedPackages: Set<String>,
        val installedApps: List<InstalledAppInfo>,
        val permissions: PermissionSnapshot
    )

    private data class UiMeta(
        val isInitialized: Boolean,
        val isVaultUnlocked: Boolean,
        val isScanningApps: Boolean,
        val searchQuery: String,
        val selectedFilter: AppFilter
    )
}
