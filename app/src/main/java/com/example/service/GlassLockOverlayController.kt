package com.example.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.AegisLockApplication
import com.example.R
import com.example.data.model.SecuritySettings
import com.example.security.BiometricAuthHelper
import com.example.security.PinVerifyResult
import com.example.ui.components.AppIconView
import com.example.ui.components.PinVaultGateLayout
import com.example.ui.components.SystemAppBadge
import com.example.ui.components.rememberCooldownRemainingSeconds
import com.example.ui.lock.BiometricBridgeActivity
import com.example.ui.lock.FaceScanOutcome
import com.example.ui.lock.FaceUnlockBridgeActivity
import com.example.ui.theme.AegisLockTheme
import kotlinx.coroutines.launch

/**
 * Renders a 100% opaque FLAG_SECURE Pure Liquid Glass lock overlay (Pitch Black by default,
 * or user's customized dark preset / gallery wallpaper) directly over locked apps.
 * Uses pre-cached settings on frame 0 and cancels any active biometric/face prompt the moment
 * the user types a PIN digit or unlocks, preventing duplicate Fingerprint popups after PIN unlock.
 */
class GlassLockOverlayController(
    private val serviceContext: Context,
    private val app: AegisLockApplication,
    private val onNavigateHome: () -> Unit
) {
    private val windowManager =
        serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootContainer: BackInterceptFrameLayout? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null

    @Volatile
    var activeTargetPackage: String? = null
        private set

    val isShowing: Boolean
        get() = rootContainer != null

    fun showOverlay(targetPackage: String, initialSettings: SecuritySettings) {
        if (activeTargetPackage == targetPackage && rootContainer != null) return
        dismissOverlay()

        activeTargetPackage = targetPackage
        val scanner = app.installedAppsScanner
        val appLabel = scanner.getAppLabelSync(targetPackage)
        val isSystemApp = scanner.isSystemPackageSync(targetPackage)

        val owner = OverlayLifecycleOwner()
        owner.onCreate()
        lifecycleOwner = owner

        val container = BackInterceptFrameLayout(serviceContext) {
            dismissOverlay()
            onNavigateHome()
        }
        container.setViewTreeLifecycleOwner(owner)
        container.setViewTreeSavedStateRegistryOwner(owner)
        container.setViewTreeViewModelStoreOwner(owner)

        val composeView = ComposeView(serviceContext).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                AegisLockTheme(darkTheme = true) {
                    val settings by app.securityPrefsRepository.settings.collectAsStateWithLifecycle(
                        initialValue = initialSettings
                    )
                    val customWallpaper by app.lockBackgroundManager.customWallpaper.collectAsStateWithLifecycle()
                    val scope = rememberCoroutineScope()
                    var pinInput by remember { mutableStateOf("") }
                    var errorText by remember { mutableStateOf<String?>(null) }
                    var isVerifying by remember { mutableStateOf(false) }
                    var pinInteractionStarted by remember { mutableStateOf(false) }
                    var autoPromptConsumed by remember { mutableStateOf(false) }

                    val biometricReady = settings.biometricEnabled &&
                        BiometricAuthHelper.canAuthenticate(serviceContext)
                    val cameraFaceReady = settings.cameraFaceEnabled &&
                        settings.hasCameraFaceEnrolled &&
                        ContextCompat.checkSelfPermission(
                            serviceContext,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                    val cooldownSec = rememberCooldownRemainingSeconds(settings.lockoutUntilEpochMs)

                    fun unlockAndDismiss() {
                        BiometricBridgeActivity.cancelActivePrompt()
                        FaceUnlockBridgeActivity.cancelActiveScanner()
                        app.relockEngine.markUnlocked(targetPackage)
                        dismissOverlay()
                    }

                    fun triggerBiometrics() {
                        if (!biometricReady || cooldownSec > 0L) return
                        FaceUnlockBridgeActivity.cancelActiveScanner()
                        BiometricBridgeActivity.launch(
                            context = serviceContext,
                            appLabel = appLabel,
                            onSuccess = {
                                container.post { unlockAndDismiss() }
                            },
                            onDismissed = {}
                        )
                    }

                    fun triggerCameraFace() {
                        if (!cameraFaceReady || cooldownSec > 0L) return
                        BiometricBridgeActivity.cancelActivePrompt()
                        FaceUnlockBridgeActivity.launchVerify(
                            context = serviceContext,
                            appLabel = appLabel,
                            canUseFingerprint = biometricReady,
                            onOutcome = { outcome ->
                                container.post {
                                    when (outcome) {
                                        FaceScanOutcome.VERIFIED -> unlockAndDismiss()
                                        FaceScanOutcome.SWITCH_TO_FINGERPRINT -> triggerBiometrics()
                                        FaceScanOutcome.FALLBACK_TO_PIN -> {
                                            autoPromptConsumed = true
                                        }
                                    }
                                }
                            }
                        )
                    }

                    // Run initial biometric/face prompt strictly ONCE on frame 0 using pre-cached settings,
                    // never re-firing after the user starts entering PIN or dismisses biometrics.
                    LaunchedEffect(Unit) {
                        if (!autoPromptConsumed && !pinInteractionStarted && cooldownSec <= 0L) {
                            autoPromptConsumed = true
                            when {
                                biometricReady -> triggerBiometrics()
                                cameraFaceReady -> triggerCameraFace()
                            }
                        }
                    }

                    fun verifyCandidate(candidate: String) {
                        if (isVerifying) return
                        isVerifying = true
                        BiometricBridgeActivity.cancelActivePrompt()
                        FaceUnlockBridgeActivity.cancelActiveScanner()
                        scope.launch {
                            try {
                                when (val res = app.pinSecurityManager.verifyPin(candidate)) {
                                    is PinVerifyResult.Success -> unlockAndDismiss()
                                    is PinVerifyResult.Invalid -> {
                                        errorText = "Wrong PIN (${res.attemptsRemaining} tries left)"
                                        pinInput = ""
                                    }
                                    is PinVerifyResult.LockedOut -> {
                                        errorText = null
                                        pinInput = ""
                                    }
                                }
                            } finally {
                                isVerifying = false
                            }
                        }
                    }

                    PinVaultGateLayout(
                        title = appLabel,
                        subtitle = stringResource(R.string.unlock_app_subtitle),
                        pin = pinInput,
                        expectedLength = settings.pinLength,
                        allowVariableLength = false,
                        errorMessage = errorText,
                        lockoutRemainingSec = cooldownSec,
                        showBiometricButton = biometricReady,
                        showFaceUnlockButton = cameraFaceReady,
                        isOverlayMode = true,
                        lockBackgroundStyle = settings.lockBackgroundStyle,
                        lockBackgroundDim = settings.lockBackgroundDim,
                        customWallpaper = customWallpaper,
                        headerContent = {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                AppIconView(
                                    packageName = targetPackage,
                                    label = appLabel,
                                    scanner = scanner,
                                    size = 68.dp
                                )
                                if (isSystemApp) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    SystemAppBadge()
                                }
                            }
                        },
                        onDigitPress = { digit ->
                            if (isVerifying) return@PinVaultGateLayout
                            if (!pinInteractionStarted) {
                                pinInteractionStarted = true
                                autoPromptConsumed = true
                                BiometricBridgeActivity.cancelActivePrompt()
                                FaceUnlockBridgeActivity.cancelActiveScanner()
                            }
                            errorText = null
                            if (pinInput.length < settings.pinLength) {
                                val updated = pinInput + digit
                                pinInput = updated
                                if (updated.length == settings.pinLength) {
                                    verifyCandidate(updated)
                                }
                            }
                        },
                        onBackspace = {
                            if (isVerifying) return@PinVaultGateLayout
                            errorText = null
                            if (pinInput.isNotEmpty()) {
                                pinInput = pinInput.dropLast(1)
                            }
                        },
                        onConfirm = {
                            if (pinInput.length >= 4) verifyCandidate(pinInput)
                        },
                        onBiometricClick = { triggerBiometrics() },
                        onFaceUnlockClick = { triggerCameraFace() },
                        modifier = Modifier.safeDrawingPadding()
                    )
                }
            }
        }

        container.addView(
            composeView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val params = buildOverlayLayoutParams()
        val added = runCatching {
            windowManager.addView(container, params)
        }.isSuccess

        if (added) {
            owner.onResume()
            rootContainer = container
        } else {
            owner.onDestroy()
            lifecycleOwner = null
            activeTargetPackage = null
        }
    }

    fun dismissOverlay() {
        BiometricBridgeActivity.cancelActivePrompt()
        FaceUnlockBridgeActivity.cancelActiveScanner()
        val view = rootContainer
        rootContainer = null
        activeTargetPackage = null
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        lifecycleOwner?.onDestroy()
        lifecycleOwner = null
    }

    private fun buildOverlayLayoutParams(): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_SECURE

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.OPAQUE
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private class BackInterceptFrameLayout(
        context: Context,
        private val onBack: () -> Unit
    ) : FrameLayout(context) {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                onBack()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    private class OverlayLifecycleOwner :
        LifecycleOwner,
        SavedStateRegistryOwner,
        ViewModelStoreOwner {

        private val registry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()

        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateController.savedStateRegistry
        override val viewModelStore: ViewModelStore get() = store

        fun onCreate() {
            savedStateController.performAttach()
            savedStateController.performRestore(Bundle())
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }

        fun onResume() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun onDestroy() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }
    }
}
