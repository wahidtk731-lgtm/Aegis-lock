package com.example.service

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.R
import com.example.ui.theme.AegisLockTheme
import com.example.ui.theme.SpaceGroteskFamily
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Renders sleek, rounded pitch-black "Privacy" cards strictly over the exact on-screen
 * bounds of locked apps inside the Recents ("Close all") switcher.
 *
 * Uses FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE | FLAG_SECURE so:
 *  - Unlocked apps (like Chrome) stay 100% uncovered and visible
 *  - Tapping a covered locked app opens that app straight into Aegis Lock's lock screen
 *  - Swiping up closes the app, swiping left/right glides smoothly, and Close all works natively
 */
class RecentsPrivacyOverlayController(
    private val serviceContext: Context
) {
    private val windowManager =
        serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val maskedRects = MutableStateFlow<List<Rect>>(emptyList())
    private val windowOrigin = MutableStateFlow(IntOffset.Zero)

    private var rootView: FrameLayout? = null
    private var lifecycleOwner: CoverLifecycleOwner? = null

    val isShowing: Boolean
        get() = rootView != null

    fun updateMasks(rects: List<Rect>) {
        if (rects.isEmpty()) {
            dismissCover()
            return
        }

        maskedRects.value = rects.map { Rect(it) }

        val existing = rootView
        if (existing != null) {
            refreshWindowOrigin(existing)
            return
        }

        val owner = CoverLifecycleOwner()
        owner.onCreate()
        lifecycleOwner = owner

        val container = FrameLayout(serviceContext).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
        }
        container.setViewTreeLifecycleOwner(owner)
        container.setViewTreeSavedStateRegistryOwner(owner)
        container.setViewTreeViewModelStoreOwner(owner)

        val composeView = ComposeView(serviceContext).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                AegisLockTheme(darkTheme = true) {
                    val currentRects by maskedRects.collectAsState()
                    val origin by windowOrigin.collectAsState()
                    val density = LocalDensity.current

                    Box(modifier = Modifier.fillMaxSize()) {
                        currentRects.forEach { rect ->
                            val localLeft = rect.left - origin.x
                            val localTop = rect.top - origin.y
                            val widthPx = rect.width().coerceAtLeast(0)
                            val heightPx = rect.height().coerceAtLeast(0)
                            if (widthPx > 0 && heightPx > 0) {
                                val widthDp = with(density) { widthPx.toDp() }
                                val heightDp = with(density) { heightPx.toDp() }
                                LockedRecentsPrivacyCard(
                                    showLabel = widthDp >= 96.dp && heightDp >= 140.dp,
                                    modifier = Modifier
                                        .offset { IntOffset(localLeft, localTop) }
                                        .size(width = widthDp, height = heightDp)
                                )
                            }
                        }
                    }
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

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_SECURE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val added = runCatching {
            windowManager.addView(container, params)
        }.isSuccess

        if (added) {
            owner.onResume()
            rootView = container
            container.post { refreshWindowOrigin(container) }
        } else {
            owner.onDestroy()
            lifecycleOwner = null
        }
    }

    fun dismissCover() {
        maskedRects.value = emptyList()
        val view = rootView
        rootView = null
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
        }
        lifecycleOwner?.onDestroy()
        lifecycleOwner = null
    }

    private fun refreshWindowOrigin(view: FrameLayout) {
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val next = IntOffset(loc[0], loc[1])
        if (windowOrigin.value != next) {
            windowOrigin.value = next
        }
    }

    private class CoverLifecycleOwner :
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

@Composable
private fun LockedRecentsPrivacyCard(
    showLabel: Boolean,
    modifier: Modifier = Modifier
) {
    val cardShape = RoundedCornerShape(22.dp)
    Box(
        modifier = modifier
            .clip(cardShape)
            .background(Color.Black)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0x38FFFFFF), Color(0x10FFFFFF), Color(0x22FFFFFF))
                ),
                shape = cardShape
            )
            .padding(16.dp),
        contentAlignment = Alignment.Center
    ) {
        if (showLabel) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF0D141D))
                        .border(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0x55FFFFFF), Color(0x16FFFFFF))
                            ),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = stringResource(R.string.recents_privacy_label),
                        tint = Color(0xFF34D399),
                        modifier = Modifier.size(21.dp)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = stringResource(R.string.recents_privacy_label),
                    fontFamily = SpaceGroteskFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    letterSpacing = 0.8.sp,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
