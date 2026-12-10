package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AppStealthMode
import com.example.security.BiometricAuthHelper
import com.example.security.PinVerifyResult
import com.example.system.PermissionHelper
import com.example.ui.VaultUiState
import com.example.ui.VaultViewModel
import com.example.ui.components.CalculatorDisguiseScreen
import com.example.ui.components.LiquidGlassBackdrop
import com.example.ui.components.PinSetupScreen
import com.example.ui.components.PinVaultGateLayout
import com.example.ui.components.rememberCooldownRemainingSeconds
import com.example.ui.lock.FaceScanOutcome
import com.example.ui.lock.FaceUnlockBridgeActivity
import com.example.ui.screens.AboutScreen
import com.example.ui.screens.AppsScreen
import com.example.ui.screens.LockBackgroundScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AegisLockTheme
import kotlinx.coroutines.launch

private enum class VaultSubScreen {
    APPS,
    SETTINGS,
    LOCK_BACKGROUND,
    ABOUT
}

class MainActivity : FragmentActivity() {

    private val viewModel: VaultViewModel by viewModels()
    private val launchedAsCalculator = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Conceal Aegis Lock's own preview in Recents and prevent screenshots
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        launchedAsCalculator.value = isCalculatorLaunchIntent(intent)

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
                    viewModel = viewModel,
                    preferCalculatorGate = launchedAsCalculator.value
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val fromCalc = isCalculatorLaunchIntent(intent)
        launchedAsCalculator.value = fromCalc
        if (fromCalc) {
            viewModel.lockVaultSession()
        }
    }

    private fun isCalculatorLaunchIntent(launchIntent: Intent?): Boolean {
        val componentClass = launchIntent?.component?.className.orEmpty()
        if (componentClass == PermissionHelper.CALCULATOR_ALIAS_CLASS) return true
        val isLauncherMain = launchIntent?.action == Intent.ACTION_MAIN &&
            launchIntent.hasCategory(Intent.CATEGORY_LAUNCHER)
        return isLauncherMain && PermissionHelper.getStealthMode(this) == AppStealthMode.CALCULATOR
    }
}

