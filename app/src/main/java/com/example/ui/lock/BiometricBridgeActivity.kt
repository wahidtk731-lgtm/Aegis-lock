package com.example.ui.lock

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import com.example.R
import com.example.security.BiometricAuthHelper

object BiometricBridgeBus {
    @Volatile
    var onSuccess: (() -> Unit)? = null

    @Volatile
    var onDismissed: (() -> Unit)? = null

    fun clear() {
        onSuccess = null
        onDismissed = null
    }
}

/**
 * 100% transparent, no-Recents bridge that displays only the native Android BiometricPrompt
 * directly over the frosted Liquid Glass overlay without opening Aegis Lock as a separate app.
 */
class BiometricBridgeActivity : FragmentActivity() {

    companion object {
        private const val EXTRA_APP_LABEL = "extra_app_label"

        fun launch(
            context: Context,
            appLabel: String,
            onSuccess: () -> Unit,
            onDismissed: () -> Unit
        ) {
            BiometricBridgeBus.onSuccess = onSuccess
            BiometricBridgeBus.onDismissed = onDismissed
            val intent = Intent(context, BiometricBridgeActivity::class.java).apply {
                putExtra(EXTRA_APP_LABEL, appLabel)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            runCatching { context.startActivity(intent) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appLabel = intent.getStringExtra(EXTRA_APP_LABEL) ?: getString(R.string.app_name)

        BiometricAuthHelper.authenticate(
            activity = this,
            title = getString(R.string.biometric_prompt_title),
            subtitle = "Unlock $appLabel",
            negativeButtonText = getString(R.string.biometric_use_pin),
            onSuccess = {
                val cb = BiometricBridgeBus.onSuccess
                BiometricBridgeBus.clear()
                cb?.invoke()
                finishSilently()
            },
            onFallbackToPin = {
                val cb = BiometricBridgeBus.onDismissed
                BiometricBridgeBus.clear()
                cb?.invoke()
                finishSilently()
            },
            onError = {
                val cb = BiometricBridgeBus.onDismissed
                BiometricBridgeBus.clear()
                cb?.invoke()
                finishSilently()
            }
        )
    }

    private fun finishSilently() {
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
