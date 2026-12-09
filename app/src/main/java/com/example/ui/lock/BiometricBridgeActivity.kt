package com.example.ui.lock

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity
import com.example.R
import com.example.security.BiometricAuthHelper
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong

object BiometricBridgeBus {
    val activeSessionId = AtomicLong(0L)

    @Volatile
    var onSuccess: (() -> Unit)? = null

    @Volatile
    var onDismissed: (() -> Unit)? = null

    @Volatile
    var activeActivityRef: WeakReference<BiometricBridgeActivity>? = null

    fun clear() {
        onSuccess = null
        onDismissed = null
    }
}

/**
 * 100% transparent, no-Recents bridge that displays only the native Android BiometricPrompt
 * directly over the lock overlay, with monotonic session cancellation so PIN entry or PIN unlock
 * immediately aborts any in-flight or visible fingerprint dialog.
 */
class BiometricBridgeActivity : FragmentActivity() {

    companion object {
        private const val EXTRA_APP_LABEL = "extra_app_label"
        private const val EXTRA_SESSION_ID = "extra_session_id"

        fun launch(
            context: Context,
            appLabel: String,
            onSuccess: () -> Unit,
            onDismissed: () -> Unit
        ) {
            val sessionId = BiometricBridgeBus.activeSessionId.incrementAndGet()
            BiometricBridgeBus.onSuccess = onSuccess
            BiometricBridgeBus.onDismissed = onDismissed
            val intent = Intent(context, BiometricBridgeActivity::class.java).apply {
                putExtra(EXTRA_APP_LABEL, appLabel)
                putExtra(EXTRA_SESSION_ID, sessionId)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            runCatching { context.startActivity(intent) }
        }

        /**
         * Invalidates any pending startActivity launch and immediately cancels/closes
         * any visible Fingerprint prompt (called on PIN digit tap, PIN unlock, or overlay close).
         */
        fun cancelActivePrompt() {
            BiometricBridgeBus.activeSessionId.incrementAndGet()
            BiometricBridgeBus.clear()
            val active = BiometricBridgeBus.activeActivityRef?.get()
            BiometricBridgeBus.activeActivityRef = null
            active?.runOnUiThread {
                active.abortAndFinish()
            }
        }
    }

    private var activePrompt: BiometricPrompt? = null
    private var mySessionId: Long = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        mySessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        if (mySessionId != BiometricBridgeBus.activeSessionId.get()) {
            finishSilently()
            return
        }

        BiometricBridgeBus.activeActivityRef = WeakReference(this)
        val appLabel = intent.getStringExtra(EXTRA_APP_LABEL) ?: getString(R.string.app_name)

        activePrompt = BiometricAuthHelper.authenticate(
            activity = this,
            title = getString(R.string.biometric_prompt_title),
            subtitle = "Unlock $appLabel",
            negativeButtonText = getString(R.string.biometric_use_pin),
            onSuccess = {
                if (mySessionId == BiometricBridgeBus.activeSessionId.get()) {
                    val cb = BiometricBridgeBus.onSuccess
                    BiometricBridgeBus.clear()
                    cb?.invoke()
                }
                finishSilently()
            },
            onFallbackToPin = {
                if (mySessionId == BiometricBridgeBus.activeSessionId.get()) {
                    val cb = BiometricBridgeBus.onDismissed
                    BiometricBridgeBus.clear()
                    cb?.invoke()
                }
                finishSilently()
            },
            onError = {
                if (mySessionId == BiometricBridgeBus.activeSessionId.get()) {
                    val cb = BiometricBridgeBus.onDismissed
                    BiometricBridgeBus.clear()
                    cb?.invoke()
                }
                finishSilently()
            }
        )
    }

    override fun onDestroy() {
        if (BiometricBridgeBus.activeActivityRef?.get() === this) {
            BiometricBridgeBus.activeActivityRef = null
        }
        activePrompt = null
        super.onDestroy()
    }

    private fun abortAndFinish() {
        runCatching { activePrompt?.cancelAuthentication() }
        activePrompt = null
        finishSilently()
    }

    private fun finishSilently() {
        if (!isFinishing) {
            finish()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
