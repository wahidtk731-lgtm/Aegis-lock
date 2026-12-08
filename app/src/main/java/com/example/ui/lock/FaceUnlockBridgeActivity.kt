package com.example.ui.lock

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch

object FaceUnlockBridgeBus {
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
 * Pitch-black, FLAG_SECURE, no-Recents front-camera Face Unlock bridge used for both
 * enrolling a face template (from Settings) and verifying a face directly over a locked app.
 */
class FaceUnlockBridgeActivity : FragmentActivity() {

    companion object {
        private const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_LABEL = "extra_label"
        const val MODE_ENROLL = "enroll"
        const val MODE_VERIFY = "verify"

        fun launchVerify(
            context: Context,
            appLabel: String,
            onSuccess: () -> Unit,
            onDismissed: () -> Unit
        ) {
            FaceUnlockBridgeBus.onSuccess = onSuccess
            FaceUnlockBridgeBus.onDismissed = onDismissed
            val intent = Intent(context, FaceUnlockBridgeActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_VERIFY)
                putExtra(EXTRA_LABEL, appLabel)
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
            FaceUnlockBridgeBus.onSuccess = onEnrolled
            FaceUnlockBridgeBus.onDismissed = onCancelled
            val intent = Intent(context, FaceUnlockBridgeActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_ENROLL)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            }
            runCatching { context.startActivity(intent) }
        }
    }

    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val finished = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_VERIFY
        val targetLabel = intent.getStringExtra(EXTRA_LABEL) ?: getString(R.string.app_name)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            dismissWithCancel()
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
                dismissWithCancel()
                return@launch
            }

            setContent {
                AegisLockTheme(darkTheme = true) {
                    FaceScannerContent(
                        isEnroll = mode == MODE_ENROLL,
                        targetLabel = targetLabel,
                        enrolledTemplates = enrolledTemplates,
                        executor = analysisExecutor,
                        onEnrolledSamples = { samples ->
                            if (finished.compareAndSet(false, true)) {
                                lifecycleScope.launch {
                                    val encoded = CameraFaceUnlockEngine.encodeTemplates(samples)
                                    app.securityPrefsRepository.saveFaceTemplate(encoded)
                                    val cb = FaceUnlockBridgeBus.onSuccess
                                    FaceUnlockBridgeBus.clear()
                                    cb?.invoke()
                                    finishSilently()
                                }
                            }
                        },
                        onVerified = {
                            if (finished.compareAndSet(false, true)) {
                                val cb = FaceUnlockBridgeBus.onSuccess
                                FaceUnlockBridgeBus.clear()
                                cb?.invoke()
                                finishSilently()
                            }
                        },
                        onCancel = { dismissWithCancel() }
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        analysisExecutor.shutdown()
    }

    private fun dismissWithCancel() {
        if (finished.compareAndSet(false, true)) {
            val cb = FaceUnlockBridgeBus.onDismissed
            FaceUnlockBridgeBus.clear()
            cb?.invoke()
            finishSilently()
        }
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

@Composable
private fun FaceScannerContent(
    isEnroll: Boolean,
    targetLabel: String,
    enrolledTemplates: List<FloatArray>,
    executor: java.util.concurrent.ExecutorService,
    onEnrolledSamples: (List<FloatArray>) -> Unit,
    onVerified: () -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var progress by remember { mutableFloatStateOf(0f) }
    var statusText by remember {
        mutableStateOf(
            if (isEnroll) "Center your face inside the ring" else "Looking for your face..."
        )
    }

    val collectedSamples = remember { mutableListOf<FloatArray>() }
    var lastCaptureMs = remember { 0L }
    var matchStreak = remember { 0 }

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
                        if (now - lastCaptureMs < 220L) return@setAnalyzer
                        val sample = CameraFaceUnlockEngine.extractDescriptor(imageProxy)
                        if (sample == null) {
                            mainExecutor.execute {
                                statusText = "Keep your face centered in clear light"
                            }
                            return@setAnalyzer
                        }

                        lastCaptureMs = now
                        if (isEnroll) {
                            collectedSamples.add(sample.descriptor)
                            val count = collectedSamples.size
                            mainExecutor.execute {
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
                                    progress = (matchStreak / 2f).coerceIn(0.5f, 1f)
                                    statusText = "Face recognized"
                                }
                                if (matchStreak >= 2) {
                                    mainExecutor.execute { onVerified() }
                                }
                            } else {
                                matchStreak = 0
                                mainExecutor.execute {
                                    progress = 0.25f
                                    statusText = "Face not matched · Use PIN or look closer"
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
            }.onFailure {
                mainExecutor.execute { onCancel() }
            }
        }, mainExecutor)

        onDispose {
            runCatching { boundProvider?.unbindAll() }
        }
    }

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
                .padding(horizontal = 28.dp, vertical = 32.dp),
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
                            color = Color(0xFF34D399),
                            startAngle = -90f,
                            sweepAngle = (progress.coerceIn(0.06f, 1f)) * 360f,
                            useCenter = false,
                            style = stroke
                        )
                    }
                }

                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color(0xFF34D399),
                    textAlign = TextAlign.Center
                )
            }

            Button(
                onClick = onCancel,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1A2230),
                    contentColor = Color.White
                ),
                modifier = Modifier.height(50.dp)
            ) {
                Text(
                    text = if (isEnroll) "Cancel" else stringResource(R.string.face_use_pin),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
