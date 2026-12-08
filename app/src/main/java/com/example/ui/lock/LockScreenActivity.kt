package com.example.ui.lock

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.AegisLockApplication
import com.example.R
import com.example.data.model.SecuritySettings
import com.example.security.BiometricAuthHelper
import com.example.security.PinVerifyResult
import com.example.ui.components.AppIconView
import com.example.ui.components.PinVaultGateLayout
import com.example.ui.components.SystemAppBadge
import com.example.ui.components.rememberCooldownRemainingSeconds
import com.example.ui.theme.AegisLockTheme
import kotlinx.coroutines.launch

class LockScreenActivity : FragmentActivity() {

    companion object {
        private const val EXTRA_TARGET_PACKAGE = "extra_target_package"
        private const val EXTRA_TEST_MODE = "extra_test_mode"

        fun createIntent(
            context: Context,
            targetPackage: String,
            isTestMode: Boolean
        ): Intent {
            return Intent(context, LockScreenActivity::class.java).apply {
                putExtra(EXTRA_TARGET_PACKAGE, targetPackage)
                putExtra(EXTRA_TEST_MODE, isTestMode)
            }
        }
    }

    private var targetPackage: String = ""
    private var isTestMode: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        targetPackage = intent.getStringExtra(EXTRA_TARGET_PACKAGE).orEmpty()
        isTestMode = intent.getBooleanExtra(EXTRA_TEST_MODE, false)

        val app = application as AegisLockApplication
        val scanner = app.installedAppsScanner
        val appLabel = if (targetPackage.isNotBlank()) {
            scanner.getAppLabelSync(targetPackage)
        } else {
            getString(R.string.app_name)
        }
        val isSystemApp = targetPackage.isNotBlank() && scanner.isSystemPackageSync(targetPackage)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (isTestMode) {
                        finishInstantly()
                    } else {
                        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                            addCategory(Intent.CATEGORY_HOME)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
                        }
                        startActivity(homeIntent)
                        finishInstantly()
                    }
                }
            }
        )

        setContent {
            AegisLockTheme {
                val settings by app.securityPrefsRepository.settings.collectAsStateWithLifecycle(
                    initialValue = SecuritySettings()
                )
                val scope = rememberCoroutineScope()
                var pinInput by remember { mutableStateOf("") }
                var errorText by remember { mutableStateOf<String?>(null) }
                var isVerifying by remember { mutableStateOf(false) }
                var biometricTriggered by remember { mutableStateOf(false) }

                val biometricReady = settings.biometricEnabled &&
                    BiometricAuthHelper.canAuthenticate(this@LockScreenActivity)
                val cooldownSec = rememberCooldownRemainingSeconds(settings.lockoutUntilEpochMs)

                fun completeUnlock() {
                    if (!isTestMode && targetPackage.isNotBlank()) {
                        app.relockEngine.markUnlocked(targetPackage)
                    }
                    finishInstantly()
                }

                fun launchBiometrics() {
                    if (!biometricReady || cooldownSec > 0L) return
                    BiometricAuthHelper.authenticate(
                        activity = this@LockScreenActivity,
                        title = getString(R.string.biometric_prompt_title),
                        subtitle = "Unlock $appLabel",
                        negativeButtonText = getString(R.string.biometric_use_pin),
                        onSuccess = { completeUnlock() },
                        onFallbackToPin = {},
                        onError = { msg -> errorText = msg }
                    )
                }

                LaunchedEffect(biometricReady, cooldownSec) {
                    if (biometricReady && cooldownSec <= 0L && !biometricTriggered) {
                        biometricTriggered = true
                        launchBiometrics()
                    }
                }

                fun verifyCandidate(candidate: String) {
                    if (isVerifying) return
                    isVerifying = true
                    scope.launch {
                        try {
                            when (val res = app.pinSecurityManager.verifyPin(candidate)) {
                                is PinVerifyResult.Success -> completeUnlock()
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
                    headerContent = {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            if (targetPackage.isNotBlank()) {
                                AppIconView(
                                    packageName = targetPackage,
                                    label = appLabel,
                                    scanner = scanner,
                                    size = 66.dp
                                )
                            }
                            if (isSystemApp) {
                                Spacer(modifier = Modifier.height(8.dp))
                                SystemAppBadge()
                            }
                        }
                    },
                    onDigitPress = { digit ->
                        if (isVerifying) return@PinVaultGateLayout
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
                    onBiometricClick = { launchBiometrics() },
                    modifier = Modifier.safeDrawingPadding()
                )
            }
        }
    }

    private fun finishInstantly() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
