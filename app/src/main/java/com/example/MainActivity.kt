package com.example

import android.Manifest
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.security.BiometricAuthHelper
import com.example.security.PinVerifyResult
import com.example.system.PermissionHelper
import com.example.ui.VaultTab
import com.example.ui.VaultUiState
import com.example.ui.VaultViewModel
import com.example.ui.components.PinSetupScreen
import com.example.ui.components.PinVaultGateLayout
import com.example.ui.components.rememberCooldownRemainingSeconds
import com.example.ui.lock.LockScreenActivity
import com.example.ui.screens.AppsScreen
import com.example.ui.screens.ProfilesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VaultDashboardScreen
import com.example.ui.theme.AegisLockTheme
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {

    private val viewModel: VaultViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        setContent {
            AegisLockTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val lifecycleOwner = LocalLifecycleOwner.current

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            viewModel.refreshPermissions()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                AegisLockRoot(
                    activity = this@MainActivity,
                    uiState = uiState,
                    viewModel = viewModel
                )
            }
        }
    }
}

@Composable
private fun AegisLockRoot(
    activity: FragmentActivity,
    uiState: VaultUiState,
    viewModel: VaultViewModel
) {
    val scope = rememberCoroutineScope()

    when {
        !uiState.isInitialized -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }

        !uiState.settings.hasPin -> {
            PinSetupScreen(
                biometricAvailable = uiState.biometricAvailable,
                onSetupComplete = { pin, enableBio ->
                    scope.launch {
                        viewModel.completePinSetup(pin, enableBio)
                    }
                },
                modifier = Modifier.safeDrawingPadding()
            )
        }

        !uiState.isVaultUnlocked -> {
            VaultSelfUnlockGate(
                activity = activity,
                uiState = uiState,
                onVerifyPin = { viewModel.verifyVaultPin(it) },
                onBiometricSuccess = { viewModel.unlockVaultWithBiometric() }
            )
        }

        else -> {
            AegisMainShell(
                uiState = uiState,
                viewModel = viewModel
            )
        }
    }
}

@Composable
private fun VaultSelfUnlockGate(
    activity: FragmentActivity,
    uiState: VaultUiState,
    onVerifyPin: suspend (String) -> PinVerifyResult,
    onBiometricSuccess: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var pinInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var shakeKey by remember { mutableIntStateOf(0) }
    var autoPrompted by remember { mutableStateOf(false) }

    val biometricReady = uiState.settings.biometricEnabled && uiState.biometricAvailable
    val cooldownSec = rememberCooldownRemainingSeconds(uiState.settings.lockoutUntilEpochMs)

    val promptTitle = stringResource(R.string.biometric_prompt_title)
    val promptSub = stringResource(R.string.biometric_prompt_subtitle)
    val usePinText = stringResource(R.string.biometric_use_pin)

    fun launchBiometric() {
        if (!biometricReady || cooldownSec > 0L) return
        BiometricAuthHelper.authenticate(
            activity = activity,
            title = promptTitle,
            subtitle = promptSub,
            negativeButtonText = usePinText,
            onSuccess = onBiometricSuccess,
            onFallbackToPin = {},
            onError = { msg -> errorMsg = msg }
        )
    }

    LaunchedEffect(biometricReady, cooldownSec) {
        if (biometricReady && cooldownSec <= 0L && !autoPrompted) {
            autoPrompted = true
            launchBiometric()
        }
    }

    fun submitCandidate(candidate: String) {
        scope.launch {
            when (val result = onVerifyPin(candidate)) {
                is PinVerifyResult.Success -> Unit
                is PinVerifyResult.Invalid -> {
                    errorMsg = "Incorrect PIN (${result.attemptsRemaining} tries left)"
                    pinInput = ""
                    shakeKey++
                }
                is PinVerifyResult.LockedOut -> {
                    errorMsg = null
                    pinInput = ""
                    shakeKey++
                }
            }
        }
    }

    PinVaultGateLayout(
        title = stringResource(R.string.unlock_vault_title),
        subtitle = stringResource(R.string.unlock_app_subtitle),
        pin = pinInput,
        expectedLength = uiState.settings.pinLength,
        allowVariableLength = false,
        errorMessage = errorMsg,
        errorShakeKey = shakeKey,
        lockoutRemainingSec = cooldownSec,
        showBiometricButton = biometricReady,
        onDigitPress = { digit ->
            errorMsg = null
            if (pinInput.length < uiState.settings.pinLength) {
                val updated = pinInput + digit
                pinInput = updated
                if (updated.length == uiState.settings.pinLength) {
                    submitCandidate(updated)
                }
            }
        },
        onBackspace = {
            errorMsg = null
            if (pinInput.isNotEmpty()) {
                pinInput = pinInput.dropLast(1)
            }
        },
        onConfirm = {
            if (pinInput.length >= 4) submitCandidate(pinInput)
        },
        onBiometricClick = { launchBiometric() },
        modifier = Modifier.safeDrawingPadding()
    )
}

