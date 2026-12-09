package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
 *  1) Attaches a 100% solid pitch-black Liquid Glass lock overlay directly over locked apps.
 *  2) Detects Samsung One UI & Android Recents ("Close all") windows strictly on the Home Launcher /
 *     SystemUI window hierarchy (never inspecting user apps) and covers app preview cards while
 *     keeping "Close all" visible and tappable whenever at least one app is locked.
 */
class AppLockAccessibilityService : AccessibilityService() {

    companion object {
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val KNOWN_LAUNCHER_PACKAGES = setOf(
            "com.sec.android.app.launcher",
            "com.android.systemui",
            "com.google.android.apps.nexuslauncher",
            "com.android.launcher3",
            "com.miui.home",
            "com.oppo.launcher",
            "com.oneplus.launcher",
            "com.huawei.android.launcher"
        )

        private val RECENTS_CLASS_KEYWORDS = listOf(
            "recents",
            "overview",
            "taskview",
            "recentsactivity",
            "recentswindow"
        )

        private val RECENTS_TEXT_KEYWORDS = listOf(
            "close all",
            "clear all",
            "recent apps",
            "recents",
            "overview"
        )

        private val CLOSE_ALL_TEXT_LABELS = listOf(
            "Close all",
            "Clear all"
        )

        private val RECENTS_VIEW_ID_TOKENS = listOf(
            "clear_all",
            "close_all",
            "sec_clear_all",
            "overview_panel",
            "recents_view",
            "task_view",
            "recent_apps",
            "task_thumbnail",
            "snapshot"
        )

        private val CLOSE_ALL_VIEW_ID_TOKENS = listOf(
            "clear_all",
            "close_all",
            "sec_clear_all"
        )

        private val EXACT_RECENTS_VIEW_IDS = listOf(
            "com.sec.android.app.launcher:id/clear_all",
            "com.sec.android.app.launcher:id/clear_all_button",
            "com.sec.android.app.launcher:id/sec_clear_all",
            "com.sec.android.app.launcher:id/overview_panel",
            "com.sec.android.app.launcher:id/recents_view",
            "com.sec.android.app.launcher:id/task_view",
            "com.android.launcher3:id/clear_all",
            "com.android.launcher3:id/overview_panel",
            "com.google.android.apps.nexuslauncher:id/clear_all",
            "com.google.android.apps.nexuslauncher:id/overview_panel",
            "com.android.systemui:id/recents_view",
            "com.android.systemui:id/dismiss_task"
        )

        private const val CONTENT_PROBE_THROTTLE_MS = 55L
        private const val RECENTS_DISMISS_GRACE_MS = 260L
        private const val MAX_TREE_NODES_INSPECTED = 60
        private const val MAX_TREE_DEPTH = 4
    }

    private data class RecentsProbeResult(
        val isRecentsVisible: Boolean,
        val closeAllTopPx: Int? = null
    )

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
    private var launcherAndSystemPackages: Set<String> = KNOWN_LAUNCHER_PACKAGES

    @Volatile
    private var lastContentProbeMs: Long = 0L

    @Volatile
    private var lastRecentsConfirmedMs: Long = 0L

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                val app = application as AegisLockApplication
                app.relockEngine.onScreenOff(currentSettings.relockMode)
                lastRecentsConfirmedMs = 0L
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

