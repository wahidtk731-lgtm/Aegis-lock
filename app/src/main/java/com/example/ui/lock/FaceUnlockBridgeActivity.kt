package com.example.ui.lock

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Pin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.AegisLockApplication
import com.example.R
import com.example.security.CameraFaceUnlockEngine
import com.example.ui.theme.AegisLockTheme
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class FaceScanOutcome {
    VERIFIED,
    SWITCH_TO_FINGERPRINT,
    FALLBACK_TO_PIN
}

object FaceUnlockBridgeBus {
    val activeSessionId = AtomicLong(0L)

    @Volatile
    var onOutcome: ((FaceScanOutcome) -> Unit)? = null

    @Volatile
    var activeActivityRef: WeakReference<FaceUnlockBridgeActivity>? = null

    fun clear() {
        onOutcome = null
    }
}

/**
 * Pitch-black, FLAG_SECURE, no-Recents front-camera Face Unlock bridge.
 * In VERIFY mode:
 *  - Shows both Fingerprint (when available) and PIN fallback buttons directly on screen.
 *  - Automatically falls back to PIN after 2 seconds if no matching face is recognized.
 */
class FaceUnlockBridgeActivity : FragmentActivity() {

    companion object {
        private const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_LABEL = "extra_label"
        private const val EXTRA_SHOW_FINGERPRINT = "extra_show_fingerprint"
        private const val EXTRA_SESSION_ID = "extra_session_id"
        const val MODE_ENROLL = "enroll"
        const val MODE_VERIFY = "verify"
        private const val VERIFY_TIMEOUT_MS = 2_000L

        fun launchVerify(
            context: Context,
            appLabel: String,
            canUseFingerprint: Boolean,
            onOutcome: (FaceScanOutcome) -> Unit
        ) {
            val sessionId = FaceUnlockBridgeBus.activeSessionId.incrementAndGet()
            FaceUnlockBridgeBus.onOutcome = onOutcome
            val intent = Intent(context, FaceUnlockBridgeActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_VERIFY)
                putExtra(EXTRA_LABEL, appLabel)
                putExtra(EXTRA_SHOW_FINGERPRINT, canUseFingerprint)
                putExtra(EXTRA_SESSION_ID, sessionId)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            runCatching { context.startActivity(intent) }
        }

        fun launchEnroll(
            context: Context,
            onEnrolled: () -> Unit,
            onCancelled: () -> Unit
        ) {
            val sessionId = FaceUnlockBridgeBus.activeSessionId.incrementAndGet()
            FaceUnlockBridgeBus.onOutcome = { outcome ->
                if (outcome == FaceScanOutcome.VERIFIED) onEnrolled() else onCancelled()
            }
            val intent = Intent(context, FaceUnlockBridgeActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_ENROLL)
                putExtra(EXTRA_SESSION_ID, sessionId)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            runCatching { context.startActivity(intent) }
        }

        fun cancelActiveScanner() {
            FaceUnlockBridgeBus.activeSessionId.incrementAndGet()
            FaceUnlockBridgeBus.clear()
            val active = FaceUnlockBridgeBus.activeActivityRef?.get()
            FaceUnlockBridgeBus.activeActivityRef = null
            active?.runOnUiThread {
                active.finishSilently()
            }
        }
    }

    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val finished = AtomicBoolean(false)
    private var mySessionId: Long = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        mySessionId = intent.getLongExtra(EXTRA_SESSION_ID, -1L)
        if (mySessionId != FaceUnlockBridgeBus.activeSessionId.get()) {
            finishSilently()
            return
        }
        FaceUnlockBridgeBus.activeActivityRef = WeakReference(this)

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_VERIFY
        val targetLabel = intent.getStringExtra(EXTRA_LABEL) ?: getString(R.string.app_name)
        val showFingerprint = intent.getBooleanExtra(EXTRA_SHOW_FINGERPRINT, false)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            completeWith(FaceScanOutcome.FALLBACK_TO_PIN)
            return
        }

        val app = application as AegisLockApplication

        lifecycleScope.launch {
            val enrolledTemplates = if (mode == MODE_VERIFY) {
                CameraFaceUnlockEngine.decodeTemplates(app.securityPrefsRepository.getFaceTemplate())
            } else {
                emptyList()
            }
            if (mode == MODE_VERIFY && enrolledTemplates.isEmpty()) {
                completeWith(FaceScanOutcome.FALLBACK_TO_PIN)
                return@launch
            }

            setContent {
                AegisLockTheme(darkTheme = true) {
                    BackHandler {
                        completeWith(FaceScanOutcome.FALLBACK_TO_PIN)
                    }
                    FaceScannerContent(
                        isEnroll = mode == MODE_ENROLL,
                        targetLabel = targetLabel,
                        showFingerprintButton = mode == MODE_VERIFY && showFingerprint,
                        enrolledTemplates = enrolledTemplates,
                        executor = analysisExecutor,
                        verifyTimeoutMs = VERIFY_TIMEOUT_MS,
                        onEnrolledSamples = { samples ->
                            if (finished.compareAndSet(false, true)) {
                                lifecycleScope.launch {
                                    val encoded = CameraFaceUnlockEngine.encodeTemplates(samples)
                                    app.securityPrefsRepository.saveFaceTemplate(encoded)
                                    deliverOutcomeAndFinish(FaceScanOutcome.VERIFIED)
                                }
                            }
                        },
                        onOutcome = { outcome -> completeWith(outcome) }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        if (FaceUnlockBridgeBus.activeActivityRef?.get() === this) {
            FaceUnlockBridgeBus.activeActivityRef = null
        }
        super.onDestroy()
        analysisExecutor.shutdown()
    }

    private fun completeWith(outcome: FaceScanOutcome) {
        if (finished.compareAndSet(false, true)) {
            deliverOutcomeAndFinish(outcome)
        }
    }

    private fun deliverOutcomeAndFinish(outcome: FaceScanOutcome) {
        if (mySessionId == FaceUnlockBridgeBus.activeSessionId.get()) {
            val cb = FaceUnlockBridgeBus.onOutcome
            FaceUnlockBridgeBus.clear()
            cb?.invoke(outcome)
        }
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

@Composable
private fun FaceScannerContent(
    isEnroll: Boolean,
    targetLabel: String,
    showFingerprintButton: Boolean,
    enrolledTemplates: List<FloatArray>,
    executor: java.util.concurrent.ExecutorService,
    verifyTimeoutMs: Long,
    onEnrolledSamples: (List<FloatArray>) -> Unit,
    onOutcome: (FaceScanOutcome) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val notRecognizedText = stringResource(R.string.face_not_recognized)

    var progress by remember { mutableFloatStateOf(0f) }
    var isMismatchError by remember { mutableStateOf(false) }
    var cameraStarted by remember { mutableStateOf(false) }
    var verified by remember { mutableStateOf(false) }
    var statusText by remember {
        mutableStateOf(
            if (isEnroll) "Center your face inside the ring" else "Looking for your face..."
        )
    }

    val collectedSamples = remember { mutableListOf<FloatArray>() }
    var lastCaptureMs = remember { 0L }
    var matchStreak = remember { 0 }

    // 2-second automatic fallback when face is not recognized during verification
    LaunchedEffect(cameraStarted, isEnroll) {
        if (!isEnroll && cameraStarted) {
            delay(verifyTimeoutMs)
            if (!verified) {
                isMismatchError = true
                statusText = notRecognizedText
                delay(350L)
                if (!verified) {
                    onOutcome(FaceScanOutcome.FALLBACK_TO_PIN)
                }
            }
        }
    }

    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner) {
        val providerFuture = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)
        var boundProvider: ProcessCameraProvider? = null

        providerFuture.addListener({
            runCatching {
                val provider = providerFuture.get()
                boundProvider = provider

                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                analysis.setAnalyzer(executor) { imageProxy ->
                    try {
                        val now = System.currentTimeMillis()
                        if (now - lastCaptureMs < 180L) return@setAnalyzer
                        val sample = CameraFaceUnlockEngine.extractDescriptor(imageProxy)
                        if (sample == null) {
                            if (isEnroll) {
                                mainExecutor.execute {
                                    statusText = "Keep your face centered in clear light"
                                }
                            }
                            return@setAnalyzer
                        }

                        lastCaptureMs = now
                        if (isEnroll) {
                            collectedSamples.add(sample.descriptor)
                            val count = collectedSamples.size
                            mainExecutor.execute {
                                isMismatchError = false
                                progress = (count / 5f).coerceIn(0f, 1f)
                                statusText = when (count) {
                                    1, 2 -> "Hold steady ($count/5)..."
                                    3, 4 -> "Slightly turn head ($count/5)..."
                                    else -> "Face enrolled"
                                }
                            }
                            if (count >= 5) {
                                val snapshot = collectedSamples.toList()
                                mainExecutor.execute { onEnrolledSamples(snapshot) }
                            }
                        } else {
                            if (CameraFaceUnlockEngine.isMatch(sample.descriptor, enrolledTemplates)) {
                                matchStreak += 1
                                mainExecutor.execute {
                                    isMismatchError = false
                                    progress = (matchStreak / 2f).coerceIn(0.55f, 1f)
                                    statusText = "Face recognized"
                                }
                                if (matchStreak >= 2) {
                                    mainExecutor.execute {
                                        verified = true
                                        onOutcome(FaceScanOutcome.VERIFIED)
                                    }
                                }
                            } else {
                                matchStreak = 0
                                mainExecutor.execute {
                                    isMismatchError = true
                                    progress = 0.22f
                                    statusText = "Face not matched"
                                }
                            }
                        }
                    } finally {
                        imageProxy.close()
                    }
                }

                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_FRONT_CAMERA,
                    preview,
                    analysis
                )
                cameraStarted = true
            }.onFailure {
                mainExecutor.execute { onOutcome(FaceScanOutcome.FALLBACK_TO_PIN) }
            }
        }, mainExecutor)

        onDispose {
            runCatching { boundProvider?.unbindAll() }
        }
    }

    val ringColor = if (isMismatchError) Color(0xFFF87171) else Color(0xFF34D399)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (isEnroll) {
                        stringResource(R.string.face_enroll_title)
                    } else {
                        targetLabel
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (isEnroll) {
                        stringResource(R.string.face_enroll_subtitle)
                    } else {
                        stringResource(R.string.face_verify_subtitle)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFB0BAC8),
                    textAlign = TextAlign.Center
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                Box(
                    modifier = Modifier.size(236.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { previewView },
                        modifier = Modifier
                            .size(214.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, Color(0x38FFFFFF), CircleShape)
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stroke = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
                        drawArc(
                            color = Color(0x28FFFFFF),
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = stroke
                        )
                        drawArc(
                            color = ringColor,
                            startAngle = -90f,
                            sweepAngle = (progress.coerceIn(0.08f, 1f)) * 360f,
                            useCenter = false,
                            style = stroke
                        )
                    }
                }

                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelLarge,
                    color = ringColor,
                    textAlign = TextAlign.Center
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showFingerprintButton) {
                    Button(
                        onClick = { onOutcome(FaceScanOutcome.SWITCH_TO_FINGERPRINT) },
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF132620),
                            contentColor = Color(0xFF34D399)
                        ),
                        modifier = Modifier
                            .height(50.dp)
                            .testTag("face_use_fingerprint_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Fingerprint,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.face_use_fingerprint),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                }

                Button(
                    onClick = { onOutcome(FaceScanOutcome.FALLBACK_TO_PIN) },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF1A2230),
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .height(50.dp)
                        .testTag("face_use_pin_button")
                ) {
                    if (!isEnroll) {
                        Icon(
                            imageVector = Icons.Rounded.Pin,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        text = if (isEnroll) "Cancel" else stringResource(R.string.face_use_pin),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}
