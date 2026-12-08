package com.example.security

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.fingerprint.FingerprintManager
import android.os.Build
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

enum class BiometricCapability {
    READY,
    NONE_ENROLLED,
    UNAVAILABLE
}

/**
 * Multi-tier biometric helper that fixes Samsung One UI false-unavailable checks
 * by probing BIOMETRIC_WEAK (Fingerprint + System Face), BIOMETRIC_STRONG (Fingerprint),
 * legacy BiometricManager, and FingerprintManager hardware state in order.
 */
object BiometricAuthHelper {

    fun probeCapability(context: Context): BiometricCapability {
        val manager = BiometricManager.from(context)

        val weakStatus = runCatching {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        }.getOrDefault(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED)
        if (weakStatus == BiometricManager.BIOMETRIC_SUCCESS) return BiometricCapability.READY

        val strongStatus = runCatching {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        }.getOrDefault(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED)
        if (strongStatus == BiometricManager.BIOMETRIC_SUCCESS) return BiometricCapability.READY

        @Suppress("DEPRECATION")
        val legacyStatus = runCatching {
            manager.canAuthenticate()
        }.getOrDefault(BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED)
        if (legacyStatus == BiometricManager.BIOMETRIC_SUCCESS) return BiometricCapability.READY

        // Samsung One UI (Android 9–12) fallback: check FingerprintManager directly
        val legacyFpState = checkLegacyFingerprintManager(context)
        if (legacyFpState == BiometricCapability.READY) return BiometricCapability.READY

        if (weakStatus == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ||
            strongStatus == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ||
            legacyStatus == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ||
            legacyFpState == BiometricCapability.NONE_ENROLLED ||
            hasBiometricFeature(context)
        ) {
            return BiometricCapability.NONE_ENROLLED
        }

        return BiometricCapability.UNAVAILABLE
    }

    fun canAuthenticate(context: Context): Boolean {
        return probeCapability(context) == BiometricCapability.READY
    }

    fun createEnrollIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                putExtra(
                    Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        negativeButtonText: String,
        onSuccess: () -> Unit,
        onFallbackToPin: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!canAuthenticate(activity)) {
            onFallbackToPin()
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                when (errorCode) {
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                    BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_CANCELED -> onFallbackToPin()
                    else -> onError(errString.toString())
                }
            }
        }

        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(negativeButtonText)
            // Passive Face Unlock succeeds instantly without needing an extra "Confirm" tap
            .setConfirmationRequired(false)

        val resolvedAuthenticators = resolveSupportedAuthenticators(activity)
        if (resolvedAuthenticators != null) {
            builder.setAllowedAuthenticators(resolvedAuthenticators)
        }

        runCatching {
            val promptInfo = builder.build()
            BiometricPrompt(activity, executor, callback).authenticate(promptInfo)
        }.onFailure {
            // Safe fallback without explicit authenticator flags for older OEM HALs
            val fallbackInfo = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButtonText(negativeButtonText)
                .setConfirmationRequired(false)
                .build()
            runCatching {
                BiometricPrompt(activity, executor, callback).authenticate(fallbackInfo)
            }.onFailure {
                onFallbackToPin()
            }
        }
    }

    private fun resolveSupportedAuthenticators(context: Context): Int? {
        val manager = BiometricManager.from(context)
        // Prefer BIOMETRIC_WEAK so BOTH Fingerprint AND System Face Recognition are enabled
        val weakOk = runCatching {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
        if (weakOk) return BiometricManager.Authenticators.BIOMETRIC_WEAK

        val strongOk = runCatching {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
                BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
        if (strongOk) return BiometricManager.Authenticators.BIOMETRIC_STRONG

        return null
    }

    @Suppress("DEPRECATION")
    private fun checkLegacyFingerprintManager(context: Context): BiometricCapability {
        return runCatching {
            val fp = context.getSystemService(FingerprintManager::class.java)
                ?: return BiometricCapability.UNAVAILABLE
            if (!fp.isHardwareDetected) return BiometricCapability.UNAVAILABLE
            if (fp.hasEnrolledFingerprints()) BiometricCapability.READY
            else BiometricCapability.NONE_ENROLLED
        }.getOrDefault(BiometricCapability.UNAVAILABLE)
    }

    private fun hasBiometricFeature(context: Context): Boolean {
        val pm = context.packageManager
        val hasFp = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        val hasFace = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            pm.hasSystemFeature(PackageManager.FEATURE_FACE)
        return hasFp || hasFace
    }
}