        launcherAndSystemPackages = resolveLauncherPackages()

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
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }

        val settings = currentSettings
        if (!settings.hasPin) return

        val pkg = event.packageName?.toString().orEmpty()

        // Fast-path: NEVER inspect content-changed events for user/system apps (only Launcher/SystemUI)
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (pkg !in launcherAndSystemPackages || lockedPackages.isEmpty()) return
            val now = SystemClock.elapsedRealtime()
            if (now - lastContentProbeMs < CONTENT_PROBE_THROTTLE_MS) return
            lastContentProbeMs = now
            evaluateRecentsOnLauncher(event)
            return
        }

        // Ignore our own package (including biometric/face bridges) and keyboards
        if (pkg == packageName || pkg in ignoredInputMethods) {
            return
        }

        // Window list changed or Launcher/SystemUI window state changed -> check Recents ("Close all")
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED || pkg in launcherAndSystemPackages) {
            val handledRecents = evaluateRecentsOnLauncher(event)
            if (handledRecents) return

            // Ignore non-recents SystemUI overlays (volume slider, notification shade)
            if (pkg == "com.android.systemui" || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
                return
            }
        }

        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || pkg.isEmpty()) return

        // User switched into a real non-launcher app -> immediately dismiss any Recents cover
        if (pkg !in launcherAndSystemPackages && recentsCoverController?.isShowing == true) {
            lastRecentsConfirmedMs = 0L
            mainHandler.post { recentsCoverController?.dismissCover() }
        }

        val app = application as AegisLockApplication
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
                recentsCoverController?.dismissCover()
                overlayController?.showOverlay(pkg, settings)
            }
        } else {
            val controller = overlayController
            if (controller != null && controller.isShowing && controller.activeTargetPackage != pkg) {
                mainHandler.post { controller.dismissOverlay() }
            }
        }
    }

    /**
     * Checks strictly Launcher / SystemUI windows for Recents ("Close all") markers.
     * Returns true when Recents is active and the black privacy cover is displayed.
     */
    private fun evaluateRecentsOnLauncher(event: AccessibilityEvent): Boolean {
        if (lockedPackages.isEmpty()) {
            if (recentsCoverController?.isShowing == true) {
                mainHandler.post { recentsCoverController?.dismissCover() }
            }
            return false
        }

        val probe = probeRecentsState(event)
        val now = SystemClock.elapsedRealtime()

        if (probe.isRecentsVisible) {
            lastRecentsConfirmedMs = now
            val app = application as AegisLockApplication
            app.relockEngine.lockAllNow()
            mainHandler.post {
                overlayController?.dismissOverlay()
                recentsCoverController?.showCover(probe.closeAllTopPx)
            }
            return true
        }

        // Recents not detected on this launcher event -> dismiss only after grace window
        // so Samsung One UI's opening redraw burst never flickers or prematurely closes the cover.
        if (recentsCoverController?.isShowing == true) {
            val elapsed = now - lastRecentsConfirmedMs
            if (elapsed >= RECENTS_DISMISS_GRACE_MS) {
                lastRecentsConfirmedMs = 0L
                mainHandler.post { recentsCoverController?.dismissCover() }
            } else {
                // Keep cover steady during transition burst
                return true
            }
        }
        return false
    }

    private fun probeRecentsState(event: AccessibilityEvent): RecentsProbeResult {
        // 1. Fast check on event metadata itself
        val className = event.className?.toString().orEmpty().lowercase()
        val eventMetaText = buildString {
            event.contentDescription?.let { append(it).append(' ') }
            event.text?.forEach { append(it).append(' ') }
        }.lowercase()

        var detected = RECENTS_CLASS_KEYWORDS.any { className.contains(it) } ||
            RECENTS_TEXT_KEYWORDS.any { eventMetaText.contains(it) }
        var closeAllTopPx: Int? = null

        // 2. Check interactive windows belonging strictly to Launcher / SystemUI (never user apps)
        val candidateRoots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            windows?.forEach { win ->
                val winTitle = win.title?.toString().orEmpty().lowercase()
                val root = win.root
                val rootPkg = root?.packageName?.toString().orEmpty()
                if (rootPkg in launcherAndSystemPackages) {
                    if (RECENTS_TEXT_KEYWORDS.any { winTitle.contains(it) }) {
                        detected = true
                    }
                    candidateRoots.add(root)
                } else {
                    @Suppress("DEPRECATION")
                    root?.recycle()
                }
            }
        }

        if (candidateRoots.isEmpty()) {
            runCatching {
                val activeRoot = rootInActiveWindow
                val activePkg = activeRoot?.packageName?.toString().orEmpty()
                if (activePkg in launcherAndSystemPackages) {
                    candidateRoots.add(activeRoot)
                } else {
                    @Suppress("DEPRECATION")
                    activeRoot?.recycle()
                }
            }
        }

        try {
            for (root in candidateRoots) {
                val nodeProbe = inspectLauncherRootForRecents(root)
                if (nodeProbe.isRecentsVisible) {
                    detected = true
                    if (nodeProbe.closeAllTopPx != null) {
                        closeAllTopPx = nodeProbe.closeAllTopPx
                    }
                }
            }
        } finally {
            candidateRoots.forEach { node ->
                @Suppress("DEPRECATION")
                runCatching { node.recycle() }
            }
        }

        return RecentsProbeResult(
            isRecentsVisible = detected,
            closeAllTopPx = closeAllTopPx
        )
    }

    private fun inspectLauncherRootForRecents(root: AccessibilityNodeInfo): RecentsProbeResult {
        var foundRecents = false
        var closeAllTopPx: Int? = null

        // A. Direct view ID lookup (fastest, language-independent)
        for (viewId in EXACT_RECENTS_VIEW_IDS) {
            val matches = runCatching { root.findAccessibilityNodeInfosByViewId(viewId) }.getOrNull()
            if (!matches.isNullOrEmpty()) {
                for (node in matches) {
                    if (node.isVisibleToUser) {
                        foundRecents = true
                        if (CLOSE_ALL_VIEW_ID_TOKENS.any { viewId.contains(it) }) {
                            val rect = Rect()
                            node.getBoundsInScreen(rect)
                            if (rect.top > 0) closeAllTopPx = rect.top
                        }
                    }
                    @Suppress("DEPRECATION")
                    runCatching { node.recycle() }
                }
            }
        }

        // B. Text lookup for "Close all" / "Clear all" (captures exact button top for height alignment)
        if (closeAllTopPx == null) {
            for (label in CLOSE_ALL_TEXT_LABELS) {
                val matches = runCatching { root.findAccessibilityNodeInfosByText(label) }.getOrNull()
                if (!matches.isNullOrEmpty()) {
                    for (node in matches) {
                        val nodeText = node.text?.toString().orEmpty().trim()
                        val nodeDesc = node.contentDescription?.toString().orEmpty().trim()
                        if (node.isVisibleToUser &&
                            (nodeText.equals(label, ignoreCase = true) ||
                                nodeDesc.equals(label, ignoreCase = true))
                        ) {
                            foundRecents = true
                            val rect = Rect()
                            node.getBoundsInScreen(rect)
                            if (rect.top > 0) closeAllTopPx = rect.top
                        }
                        @Suppress("DEPRECATION")
                        runCatching { node.recycle() }
                    }
                }
            }
        }

        if (foundRecents && closeAllTopPx != null) {
            return RecentsProbeResult(true, closeAllTopPx)
        }

        // C. Shallow BFS on Launcher/SystemUI node IDs only (catches localized One UI / OEM labels)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        var visited = 0
        val childCount = root.childCount.coerceAtMost(24)
        for (i in 0 until childCount) {
            root.getChild(i)?.let { queue.add(it to 1) }
        }

        while (queue.isNotEmpty() && visited < MAX_TREE_NODES_INSPECTED) {
            val (node, depth) = queue.removeFirst()
            visited++
            try {
                if (node.isVisibleToUser) {
                    val resId = node.viewIdResourceName.orEmpty().lowercase()
                    if (resId.isNotEmpty() && RECENTS_VIEW_ID_TOKENS.any { resId.contains(it) }) {
                        foundRecents = true
                        if (closeAllTopPx == null && CLOSE_ALL_VIEW_ID_TOKENS.any { resId.contains(it) }) {
                            val rect = Rect()
                            node.getBoundsInScreen(rect)
                            if (rect.top > 0) closeAllTopPx = rect.top
                        }
                    }
                    if (!foundRecents) {
                        val desc = node.contentDescription?.toString().orEmpty().lowercase()
                        val txt = node.text?.toString().orEmpty().lowercase()
                        if (RECENTS_TEXT_KEYWORDS.any { desc.contains(it) || txt.contains(it) }) {
                            foundRecents = true
                            if (closeAllTopPx == null && (txt == "close all" || txt == "clear all")) {
                                val rect = Rect()
                                node.getBoundsInScreen(rect)
                                if (rect.top > 0) closeAllTopPx = rect.top
                            }
                        }
                    }
                }
                if (depth < MAX_TREE_DEPTH && (!foundRecents || closeAllTopPx == null)) {
                    val count = node.childCount.coerceAtMost(12)
                    for (i in 0 until count) {
                        node.getChild(i)?.let { queue.add(it to (depth + 1)) }
                    }
                }
            } finally {
                @Suppress("DEPRECATION")
                runCatching { node.recycle() }
            }
        }

        // Clean up any queued nodes remaining if we hit the budget early
        while (queue.isNotEmpty()) {
            val (leftover, _) = queue.removeFirst()
            @Suppress("DEPRECATION")
            runCatching { leftover.recycle() }
        }

        return RecentsProbeResult(foundRecents, closeAllTopPx)
    }

    private fun resolveLauncherPackages(): Set<String> {
        val result = KNOWN_LAUNCHER_PACKAGES.toMutableSet()
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            resolved?.activityInfo?.packageName?.let { result.add(it) }
        }
        return result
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
        lastRecentsConfirmedMs = 0L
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
