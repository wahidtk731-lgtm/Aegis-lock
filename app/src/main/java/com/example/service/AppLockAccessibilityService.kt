package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import com.example.AegisLockApplication
import com.example.data.model.SecuritySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Zero-notification, zero-polling, event-driven app lock & Recents privacy guard.
 * Listens strictly to window state/window changes (canRetrieveWindowContent=false) and attaches:
 *  1) A solid pitch-black Liquid Glass lock overlay directly over locked apps, and
 *  2) A pitch-black Recents privacy cover over preview cards whenever Recents ("Close all") opens.
 */
class AppLockAccessibilityService : AccessibilityService() {

    companion object {
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val RECENTS_CLASS_KEYWORDS = listOf(
            "recents",
            "overview",
            "taskview",
            "quickstep",
            "recentsactivity",
            "recentswindow"
        )

        private val RECENTS_LABEL_KEYWORDS = listOf(
            "recent apps",
            "recents",
            "overview",
            "close all"
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var serviceScope: CoroutineScope? = null
    private var overlayController: GlassLockOverlayController? = null
    private var recentsCoverController: RecentsPrivacyOverlayController? = null

    @Volatile
    private var lockedPackages: Set<String> = emptySet()

    @Volatile
    private var currentSettings: SecuritySettings = SecuritySettings()

    @Volatile
    private var ignoredInputMethods: Set<String> = emptySet()

    @Volatile
    private var lockedAppRecentlyUsed: Boolean = false

    @Volatile
    private var lastNonSystemPackage: String? = null

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                val app = application as AegisLockApplication
                app.relockEngine.onScreenOff(currentSettings.relockMode)
                lockedAppRecentlyUsed = false
                mainHandler.post {
                    overlayController?.dismissOverlay()
                    recentsCoverController?.dismissCover()
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isConnected.value = true

        val app = application as AegisLockApplication
        overlayController = GlassLockOverlayController(
            serviceContext = this,
            app = app,
            onNavigateHome = { performGlobalAction(GLOBAL_ACTION_HOME) }
        )
        recentsCoverController = RecentsPrivacyOverlayController(
            serviceContext = this,
            onGoHome = { performGlobalAction(GLOBAL_ACTION_HOME) }
        )

        ignoredInputMethods = runCatching {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.enabledInputMethodList?.map { it.packageName }?.toSet().orEmpty()
        }.getOrDefault(emptySet())

        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        ContextCompat.registerReceiver(
            this,
            screenOffReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        serviceScope = scope
        scope.launch {
            combine(
                app.appLockRepository.effectiveLockedPackages,
                app.securityPrefsRepository.settings
            ) { packages, settings ->
                packages to settings
            }.collectLatest { (packages, settings) ->
                lockedPackages = packages
                currentSettings = settings
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return
        }

        val settings = currentSettings
        if (!settings.hasPin) return

        val pkg = event.packageName?.toString().orEmpty()
        val className = event.className?.toString().orEmpty()
        val contentDesc = event.contentDescription?.toString().orEmpty()
        val eventTexts = event.text?.joinToString(" ").orEmpty()

        // 1. Detect Recents / Overview ("Close all" app switcher) across Samsung One UI & stock Android
        if (isRecentsEvent(pkg, className, contentDesc, eventTexts)) {
            if (lockedPackages.isNotEmpty() &&
                (lockedAppRecentlyUsed || lastNonSystemPackage in lockedPackages || overlayController?.isShowing == true)
            ) {
                val app = application as AegisLockApplication
                app.relockEngine.lockAllNow()
                mainHandler.post {
                    overlayController?.dismissOverlay()
                    recentsCoverController?.showCover()
                }
            }
            return
        }

        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || pkg.isEmpty()) return

        // Ignore our own package (including transparent biometric & face bridges), keyboards, and non-recents SystemUI
        if (pkg == packageName || pkg == "com.android.systemui" || pkg in ignoredInputMethods) {
            return
        }

        // User left Recents to Home or another app -> dismiss any Recents cover
        if (recentsCoverController?.isShowing == true) {
            mainHandler.post { recentsCoverController?.dismissCover() }
        }

        val app = application as AegisLockApplication
        lastNonSystemPackage = pkg
        if (pkg in lockedPackages) {
            lockedAppRecentlyUsed = true
        }

        app.relockEngine.onForegroundAppChanged(
            newPackage = pkg,
            selfPackage = packageName,
            mode = settings.relockMode
        )

        val shouldLock = app.relockEngine.shouldPromptLock(
            packageName = pkg,
            effectiveLockedPackages = lockedPackages,
            mode = settings.relockMode,
            timerMinutes = settings.relockTimerMinutes
        )

        if (shouldLock) {
            mainHandler.post {
                overlayController?.showOverlay(pkg)
            }
        } else {
            val controller = overlayController
            if (controller != null && controller.isShowing && controller.activeTargetPackage != pkg) {
                mainHandler.post { controller.dismissOverlay() }
            }
        }
    }

    private fun isRecentsEvent(
        pkg: String,
        className: String,
        contentDesc: String,
        eventTexts: String
    ): Boolean {
        val lowerClass = className.lowercase()
        val lowerText = "$contentDesc $eventTexts".lowercase()

        if (RECENTS_CLASS_KEYWORDS.any { lowerClass.contains(it) }) return true
        if (RECENTS_LABEL_KEYWORDS.any { lowerText.contains(it) }) return true

        // Samsung One UI Home often reports Launcher/Recents transitions under com.sec.android.app.launcher
        if (pkg == "com.sec.android.app.launcher" &&
            (lowerClass.contains("recents") || lowerClass.contains("task") || lowerClass.contains("overview"))
        ) {
            return true
        }

        return false
    }

    override fun onInterrupt() {
        mainHandler.post {
            overlayController?.dismissOverlay()
            recentsCoverController?.dismissCover()
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        _isConnected.value = false
        lockedAppRecentlyUsed = false
        mainHandler.post {
            overlayController?.dismissOverlay()
            recentsCoverController?.dismissCover()
        }
        overlayController = null
        recentsCoverController = null
        runCatching { unregisterReceiver(screenOffReceiver) }
        serviceScope?.cancel()
        serviceScope = null
    }
}