@Composable
private fun AegisLockRoot(
    activity: FragmentActivity,
    uiState: VaultUiState,
    viewModel: VaultViewModel,
    preferCalculatorGate: Boolean
) {
    val scope = rememberCoroutineScope()

    when {
        !uiState.isInitialized -> {
            LiquidGlassBackdrop {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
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

        !uiState.isVaultUnlocked && preferCalculatorGate -> {
            CalculatorDisguiseScreen(
                onTryUnlockPin = { candidate -> viewModel.verifyCalculatorPin(candidate) }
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
            AegisSingleScreenShell(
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
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pinInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isVerifying by remember { mutableStateOf(false) }
    var autoPrompted by remember { mutableStateOf(false) }
    var pinInteractionStarted by remember { mutableStateOf(false) }
    var activeBiometricPrompt by remember { mutableStateOf<BiometricPrompt?>(null) }

    val biometricReady = uiState.settings.biometricEnabled && uiState.biometricAvailable
    val cameraFaceReady = uiState.settings.cameraFaceEnabled &&
        uiState.settings.hasCameraFaceEnrolled &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    val cooldownSec = rememberCooldownRemainingSeconds(uiState.settings.lockoutUntilEpochMs)

    val promptTitle = stringResource(R.string.biometric_prompt_title)
    val promptSub = stringResource(R.string.biometric_prompt_subtitle)
    val usePinText = stringResource(R.string.biometric_use_pin)
    val vaultTitle = stringResource(R.string.unlock_vault_title)

    fun cancelActivePrompts() {
        runCatching { activeBiometricPrompt?.cancelAuthentication() }
        activeBiometricPrompt = null
        FaceUnlockBridgeActivity.cancelActiveScanner()
    }

    fun launchBiometric() {
        if (!biometricReady || cooldownSec > 0L) return
        FaceUnlockBridgeActivity.cancelActiveScanner()
        activeBiometricPrompt = BiometricAuthHelper.authenticate(
            activity = activity,
            title = promptTitle,
            subtitle = promptSub,
            negativeButtonText = usePinText,
            onSuccess = {
                activeBiometricPrompt = null
                onBiometricSuccess()
            },
            onFallbackToPin = {
                activeBiometricPrompt = null
            },
            onError = { msg ->
                activeBiometricPrompt = null
                errorMsg = msg
            }
        )
    }

    fun launchCameraFace() {
        if (!cameraFaceReady || cooldownSec > 0L) return
        runCatching { activeBiometricPrompt?.cancelAuthentication() }
        activeBiometricPrompt = null
        FaceUnlockBridgeActivity.launchVerify(
            context = context,
            appLabel = vaultTitle,
            canUseFingerprint = biometricReady,
            onOutcome = { outcome ->
                activity.runOnUiThread {
                    when (outcome) {
                        FaceScanOutcome.VERIFIED -> onBiometricSuccess()
                        FaceScanOutcome.SWITCH_TO_FINGERPRINT -> launchBiometric()
                        FaceScanOutcome.FALLBACK_TO_PIN -> {
                            autoPrompted = true
                        }
                    }
                }
            }
        )
    }

    LaunchedEffect(Unit) {
        if (cooldownSec <= 0L && !autoPrompted && !pinInteractionStarted) {
            autoPrompted = true
            when {
                biometricReady -> launchBiometric()
                cameraFaceReady -> launchCameraFace()
            }
        }
    }

    fun submitCandidate(candidate: String) {
        if (isVerifying) return
        isVerifying = true
        cancelActivePrompts()
        scope.launch {
            try {
                when (val result = onVerifyPin(candidate)) {
                    is PinVerifyResult.Success -> cancelActivePrompts()
                    is PinVerifyResult.Invalid -> {
                        errorMsg = "Wrong PIN (${result.attemptsRemaining} tries left)"
                        pinInput = ""
                    }
                    is PinVerifyResult.LockedOut -> {
                        errorMsg = null
                        pinInput = ""
                    }
                }
            } finally {
                isVerifying = false
            }
        }
    }

    PinVaultGateLayout(
        title = vaultTitle,
        subtitle = stringResource(R.string.unlock_app_subtitle),
        pin = pinInput,
        expectedLength = uiState.settings.pinLength,
        allowVariableLength = false,
        errorMessage = errorMsg,
        lockoutRemainingSec = cooldownSec,
        showBiometricButton = biometricReady,
        showFaceUnlockButton = cameraFaceReady,
        isOverlayMode = false,
        onDigitPress = { digit ->
            if (isVerifying) return@PinVaultGateLayout
            if (!pinInteractionStarted) {
                pinInteractionStarted = true
                autoPrompted = true
                cancelActivePrompts()
            }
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
            if (isVerifying) return@PinVaultGateLayout
            errorMsg = null
            if (pinInput.isNotEmpty()) {
                pinInput = pinInput.dropLast(1)
            }
        },
        onConfirm = {
            if (pinInput.length >= 4) submitCandidate(pinInput)
        },
        onBiometricClick = { launchBiometric() },
        onFaceUnlockClick = { launchCameraFace() },
        modifier = Modifier.safeDrawingPadding()
    )
}

@Composable
private fun AegisSingleScreenShell(
    uiState: VaultUiState,
    viewModel: VaultViewModel
) {
    val context = LocalContext.current
    var currentScreen by rememberSaveable { mutableStateOf(VaultSubScreen.APPS) }
    val savedWallpaper by viewModel.customWallpaper.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val cameraPermissionDeniedMsg = stringResource(R.string.face_camera_permission_needed)
    val linkOpenErrorMsg = stringResource(R.string.about_link_open_error)

    val deviceAdminLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshPermissions()
    }

    fun startFaceEnrollment() {
        FaceUnlockBridgeActivity.launchEnroll(
            context = context,
            onEnrolled = { viewModel.notifyCameraFaceEnrolled() },
            onCancelled = {}
        )
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startFaceEnrollment()
        } else {
            viewModel.showMessage(cameraPermissionDeniedMsg)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        uiState.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    BackHandler(enabled = currentScreen != VaultSubScreen.APPS) {
        currentScreen = when (currentScreen) {
            VaultSubScreen.LOCK_BACKGROUND -> VaultSubScreen.SETTINGS
            VaultSubScreen.ABOUT -> VaultSubScreen.SETTINGS
            VaultSubScreen.SETTINGS -> VaultSubScreen.APPS
            VaultSubScreen.APPS -> VaultSubScreen.APPS
        }
    }

    fun openAccessibilitySettings() {
        runCatching { context.startActivity(PermissionHelper.createAccessibilitySettingsIntent()) }
    }

    fun openExternalHttpsUrl(url: String) {
        if (!url.startsWith("https://")) return
        val launched = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.isSuccess
        if (!launched) {
            viewModel.showMessage(linkOpenErrorMsg)
        }
    }

    LiquidGlassBackdrop {
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
        ) { innerPadding ->
            when (currentScreen) {
                VaultSubScreen.APPS -> {
                    AppsScreen(
                        uiState = uiState,
                        scanner = viewModel.appsScanner,
                        onSearchQueryChange = { viewModel.updateSearchQuery(it) },
                        onSelectFilter = { viewModel.selectFilter(it) },
                        onToggleAppLock = { app, locked -> viewModel.toggleAppLock(app, locked) },
                        onOpenSettings = { currentScreen = VaultSubScreen.SETTINGS },
                        onOpenAccessibilitySettings = { openAccessibilitySettings() },
                        modifier = Modifier.padding(innerPadding)
                    )
                }

                VaultSubScreen.SETTINGS -> {
                    SettingsScreen(
                        uiState = uiState,
                        onBack = { currentScreen = VaultSubScreen.APPS },
                        onOpenAccessibilitySettings = { openAccessibilitySettings() },
                        onSelectRecentsMode = { mode -> viewModel.setRecentsPrivacyMode(mode) },
                        onOpenBatterySettings = {
                            runCatching {
                                context.startActivity(
                                    PermissionHelper.createAppBatterySettingsIntent(context)
                                )
                            }
                        },
                        onToggleUninstallProtection = { enable ->
                            if (enable) {
                                runCatching {
                                    deviceAdminLauncher.launch(
                                        PermissionHelper.createEnableDeviceAdminIntent(context)
                                    )
                                }
                            } else {
                                viewModel.disableUninstallProtection()
                            }
                        },
                        onSelectStealthMode = { mode -> viewModel.setStealthMode(mode) },
                        onToggleBiometric = { viewModel.setBiometricEnabled(it) },
                        onOpenSystemBiometricSettings = {
                            runCatching {
                                context.startActivity(BiometricAuthHelper.createEnrollIntent())
                            }
                        },
                        onToggleCameraFace = { enabled ->
                            if (enabled && ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            } else {
                                viewModel.setCameraFaceEnabled(enabled)
                            }
                        },
                        onEnrollCameraFace = {
                            if (ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA
                                ) == PackageManager.PERMISSION_GRANTED
                            ) {
                                startFaceEnrollment()
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        onRemoveCameraFace = { viewModel.clearCameraFaceTemplate() },
                        onOpenLockBackground = { currentScreen = VaultSubScreen.LOCK_BACKGROUND },
                        onOpenAbout = { currentScreen = VaultSubScreen.ABOUT },
                        onChangePin = { current, newPin -> viewModel.changeMasterPin(current, newPin) },
                        modifier = Modifier.padding(innerPadding)
                    )
                }

                VaultSubScreen.LOCK_BACKGROUND -> {
                    LockBackgroundScreen(
                        currentStyle = uiState.settings.lockBackgroundStyle,
                        currentDim = uiState.settings.lockBackgroundDim,
                        savedWallpaper = savedWallpaper,
                        onDecodePreviewUri = { uri -> viewModel.decodePreviewBackground(uri) },
                        onApplyBackground = { style, dim, uri ->
                            viewModel.applyLockBackground(style, dim, uri)
                        },
                        onResetToBlack = { viewModel.resetLockBackgroundToBlack() },
                        onBack = { currentScreen = VaultSubScreen.SETTINGS },
                        modifier = Modifier.padding(innerPadding)
                    )
                }

                VaultSubScreen.ABOUT -> {
                    AboutScreen(
                        onBack = { currentScreen = VaultSubScreen.SETTINGS },
                        onOpenExternalUrl = { url -> openExternalHttpsUrl(url) },
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }
}
