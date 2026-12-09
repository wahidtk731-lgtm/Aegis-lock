package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import com.example.AegisLockApplication
import com.example.data.model.RecentsPrivacyMode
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
 * Zero-notification, event-driven app lock & live-tracking per-card Recents privacy guard.
 *  1) Attaches a 100% opaque lock overlay directly over locked apps.
 *  2) Strictly blocks Notification Panel / Quick Settings / SystemUI overlays from ever
 *     triggering the Recents privacy box.
 *  3) Jumps straight to the Home Launcher's RecentsView / overview_panel (skipping hidden
 *     Home screen Workspace icons), matches ONLY locked app cards bidirectionally, and runs
 *     a lightweight 32ms frame tracker strictly while Close apps is open so each pitch-black
 *     "Privacy" card glides smoothly with its locked app card as you swipe.
 */
class AppLockAccessibilityService : AccessibilityService() {

    companion object {
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"

        // Strictly Home Launchers (NEVER com.android.systemui on Android 10+ — SystemUI hosts
        // the Notification Panel / Quick Settings shade which has a "Clear all" button!)
        private val KNOWN_LAUNCHER_PACKAGES = setOf(
            "com.sec.android.app.launcher",
            "com.google.android.apps.nexuslauncher",
            "com.android.launcher3",
            "com.miui.home",
            "com.oppo.launcher",
            "com.oneplus.launcher",
            "com.huawei.android.launcher"
        )

        private val SYSTEM_UI_SHADE_KEYWORDS = listOf(
            "notification",
            "shade",
            "quick settings",
            "quick_settings",
            "qs_panel",
            "status_bar",
            "statusbar",
            "keyguard",
            "volume",
            "control center",
            "control_center",
            "power"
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
            "recent apps",
            "recents",
            "overview"
        )

        private val RECENTS_VIEW_ID_TOKENS = listOf(
            "close_all",
            "sec_clear_all",
            "clear_all",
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

        private val DIRECT_RECENTS_CONTAINER_SUFFIXES = listOf(
            ":id/overview_panel",
            ":id/recents_view"
        )

        private val DIRECT_CLOSE_ALL_SUFFIXES = listOf(
            ":id/clear_all",
            ":id/clear_all_button",
            ":id/sec_clear_all",
            ":id/close_all"
        )

        private val TASK_CARD_ID_TOKENS = listOf(
            "task_view",
            "recent_task",
            "task_item",
            "task_card",
            "recents_task",
            "/task"
        )

        private val SNAPSHOT_ID_TOKENS = listOf(
            "snapshot",
            "thumbnail",
            "task_thumbnail",
            "task_view_thumbnail",
            "preview"
        )

        private const val CONTENT_PROBE_THROTTLE_MS = 16L
        private const val SCROLL_PROBE_THROTTLE_MS = 12L
        private const val LIVE_TRACKER_INTERVAL_MS = 32L
        private const val RECENTS_DISMISS_GRACE_MS = 180L
        private const val MASK_GLIDE_RETENTION_MS = 110L
        private const val MAX_TREE_NODES_INSPECTED = 180
        private const val MAX_TREE_DEPTH = 10
    }

    private data class RecentsProbeResult(
        val isRecentsVisible: Boolean,
        val isSystemShadeBlocking: Boolean = false,
        val lockedCardRects: List<Rect> = emptyList(),
        val sawAnyLabeledCard: Boolean = false,
        val closeAllTopPx: Int? = null
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var serviceScope: CoroutineScope? = null
    private var overlayController: GlassLockOverlayController? = null
    private var recentsCoverController: RecentsPrivacyOverlayController? = null

    @Volatile
    private var lockedPackages: Set<String> = emptySet()

    @Volatile
    private var lockedAppLabels: Set<String> = emptySet()

    @Volatile
    private var currentSettings: SecuritySettings = SecuritySettings()

    @Volatile
    private var ignoredInputMethods: Set<String> = emptySet()

    @Volatile
    private var launcherPackages: Set<String> = KNOWN_LAUNCHER_PACKAGES

    @Volatile
    private var lastContentProbeMs: Long = 0L

    @Volatile
    private var lastScrollProbeMs: Long = 0L

    @Volatile
    private var lastRecentsConfirmedMs: Long = 0L

    @Volatile
    private var lastLockedMatchMs: Long = 0L

    @Volatile
    private var lastMatchedLockedRects: List<Rect> = emptyList()

    @Volatile
    private var isRecentsSessionActive: Boolean = false

    @Volatile
    private var isLiveTrackerScheduled: Boolean = false

    /**
     * Lightweight frame tracker that runs STRICTLY while Close apps (Recents) is visibly open.
     * Android Quickstep / Samsung One UI animates horizontal card swipes via translationX without
     * firing Accessibility scroll events on every frame; this keeps locked "Privacy" cards
     * gliding smoothly with the finger and stops immediately the instant Recents closes.
     */
    private val liveRecentsTrackerRunnable = object : Runnable {
        override fun run() {
            isLiveTrackerScheduled = false
            if (!isRecentsSessionActive || lockedPackages.isEmpty() || !currentSettings.hasPin) {
                return
            }
            val stillInRecents = evaluateRecentsState(event = null)
            if (stillInRecents && isRecentsSessionActive) {
                isLiveTrackerScheduled = true
                mainHandler.postDelayed(this, LIVE_TRACKER_INTERVAL_MS)
            }
        }
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                val app = application as AegisLockApplication
                app.relockEngine.onScreenOff(currentSettings.relockMode)
                stopRecentsSession()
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
        recentsCoverController = RecentsPrivacyOverlayController(serviceContext = this)

        ignoredInputMethods = runCatching {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.enabledInputMethodList?.map { it.packageName }?.toSet().orEmpty()
        }.getOrDefault(emptySet())

        launcherPackages = resolveLauncherPackages()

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
                lockedAppLabels = buildLockedLabelSet(app, packages)
                currentSettings = settings
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            type != AccessibilityEvent.TYPE_VIEW_SCROLLED
        ) {
            return
        }

        val settings = currentSettings
        if (!settings.hasPin) return

        val pkg = event.packageName?.toString().orEmpty()

        // Notification Shade / Quick Settings / Volume / Lockscreen guard:
        // SystemUI events MUST NEVER trigger the Recents privacy box, and pulling down
        // the notification panel immediately dismisses any active Recents privacy cover.
        if (pkg == SYSTEM_UI_PACKAGE) {
            if (isEventFromNotificationOrSystemShade(event) || isSystemShadeWindowVisible()) {
                if (isRecentsSessionActive || recentsCoverController?.isShowing == true) {
                    stopRecentsSession()
                    recentsCoverController?.dismissCover()
                }
            }
            return
        }

        // Fast-path: NEVER inspect content/scroll events for user or system apps (Launcher only)
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED
        ) {
            if (pkg !in launcherPackages || lockedPackages.isEmpty()) return
            val now = SystemClock.elapsedRealtime()
            if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                if (now - lastScrollProbeMs < SCROLL_PROBE_THROTTLE_MS) return
                lastScrollProbeMs = now
            } else {
                if (now - lastContentProbeMs < CONTENT_PROBE_THROTTLE_MS) return
                lastContentProbeMs = now
            }
            evaluateRecentsState(event = event)
            return
        }