private data class NavDestinationItem(
    val tab: VaultTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

@Composable
private fun AegisMainShell(
    uiState: VaultUiState,
    viewModel: VaultViewModel
) {
    val context = LocalContext.current
    var currentTab by rememberSaveable { mutableStateOf(VaultTab.VAULT) }
    val snackbarHostState = remember { SnackbarHostState() }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    // Handle back button gracefully from secondary tabs back to Vault home
    BackHandler(enabled = currentTab != VaultTab.VAULT) {
        currentTab = VaultTab.VAULT
    }

    val destinations = remember {
        listOf(
            NavDestinationItem(
                tab = VaultTab.VAULT,
                labelRes = R.string.nav_vault,
                selectedIcon = Icons.Rounded.Shield,
                unselectedIcon = Icons.Outlined.Shield,
                testTag = "nav_tab_vault"
            ),
            NavDestinationItem(
                tab = VaultTab.APPS,
                labelRes = R.string.nav_apps,
                selectedIcon = Icons.Rounded.Apps,
                unselectedIcon = Icons.Outlined.Apps,
                testTag = "nav_tab_apps"
            ),
            NavDestinationItem(
                tab = VaultTab.PROFILES,
                labelRes = R.string.nav_profiles,
                selectedIcon = Icons.Rounded.Tune,
                unselectedIcon = Icons.Outlined.Tune,
                testTag = "nav_tab_profiles"
            ),
            NavDestinationItem(
                tab = VaultTab.SETTINGS,
                labelRes = R.string.nav_settings,
                selectedIcon = Icons.Rounded.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                testTag = "nav_tab_settings"
            )
        )
    }

    fun launchTestLockGate() {
        val samplePkg = uiState.effectiveLockedPackages.firstOrNull()
            ?: uiState.systemEssentials.firstOrNull()?.packageName
            ?: context.packageName
        context.startActivity(
            LockScreenActivity.createIntent(
                context = context,
                targetPackage = samplePkg,
                isTestMode = true
            )
        )
    }

    fun openUsageAccessSettings() {
        runCatching { context.startActivity(PermissionHelper.createUsageAccessIntent(context)) }
    }

    fun openOverlaySettings() {
        runCatching { context.startActivity(PermissionHelper.createOverlayIntent(context)) }
    }

    fun requestNotificationPerm() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.refreshPermissions()
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentTab == dest.tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = dest.tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(dest.labelRes),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentTab == dest.tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = dest.tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(dest.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        VaultTab.VAULT -> VaultDashboardScreen(
                            uiState = uiState,
                            onToggleProtection = { viewModel.setProtectionEnabled(it) },
                            onLockAllNow = { viewModel.lockAllNow() },
                            onTestLockGate = { launchTestLockGate() },
                            onNavigateToApps = { filter ->
                                viewModel.selectFilter(filter)
                                currentTab = VaultTab.APPS
                            },
                            onNavigateToProfiles = { currentTab = VaultTab.PROFILES },
                            onOpenUsageAccess = { openUsageAccessSettings() },
                            onOpenOverlaySettings = { openOverlaySettings() },
                            onRequestNotificationPermission = { requestNotificationPerm() }
                        )

                        VaultTab.APPS -> AppsScreen(
                            uiState = uiState,
                            scanner = viewModel.appsScanner,
                            onSearchQueryChange = { viewModel.updateSearchQuery(it) },
                            onSelectFilter = { viewModel.selectFilter(it) },
                            onToggleAppLock = { app, locked -> viewModel.toggleAppLock(app, locked) },
                            onLockAllSystemEssentials = { viewModel.lockAllSystemEssentials() },
                            onRefreshApps = { viewModel.refreshInstalledApps() }
                        )

                        VaultTab.PROFILES -> ProfilesScreen(
                            uiState = uiState,
                            scanner = viewModel.appsScanner,
                            onActivateProfile = { viewModel.activateProfile(it) },
                            onSaveProfile = { id, name, desc, icon, pkgs ->
                                viewModel.saveProfile(id, name, desc, icon, pkgs)
                            },
                            onDeleteProfile = { viewModel.deleteProfile(it) }
                        )

                        VaultTab.SETTINGS -> SettingsScreen(
                            uiState = uiState,
                            onSelectRelockMode = { viewModel.setRelockMode(it) },
                            onSelectRelockMinutes = { viewModel.setRelockTimerMinutes(it) },
                            onToggleBiometric = { viewModel.setBiometricEnabled(it) },
                            onChangePin = { current, newPin -> viewModel.changeMasterPin(current, newPin) },
                            onTestLockGate = { launchTestLockGate() },
                            onOpenUsageAccess = { openUsageAccessSettings() },
                            onOpenOverlaySettings = { openOverlaySettings() }
                        )
                    }
                }
            }
        }
    }
}