        // Ignore our own package (including biometric/face bridges) and keyboards
        if (pkg == packageName || pkg in ignoredInputMethods) {
            return
        }

        // Window list changed or Launcher window state changed -> check Recents ("Close all")
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED || pkg in launcherPackages) {
            val handledRecents = evaluateRecentsState(event = event)
            if (handledRecents) return

            if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
                return
            }
        }

        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || pkg.isEmpty()) return

        // User switched into a real non-launcher app -> immediately dismiss any Recents card masks
        if (pkg !in launcherPackages) {
            if (isRecentsSessionActive || recentsCoverController?.isShowing == true) {
                stopRecentsSession()
                recentsCoverController?.dismissCover()
            }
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
     * Checks strictly Launcher windows for Recents ("Close all") while rejecting SystemUI
     * Notification Shade / Quick Settings overlays, then updates live per-card "Privacy" masks.
     */
    private fun evaluateRecentsState(event: AccessibilityEvent?): Boolean {
        if (lockedPackages.isEmpty()) {
            if (isRecentsSessionActive || recentsCoverController?.isShowing == true) {
                stopRecentsSession()
                recentsCoverController?.dismissCover()
            }
            return false
        }

        val probe = probeRecentsState(event)
        val now = SystemClock.elapsedRealtime()

        // Hard block: if Notification Panel / Quick Settings shade is open, immediately hide cover
        if (probe.isSystemShadeBlocking) {
            if (isRecentsSessionActive || recentsCoverController?.isShowing == true) {
                stopRecentsSession()
                recentsCoverController?.dismissCover()
            }
            return false
        }

        if (probe.isRecentsVisible) {
            val enteringFreshSession = !isRecentsSessionActive
            isRecentsSessionActive = true
            lastRecentsConfirmedMs = now

            if (enteringFreshSession) {
                val app = application as AegisLockApplication
                app.relockEngine.lockAllNow()
            }

            val masksToShow = if (currentSettings.recentsPrivacyMode == RecentsPrivacyMode.FULL_SHIELD) {
                val fullShieldRect = computeFullRecentsShieldRect(probe.closeAllTopPx)
                lastMatchedLockedRects = listOf(fullShieldRect)
                lastLockedMatchMs = now
                lastMatchedLockedRects
            } else {
                when {
                    probe.lockedCardRects.isNotEmpty() -> {
                        lastMatchedLockedRects = probe.lockedCardRects
                        lastLockedMatchMs = now
                        probe.lockedCardRects
                    }
                    // Brief glide buffer ONLY during a rapid frame drop (never a fake static center box)
                    lastMatchedLockedRects.isNotEmpty() &&
                        (now - lastLockedMatchMs) <= MASK_GLIDE_RETENTION_MS &&
                        !probe.sawAnyLabeledCard -> {
                        lastMatchedLockedRects
                    }
                    else -> {
                        // Unlocked cards only (or no locked card currently on screen) -> show nothing
                        lastMatchedLockedRects = emptyList()
                        emptyList()
                    }
                }
            }

            overlayController?.dismissOverlay()
            recentsCoverController?.updateMasks(
                rects = masksToShow,
                keepAttachedWhenEmpty = true
            )

            // Keep live 32ms card tracking active strictly while Recents is visible
            ensureLiveTrackerRunning()
            return true
        }

        if (isRecentsSessionActive || recentsCoverController?.isShowing == true) {
            val elapsed = now - lastRecentsConfirmedMs
            if (elapsed >= RECENTS_DISMISS_GRACE_MS) {
                stopRecentsSession()
                recentsCoverController?.dismissCover()
            } else {
                return true
            }
        }
        return false
    }

    private fun ensureLiveTrackerRunning() {
        if (!isLiveTrackerScheduled && isRecentsSessionActive) {
            isLiveTrackerScheduled = true
            mainHandler.postDelayed(liveRecentsTrackerRunnable, LIVE_TRACKER_INTERVAL_MS)
        }
    }

    private fun stopRecentsSession() {
        isRecentsSessionActive = false
        isLiveTrackerScheduled = false
        lastRecentsConfirmedMs = 0L
        lastLockedMatchMs = 0L
        lastMatchedLockedRects = emptyList()
        mainHandler.removeCallbacks(liveRecentsTrackerRunnable)
    }

    private fun isEventFromNotificationOrSystemShade(event: AccessibilityEvent): Boolean {
        val cls = event.className?.toString().orEmpty().lowercase()
        val desc = event.contentDescription?.toString().orEmpty().lowercase()
        val txt = event.text?.joinToString(" ").orEmpty().lowercase()
        return SYSTEM_UI_SHADE_KEYWORDS.any { kw ->
            cls.contains(kw) || desc.contains(kw) || txt.contains(kw)
        }
    }

    /**
     * Universally detects expanded Notification Panel, Quick Settings, or Samsung Control Center
     * across all languages by checking for any visible com.android.systemui overlay window that
     * spans at least 30% of screen height (collapsed status/nav bars are ~4% of screen height).
     */
    private fun isSystemShadeWindowVisible(): Boolean {
        val (screenW, screenH) = resolveScreenSizePx()
        val minShadeH = (screenH * 0.30f).toInt()
        val minShadeW = (screenW * 0.50f).toInt()
        return runCatching {
            val winList = windows ?: return@runCatching false
            for (win in winList) {
                val winTitle = win.title?.toString().orEmpty().lowercase()
                val root = win.root
                val rootPkg = root?.packageName?.toString().orEmpty()
                try {
                    if (rootPkg == SYSTEM_UI_PACKAGE) {
                        if (SYSTEM_UI_SHADE_KEYWORDS.any { winTitle.contains(it) }) {
                            val b = Rect()
                            win.getBoundsInScreen(b)
                            if (b.height() >= minShadeH) {
                                return@runCatching true
                            }
                        }
                        val bounds = Rect()
                        win.getBoundsInScreen(bounds)
                        if (bounds.height() >= minShadeH && bounds.width() >= minShadeW) {
                            return@runCatching true
                        }
                    }
                } finally {
                    @Suppress("DEPRECATION")
                    runCatching { root?.recycle() }
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun probeRecentsState(event: AccessibilityEvent?): RecentsProbeResult {
        val (screenW, screenH) = resolveScreenSizePx()
        val minShadeH = (screenH * 0.30f).toInt()
        val minShadeW = (screenW * 0.50f).toInt()

        val className = event?.className?.toString().orEmpty().lowercase()
        val eventPkg = event?.packageName?.toString().orEmpty()
        val eventMetaText = if (event != null && eventPkg in launcherPackages) {
            buildString {
                event.contentDescription?.let { append(it).append(' ') }
                event.text?.forEach { append(it).append(' ') }
            }.lowercase()
        } else {
            ""
        }

        var detected = (eventPkg in launcherPackages) && (
            RECENTS_CLASS_KEYWORDS.any { className.contains(it) } ||
                RECENTS_TEXT_KEYWORDS.any { eventMetaText.contains(it) }
            )
        var closeAllTopPx: Int? = null
        var sawAnyLabeledCard = false
        val matchedRects = mutableListOf<Rect>()

        // Strictly inspect windows: reject if Notification Shade / Quick Settings is expanded,
        // and collect ONLY Launcher roots (NEVER com.android.systemui).
        val candidateRoots = mutableListOf<AccessibilityNodeInfo>()
        var shadeBlocking = false
        runCatching {
            windows?.forEach { win ->
                val winTitle = win.title?.toString().orEmpty().lowercase()
                val root = win.root
                val rootPkg = root?.packageName?.toString().orEmpty()
                if (rootPkg == SYSTEM_UI_PACKAGE) {
                    val b = Rect()
                    win.getBoundsInScreen(b)
                    if (b.height() >= minShadeH && b.width() >= minShadeW) {
                        shadeBlocking = true
                    }
                    @Suppress("DEPRECATION")
                    runCatching { root?.recycle() }
                } else if (rootPkg in launcherPackages && root != null) {
                    if (RECENTS_TEXT_KEYWORDS.any { winTitle.contains(it) }) {
                        detected = true
                    }
                    candidateRoots.add(root)
                } else {
                    @Suppress("DEPRECATION")
                    runCatching { root?.recycle() }
                }
            }
        }

        if (shadeBlocking) {
            candidateRoots.forEach { node ->
                @Suppress("DEPRECATION")
                runCatching { node.recycle() }
            }
            return RecentsProbeResult(isRecentsVisible = false, isSystemShadeBlocking = true)
        }

        if (candidateRoots.isEmpty()) {
            runCatching {
                val activeRoot = rootInActiveWindow
                val activePkg = activeRoot?.packageName?.toString().orEmpty()
                if (activePkg == SYSTEM_UI_PACKAGE) {
                    shadeBlocking = true
                    @Suppress("DEPRECATION")
                    activeRoot?.recycle()
                } else if (activePkg in launcherPackages && activeRoot != null) {
                    candidateRoots.add(activeRoot)
                } else {
                    @Suppress("DEPRECATION")
                    activeRoot?.recycle()
                }
            }
        }

        if (shadeBlocking) {
            return RecentsProbeResult(isRecentsVisible = false, isSystemShadeBlocking = true)
        }

        try {
            for (root in candidateRoots) {
                val rootProbe = inspectLauncherRootForRecents(
                    root = root,
                    screenW = screenW,
                    screenH = screenH,
                    alreadyDetected = detected
                )
                if (rootProbe.isRecentsVisible) detected = true
                if (rootProbe.sawAnyLabeledCard) sawAnyLabeledCard = true
                if (rootProbe.closeAllTopPx != null) closeAllTopPx = rootProbe.closeAllTopPx
                matchedRects.addAll(rootProbe.lockedCardRects)
            }
        } finally {
            candidateRoots.forEach { node ->
                @Suppress("DEPRECATION")
                runCatching { node.recycle() }
            }
        }

        val cleanRects = if (detected) {
            deduplicateAndClipRects(matchedRects, screenW, screenH, closeAllTopPx)
        } else {
            emptyList()
        }

        return RecentsProbeResult(
            isRecentsVisible = detected,
            lockedCardRects = cleanRects,
            sawAnyLabeledCard = sawAnyLabeledCard,
            closeAllTopPx = closeAllTopPx
        )
    }

    /**
     * Fast Launcher-only Recents scanner:
     *  1) Directly queries overview_panel / recents_view + close_all on the launcher package
     *     to skip 200+ hidden Home Workspace icons in O(1).
     *  2) Scans ONLY visible Recents containers (pruning invisible Home Workspace subtrees)
     *     and matches locked app cards bidirectionally (top-down & bottom-up).
     */
    private fun inspectLauncherRootForRecents(
        root: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int,
        alreadyDetected: Boolean
    ): RecentsProbeResult {
        var foundRecents = alreadyDetected
        var closeAllTopPx: Int? = null
        var sawAnyLabeledCard = false
        val lockedRects = mutableListOf<Rect>()
        val rootPkg = root.packageName?.toString().orEmpty()

        // Step A: Direct O(1) lookup for "Close all" button on Launcher
        if (rootPkg.isNotEmpty()) {
            for (suffix in DIRECT_CLOSE_ALL_SUFFIXES) {
                val matches = runCatching {
                    root.findAccessibilityNodeInfosByViewId(rootPkg + suffix)
                }.getOrNull()
                if (!matches.isNullOrEmpty()) {
                    for (node in matches) {
                        if (node.isVisibleToUser) {
                            foundRecents = true
                            val rect = Rect()
                            node.getBoundsInScreen(rect)
                            if (rect.top > (screenH * 0.40f).toInt()) {
                                closeAllTopPx = rect.top
                            }
                        }
                        @Suppress("DEPRECATION")
                        runCatching { node.recycle() }
                    }
                    if (closeAllTopPx != null) break
                }
            }
        }

        // Fast-path for Full Shield mode: once Recents + Close all top bound are confirmed, done!
        if (currentSettings.recentsPrivacyMode == RecentsPrivacyMode.FULL_SHIELD &&
            foundRecents && closeAllTopPx != null
        ) {
            return RecentsProbeResult(
                isRecentsVisible = true,
                closeAllTopPx = closeAllTopPx
            )
        }

        // Step B: Direct O(1) jump into overview_panel / recents_view (skips hidden Home Workspace!)
        val directContainers = mutableListOf<AccessibilityNodeInfo>()
        if (rootPkg.isNotEmpty()) {
            for (suffix in DIRECT_RECENTS_CONTAINER_SUFFIXES) {
                val matches = runCatching {
                    root.findAccessibilityNodeInfosByViewId(rootPkg + suffix)
                }.getOrNull()
                if (!matches.isNullOrEmpty()) {
                    for (node in matches) {
                        if (node.isVisibleToUser) {
                            foundRecents = true
                            directContainers.add(node)
                        } else {
                            @Suppress("DEPRECATION")
                            runCatching { node.recycle() }
                        }
                    }
                    if (directContainers.isNotEmpty()) break
                }
            }
        }

        if (directContainers.isNotEmpty()) {
            try {
                for (container in directContainers) {
                    val sub = scanVisibleSubtreeForLockedCards(
                        startNode = container,
                        screenW = screenW,
                        screenH = screenH,
                        knownRecents = true
                    )
                    if (sub.sawAnyLabeledCard) sawAnyLabeledCard = true
                    if (closeAllTopPx == null && sub.closeAllTopPx != null) {
                        closeAllTopPx = sub.closeAllTopPx
                    }
                    lockedRects.addAll(sub.lockedCardRects)
                }
            } finally {
                directContainers.forEach { node ->
                    @Suppress("DEPRECATION")
                    runCatching { node.recycle() }
                }
            }

            return RecentsProbeResult(
                isRecentsVisible = foundRecents,
                lockedCardRects = lockedRects,
                sawAnyLabeledCard = sawAnyLabeledCard,
                closeAllTopPx = closeAllTopPx
            )
        }

        // Step C: Fallback pruned BFS on root (strictly prunes !isVisibleToUser Workspace subtrees)
        val fallback = scanVisibleSubtreeForLockedCards(
            startNode = root,
            screenW = screenW,
            screenH = screenH,
            knownRecents = foundRecents
        )
        return RecentsProbeResult(
            isRecentsVisible = foundRecents || fallback.isRecentsVisible,
            lockedCardRects = if (foundRecents || fallback.isRecentsVisible) fallback.lockedCardRects else emptyList(),
            sawAnyLabeledCard = fallback.sawAnyLabeledCard,
            closeAllTopPx = closeAllTopPx ?: fallback.closeAllTopPx
        )
    }

    /**
     * Scans a visible Launcher/Recents subtree while strictly pruning invisible Home Workspace
     * branches, locating every visible locked app card (including side-peeking cards).
     */
    private fun scanVisibleSubtreeForLockedCards(
        startNode: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int,
        knownRecents: Boolean
    ): RecentsProbeResult {
        var foundRecents = knownRecents
        var closeAllTopPx: Int? = null
        var sawAnyLabeledCard = false
        val lockedRects = mutableListOf<Rect>()
        val labels = lockedAppLabels

        val density = resources.displayMetrics.density
        val minCardW = (20f * density).toInt()
        val minCardH = (screenH * 0.22f).toInt()
        val maxCardH = (screenH * 0.96f).toInt()

        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        var visited = 0
        val startChildren = startNode.childCount.coerceAtMost(32)
        for (i in 0 until startChildren) {
            val child = startNode.getChild(i) ?: continue
            if (child.isVisibleToUser || knownRecents) {
                queue.add(child to 1)
            } else {
                @Suppress("DEPRECATION")
                runCatching { child.recycle() }
            }
        }

        while (queue.isNotEmpty() && visited < MAX_TREE_NODES_INSPECTED) {
            val (node, depth) = queue.removeFirst()
            visited++
            var matchedCardHere = false
            try {
                val visible = node.isVisibleToUser
                val resId = node.viewIdResourceName.orEmpty().lowercase()
                val cls = node.className?.toString().orEmpty().lowercase()
                val desc = node.contentDescription?.toString().orEmpty()
                val txt = node.text?.toString().orEmpty()
                val lowerDesc = desc.lowercase()
                val lowerTxt = txt.lowercase()

                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val visLeft = bounds.left.coerceIn(0, screenW)
                val visRight = bounds.right.coerceIn(0, screenW)
                val visTop = bounds.top.coerceIn(0, screenH)
                val visBottom = bounds.bottom.coerceIn(0, screenH)
                val visW = visRight - visLeft
                val visH = visBottom - visTop
                val intersectsScreen = visW > 0 && visH > 0

                if (visible) {
                    if (resId.isNotEmpty() && RECENTS_VIEW_ID_TOKENS.any { resId.contains(it) }) {
                        foundRecents = true
                        if (closeAllTopPx == null &&
                            CLOSE_ALL_VIEW_ID_TOKENS.any { resId.contains(it) } &&
                            bounds.top > (screenH * 0.40f).toInt()
                        ) {
                            closeAllTopPx = bounds.top
                        }
                    }

                    if (cls.isNotEmpty() && RECENTS_CLASS_KEYWORDS.any { cls.contains(it) }) {
                        foundRecents = true
                    }

                    if (RECENTS_TEXT_KEYWORDS.any { lowerDesc.contains(it) || lowerTxt.contains(it) }) {
                        foundRecents = true
                        if (closeAllTopPx == null &&
                            (lowerTxt.trim() == "close all" ||
                                lowerDesc.trim() == "close all") &&
                            bounds.top > (screenH * 0.40f).toInt()
                        ) {
                            closeAllTopPx = bounds.top
                        }
                    }
                }

                // Direction 1 (Top-Down): TaskView / Card container -> check own + shallow labels
                val isExplicitTaskNode = cls.contains("taskview") ||
                    TASK_CARD_ID_TOKENS.any { resId.contains(it) } ||
                    SNAPSHOT_ID_TOKENS.any { resId.contains(it) }

                val isFullScreenWrapper = visW >= (screenW * 0.98f).toInt() &&
                    visH >= (screenH * 0.92f).toInt() &&
                    !isExplicitTaskNode

                val isCardSized = intersectsScreen &&
                    !isFullScreenWrapper &&
                    visW >= minCardW &&
                    visH >= minCardH &&
                    visH <= maxCardH &&
                    visBottom > (screenH * 0.22f).toInt()

                if (isCardSized && (isExplicitTaskNode || (foundRecents && (desc.isNotBlank() || txt.isNotBlank())))) {
                    val candidateLabels = collectCardLabelCandidates(node, desc, txt)
                    if (candidateLabels.isNotEmpty()) {
                        sawAnyLabeledCard = true
                        if (candidateLabels.any { matchesLockedLabel(it, labels) }) {
                            val exactCardRect = findBestSnapshotRect(node, bounds, screenW, screenH)
                            lockedRects.add(exactCardRect)
                            matchedCardHere = true
                        }
                    }
                }

                // Direction 2 (Bottom-Up): Header text or app icon matching a locked app
                // -> walk up 1..4 parents to find its enclosing TaskView & sibling snapshot Rect.
                if (!matchedCardHere && (desc.isNotBlank() || txt.isNotBlank())) {
                    val labelMatched = (desc.isNotBlank() && matchesLockedLabel(desc, labels)) ||
                        (txt.isNotBlank() && matchesLockedLabel(txt, labels))
                    if (labelMatched) {
                        val resolvedRect = resolveEnclosingCardRect(
                            labelNode = node,
                            labelBounds = bounds,
                            screenW = screenW,
                            screenH = screenH,
                            minCardW = minCardW,
                            minCardH = minCardH,
                            maxCardH = maxCardH
                        )
                        if (resolvedRect != null) {
                            sawAnyLabeledCard = true
                            lockedRects.add(resolvedRect)
                        }
                    }
                }

                // Prune invisible subtrees outside known Recents containers so hidden Home icons cost 0 nodes
                val shouldDescend = !matchedCardHere &&
                    depth < MAX_TREE_DEPTH &&
                    (visible || (knownRecents && intersectsScreen))
                if (shouldDescend) {
                    val count = node.childCount.coerceAtMost(20)
                    for (i in 0 until count) {
                        val child = node.getChild(i) ?: continue
                        if (child.isVisibleToUser || knownRecents) {
                            queue.add(child to (depth + 1))
                        } else {
                            @Suppress("DEPRECATION")
                            runCatching { child.recycle() }
                        }
                    }
                }
            } finally {
                @Suppress("DEPRECATION")
                runCatching { node.recycle() }
            }
        }

        while (queue.isNotEmpty()) {
            val (leftover, _) = queue.removeFirst()
            @Suppress("DEPRECATION")
            runCatching { leftover.recycle() }
        }

        return RecentsProbeResult(
            isRecentsVisible = foundRecents,
            lockedCardRects = if (foundRecents) lockedRects else emptyList(),
            sawAnyLabeledCard = sawAnyLabeledCard,
            closeAllTopPx = closeAllTopPx
        )
    }

    /**
     * Walks up 1..4 ancestors from a matched header/icon node to locate the enclosing
     * Recents TaskView card and its sibling snapshot/thumbnail preview bounds.
     */
    private fun resolveEnclosingCardRect(
        labelNode: AccessibilityNodeInfo,
        labelBounds: Rect,
        screenW: Int,
        screenH: Int,
        minCardW: Int,
        minCardH: Int,
        maxCardH: Int
    ): Rect? {
        var current: AccessibilityNodeInfo? = runCatching { labelNode.parent }.getOrNull()
        var step = 0
        while (current != null && step < 4) {
            step++
            var nextParent: AccessibilityNodeInfo? = null
            try {
                val resId = current.viewIdResourceName.orEmpty().lowercase()
                val cls = current.className?.toString().orEmpty().lowercase()
                val bounds = Rect()
                current.getBoundsInScreen(bounds)

                val visLeft = bounds.left.coerceIn(0, screenW)
                val visRight = bounds.right.coerceIn(0, screenW)
                val visTop = bounds.top.coerceIn(0, screenH)
                val visBottom = bounds.bottom.coerceIn(0, screenH)
                val visW = visRight - visLeft
                val visH = visBottom - visTop

                val isExplicitTaskContainer = cls.contains("taskview") ||
                    TASK_CARD_ID_TOKENS.any { resId.contains(it) }

                val isCarouselOrRoot = !isExplicitTaskContainer &&
                    visW >= (screenW * 0.96f).toInt() &&
                    (visH >= (screenH * 0.85f).toInt() || current.childCount >= 3)

                if (!isCarouselOrRoot &&
                    visW >= minCardW &&
                    visH >= minCardH &&
                    visH <= maxCardH &&
                    visBottom > (screenH * 0.22f).toInt()
                ) {
                    val snapshot = findBestSnapshotRect(current, bounds, screenW, screenH)
                    if (snapshot == bounds &&
                        labelBounds.bottom > bounds.top &&
                        labelBounds.bottom < bounds.top + (screenH * 0.12f).toInt() &&
                        bounds.bottom - labelBounds.bottom >= minCardH
                    ) {
                        return Rect(bounds.left, labelBounds.bottom, bounds.right, bounds.bottom)
                    }
                    return snapshot
                }

                if (step < 4) {
                    nextParent = runCatching { current.parent }.getOrNull()
                }
            } finally {
                @Suppress("DEPRECATION")
                runCatching { current.recycle() }
            }
            current = nextParent
        }
        return null
    }

    /**
     * Collects label candidates from a Recents card node and up to 2 levels of header/icon
     * children (including icons slightly scrolled off the left/right screen edge on side cards).
     */
    private fun collectCardLabelCandidates(
        cardNode: AccessibilityNodeInfo,
        ownDesc: String,
        ownText: String
    ): List<String> {
        val out = mutableListOf<String>()
        if (ownDesc.isNotBlank()) out.add(ownDesc)
        if (ownText.isNotBlank()) out.add(ownText)

        val count = cardNode.childCount.coerceAtMost(10)
        for (i in 0 until count) {
            val child = cardNode.getChild(i) ?: continue
            try {
                val cDesc = child.contentDescription?.toString().orEmpty()
                val cTxt = child.text?.toString().orEmpty()
                if (cDesc.isNotBlank()) out.add(cDesc)
                if (cTxt.isNotBlank()) out.add(cTxt)

                val subCount = child.childCount.coerceAtMost(6)
                for (j in 0 until subCount) {
                    val sub = child.getChild(j) ?: continue
                    try {
                        val sDesc = sub.contentDescription?.toString().orEmpty()
                        val sTxt = sub.text?.toString().orEmpty()
                        if (sDesc.isNotBlank()) out.add(sDesc)
                        if (sTxt.isNotBlank()) out.add(sTxt)
                    } finally {
                        @Suppress("DEPRECATION")
                        runCatching { sub.recycle() }
                    }
                }
            } finally {
                @Suppress("DEPRECATION")
                runCatching { child.recycle() }
            }
        }
        return out
    }

    /**
     * Prefers the inner snapshot/thumbnail preview Rect inside a matched TaskView so the
     * pitch-black "Privacy" card aligns tightly to the rounded app preview card.
     */
    private fun findBestSnapshotRect(
        cardNode: AccessibilityNodeInfo,
        fallbackRect: Rect,
        screenW: Int,
        screenH: Int
    ): Rect {
        val ownRes = cardNode.viewIdResourceName.orEmpty().lowercase()
        if (SNAPSHOT_ID_TOKENS.any { ownRes.contains(it) }) {
            return Rect(fallbackRect)
        }

        val minSnapH = (screenH * 0.20f).toInt()
        val minSnapW = (18f * resources.displayMetrics.density).toInt()
        val count = cardNode.childCount.coerceAtMost(12)
        for (i in 0 until count) {
            val child = cardNode.getChild(i) ?: continue
            try {
                val cRes = child.viewIdResourceName.orEmpty().lowercase()
                val cCls = child.className?.toString().orEmpty().lowercase()
                if (SNAPSHOT_ID_TOKENS.any { cRes.contains(it) } || cCls.contains("thumbnail")) {
                    val rect = Rect()
                    child.getBoundsInScreen(rect)
                    val visW = rect.right.coerceIn(0, screenW) - rect.left.coerceIn(0, screenW)
                    val visH = rect.bottom.coerceIn(0, screenH) - rect.top.coerceIn(0, screenH)
                    if (visH >= minSnapH && visW >= minSnapW) {
                        return rect
                    }
                }
            } finally {
                @Suppress("DEPRECATION")
                runCatching { child.recycle() }
            }
        }
        return Rect(fallbackRect)
    }

    private fun matchesLockedLabel(rawCandidate: String, lockedLabels: Set<String>): Boolean {
        val normalized = normalizeLabelText(rawCandidate)
        if (normalized.isEmpty()) return false
        val padded = " $normalized "
        for (label in lockedLabels) {
            if (label.isEmpty()) continue
            if (normalized == label ||
                normalized.startsWith("$label ") ||
                normalized.endsWith(" $label") ||
                (label.length >= 3 && padded.contains(" $label "))
            ) {
                return true
            }
        }
        return false
    }

    private fun normalizeLabelText(raw: String): String {
        val sb = StringBuilder(raw.length)
        var lastWasSpace = true
        for (ch in raw.lowercase()) {
            if (ch.isLetterOrDigit()) {
                sb.append(ch)
                lastWasSpace = false
            } else if (!lastWasSpace) {
                sb.append(' ')
                lastWasSpace = true
            }
        }
        return sb.toString().trim()
    }

    private fun deduplicateAndClipRects(
        rects: List<Rect>,
        screenW: Int,
        screenH: Int,
        closeAllTopPx: Int?
    ): List<Rect> {
        if (rects.isEmpty()) return emptyList()
        val density = resources.displayMetrics.density
        val gapPx = (8f * density).toInt()
        val maxBottom = if (closeAllTopPx != null && closeAllTopPx > (screenH * 0.45f).toInt()) {
            (closeAllTopPx - gapPx).coerceAtMost(screenH)
        } else {
            (screenH * 0.80f).toInt()
        }
        val padPx = (2f * density).toInt()
        val minKeepW = (18f * density).toInt()
        val minKeepH = (100f * density).toInt()

        val clipped = rects.mapNotNull { r ->
            val l = (r.left - padPx).coerceIn(0, screenW)
            val t = (r.top - padPx).coerceIn(0, maxBottom)
            val ri = (r.right + padPx).coerceIn(0, screenW)
            val b = (r.bottom + padPx).coerceIn(0, maxBottom)
            if (ri - l >= minKeepW && b - t >= minKeepH) Rect(l, t, ri, b) else null
        }

        // Prefer tighter inner snapshot rects when two rects heavily overlap
        val sorted = clipped.sortedBy { it.width().toLong() * it.height().toLong() }
        val kept = mutableListOf<Rect>()
        for (candidate in sorted) {
            val overlapsExisting = kept.any { existing ->
                val inter = Rect(candidate)
                if (!inter.intersect(existing)) {
                    false
                } else {
                    val interArea = inter.width().toLong() * inter.height().toLong()
                    val minArea = minOf(
                        candidate.width().toLong() * candidate.height().toLong(),
                        existing.width().toLong() * existing.height().toLong()
                    ).coerceAtLeast(1L)
                    (interArea * 100L / minArea) >= 50L
                }
            }
            if (!overlapsExisting) {
                kept.add(candidate)
            }
        }
        return kept
    }

    private fun computeFullRecentsShieldRect(closeAllTopPx: Int?): Rect {
        val (screenW, screenH) = resolveScreenSizePx()
        val density = resources.displayMetrics.density
        val sideMarginPx = (14f * density).toInt()
        val topPx = (44f * density).toInt().coerceAtMost((screenH * 0.12f).toInt())
        val gapPx = (12f * density).toInt()
        val bottomPx = if (closeAllTopPx != null && closeAllTopPx > (screenH * 0.45f).toInt()) {
            (closeAllTopPx - gapPx).coerceAtMost((screenH * 0.80f).toInt())
        } else {
            (screenH * 0.77f).toInt()
        }
        return Rect(sideMarginPx, topPx, (screenW - sideMarginPx).coerceAtLeast(sideMarginPx + 100), bottomPx)
    }

    private fun buildLockedLabelSet(app: AegisLockApplication, packages: Set<String>): Set<String> {
        val scanner = app.installedAppsScanner
        val set = LinkedHashSet<String>()
        for (pkg in packages) {
            scanner.getAllLabelsForPackageSync(pkg).forEach { rawLabel ->
                val normalized = normalizeLabelText(rawLabel)
                if (normalized.length >= 2) {
                    set.add(normalized)
                }
            }
        }
        return set
    }

    private fun resolveScreenSizePx(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            b.width().coerceAtLeast(360) to b.height().coerceAtLeast(640)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay?.getRealMetrics(metrics)
            metrics.widthPixels.coerceAtLeast(360) to metrics.heightPixels.coerceAtLeast(640)
        }
    }

    private fun resolveLauncherPackages(): Set<String> {
        val result = KNOWN_LAUNCHER_PACKAGES.toMutableSet()
        runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            resolved?.activityInfo?.packageName?.let { pkg ->
                if (pkg != SYSTEM_UI_PACKAGE) {
                    result.add(pkg)
                }
            }
        }
        return result
    }

    override fun onInterrupt() {
        stopRecentsSession()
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
        stopRecentsSession()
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
