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
 * Zero-notification, zero-polling, event-driven app lock & per-card Recents privacy guard.
 *  1) Attaches a 100% opaque lock overlay directly over locked apps.
 *  2) Detects Samsung One UI & Android Recents ("Close all") strictly on the Home Launcher /
 *     SystemUI hierarchy, finds the exact on-screen preview card bounds of LOCKED apps only
 *     (leaving unlocked apps untouched), and masks them with pitch-black "Privacy" cards whose
 *     touches pass through so tapping any locked card opens it straight into the lock screen.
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

        private val TASK_CARD_ID_TOKENS = listOf(
            "task_view",
            "recent_task",
            "task_item",
            "task_card",
            "recents_task"
        )

        private val SNAPSHOT_ID_TOKENS = listOf(
            "snapshot",
            "thumbnail",
            "task_thumbnail",
            "task_view_thumbnail",
            "preview"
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

        private const val CONTENT_PROBE_THROTTLE_MS = 28L
        private const val RECENTS_DISMISS_GRACE_MS = 240L
        private const val MAX_TREE_NODES_INSPECTED = 140
        private const val MAX_TREE_DEPTH = 7
    }

    private data class RecentsProbeResult(
        val isRecentsVisible: Boolean,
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
    private var launcherAndSystemPackages: Set<String> = KNOWN_LAUNCHER_PACKAGES

    @Volatile
    private var lastContentProbeMs: Long = 0L

    @Volatile
    private var lastRecentsConfirmedMs: Long = 0L

    @Volatile
    private var lastNonLauncherPackage: String? = null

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
        recentsCoverController = RecentsPrivacyOverlayController(serviceContext = this)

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

        // Fast-path: NEVER inspect content/scroll events for user or system apps (Launcher/SystemUI only)
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED
        ) {
            if (pkg !in launcherAndSystemPackages || lockedPackages.isEmpty()) return
            val now = SystemClock.elapsedRealtime()
            if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                now - lastContentProbeMs < CONTENT_PROBE_THROTTLE_MS
            ) {
                return
            }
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

            if (pkg == "com.android.systemui" || type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
                return
            }
        }

        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || pkg.isEmpty()) return

        // User switched into a real non-launcher app -> immediately dismiss any Recents card masks
        if (pkg !in launcherAndSystemPackages) {
            lastNonLauncherPackage = pkg
            if (recentsCoverController?.isShowing == true) {
                lastRecentsConfirmedMs = 0L
                mainHandler.post { recentsCoverController?.dismissCover() }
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
     * Checks strictly Launcher / SystemUI windows for Recents ("Close all") and extracts
     * exact screen bounds of locked app cards ONLY.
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

            val masksToShow = when {
                probe.lockedCardRects.isNotEmpty() -> probe.lockedCardRects
                // Only if OEM hides ALL card labels AND the user just came from a locked app:
                // cover just the center Recents card area (never unlocked cards when labels exist).
                !probe.sawAnyLabeledCard && lastNonLauncherPackage in lockedPackages ->
                    listOf(computeFallbackCenterCardRect(probe.closeAllTopPx))
                else -> emptyList()
            }

            mainHandler.post {
                overlayController?.dismissOverlay()
                recentsCoverController?.updateMasks(masksToShow)
            }
            return true
        }

        if (recentsCoverController?.isShowing == true) {
            val elapsed = now - lastRecentsConfirmedMs
            if (elapsed >= RECENTS_DISMISS_GRACE_MS) {
                lastRecentsConfirmedMs = 0L
                mainHandler.post { recentsCoverController?.dismissCover() }
            } else {
                return true
            }
        }
        return false
    }

    private fun probeRecentsState(event: AccessibilityEvent): RecentsProbeResult {
        val className = event.className?.toString().orEmpty().lowercase()
        val eventMetaText = buildString {
            event.contentDescription?.let { append(it).append(' ') }
            event.text?.forEach { append(it).append(' ') }
        }.lowercase()

        var detected = RECENTS_CLASS_KEYWORDS.any { className.contains(it) } ||
            RECENTS_TEXT_KEYWORDS.any { eventMetaText.contains(it) }
        var closeAllTopPx: Int? = null
        var sawAnyLabeledCard = false
        val matchedRects = mutableListOf<Rect>()

        // Strictly collect interactive window roots belonging ONLY to Launcher / SystemUI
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

        val (screenW, screenH) = resolveScreenSizePx()

        try {
            for (root in candidateRoots) {
                val rootProbe = inspectLauncherRootForRecents(root, screenW, screenH)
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

    private fun inspectLauncherRootForRecents(
        root: AccessibilityNodeInfo,
        screenW: Int,
        screenH: Int
    ): RecentsProbeResult {
        var foundRecents = false
        var closeAllTopPx: Int? = null
        var sawAnyLabeledCard = false
        val lockedRects = mutableListOf<Rect>()
        val labels = lockedAppLabels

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

        // B. Text lookup for "Close all" / "Clear all"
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

        // C. Bounded BFS on Launcher/SystemUI nodes to confirm Recents and locate ONLY locked app cards
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        var visited = 0
        val rootChildren = root.childCount.coerceAtMost(24)
        for (i in 0 until rootChildren) {
            root.getChild(i)?.let { queue.add(it to 1) }
        }

        while (queue.isNotEmpty() && visited < MAX_TREE_NODES_INSPECTED) {
            val (node, depth) = queue.removeFirst()
            visited++
            var matchedCardHere = false
            try {
                if (node.isVisibleToUser) {
                    val resId = node.viewIdResourceName.orEmpty().lowercase()
                    val desc = node.contentDescription?.toString().orEmpty()
                    val txt = node.text?.toString().orEmpty()
                    val lowerDesc = desc.lowercase()
                    val lowerTxt = txt.lowercase()

                    if (resId.isNotEmpty() && RECENTS_VIEW_ID_TOKENS.any { resId.contains(it) }) {
                        foundRecents = true
                        if (closeAllTopPx == null && CLOSE_ALL_VIEW_ID_TOKENS.any { resId.contains(it) }) {
                            val rect = Rect()
                            node.getBoundsInScreen(rect)
                            if (rect.top > 0) closeAllTopPx = rect.top
                        }
                    }

                    if (!foundRecents && RECENTS_TEXT_KEYWORDS.any {
                            lowerDesc.contains(it) || lowerTxt.contains(it)
                        }
                    ) {
                        foundRecents = true
                        if (closeAllTopPx == null && (lowerTxt == "close all" || lowerTxt == "clear all")) {
                            val rect = Rect()
                            node.getBoundsInScreen(rect)
                            if (rect.top > 0) closeAllTopPx = rect.top
                        }
                    }

                    // Check if this node is a Recents task preview card
                    val bounds = Rect()
                    node.getBoundsInScreen(bounds)
                    val isCardSized = bounds.height() >= (screenH * 0.28f).toInt() &&
                        bounds.height() <= (screenH * 0.80f).toInt() &&
                        bounds.width() >= (screenW * 0.14f).toInt() &&
                        bounds.width() <= (screenW * 0.96f).toInt() &&
                        bounds.bottom > (screenH * 0.25f).toInt()

                    val isTaskCardNode = isCardSized && (
                        TASK_CARD_ID_TOKENS.any { resId.contains(it) } ||
                            SNAPSHOT_ID_TOKENS.any { resId.contains(it) } ||
                            (foundRecents && (desc.isNotBlank() || txt.isNotBlank()))
                        )

                    if (isTaskCardNode) {
                        val candidateLabels = collectCardLabelCandidates(node, desc, txt)
                        if (candidateLabels.isNotEmpty()) {
                            sawAnyLabeledCard = true
                            val isLockedCard = candidateLabels.any { matchesLockedLabel(it, labels) }
                            if (isLockedCard) {
                                val exactCardRect = findBestSnapshotRect(node, bounds, screenH)
                                lockedRects.add(exactCardRect)
                                matchedCardHere = true
                            }
                        }
                    }
                }

                if (!matchedCardHere && depth < MAX_TREE_DEPTH) {
                    val count = node.childCount.coerceAtMost(14)
                    for (i in 0 until count) {
                        node.getChild(i)?.let { queue.add(it to (depth + 1)) }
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
            lockedCardRects = lockedRects,
            sawAnyLabeledCard = sawAnyLabeledCard,
            closeAllTopPx = closeAllTopPx
        )
    }

    /**
     * Collects label candidates from a Recents card node and its immediate header/icon children
     * without descending deeply.
     */
    private fun collectCardLabelCandidates(
        cardNode: AccessibilityNodeInfo,
        ownDesc: String,
        ownText: String
    ): List<String> {
        val out = mutableListOf<String>()
        if (ownDesc.isNotBlank()) out.add(ownDesc)
        if (ownText.isNotBlank()) out.add(ownText)

        val count = cardNode.childCount.coerceAtMost(8)
        for (i in 0 until count) {
            val child = cardNode.getChild(i) ?: continue
            try {
                val cDesc = child.contentDescription?.toString().orEmpty()
                val cTxt = child.text?.toString().orEmpty()
                if (cDesc.isNotBlank()) out.add(cDesc)
                if (cTxt.isNotBlank()) out.add(cTxt)

                // One more shallow level for header rows wrapping icon + title
                val subCount = child.childCount.coerceAtMost(4)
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
     * pitch-black "Privacy" card matches the rounded preview rectangle cleanly.
     */
    private fun findBestSnapshotRect(
        cardNode: AccessibilityNodeInfo,
        fallbackRect: Rect,
        screenH: Int
    ): Rect {
        val ownRes = cardNode.viewIdResourceName.orEmpty().lowercase()
        if (SNAPSHOT_ID_TOKENS.any { ownRes.contains(it) }) {
            return Rect(fallbackRect)
        }

        val minSnapH = (screenH * 0.22f).toInt()
        val count = cardNode.childCount.coerceAtMost(10)
        for (i in 0 until count) {
            val child = cardNode.getChild(i) ?: continue
            try {
                val cRes = child.viewIdResourceName.orEmpty().lowercase()
                if (child.isVisibleToUser && SNAPSHOT_ID_TOKENS.any { cRes.contains(it) }) {
                    val rect = Rect()
                    child.getBoundsInScreen(rect)
                    if (rect.height() >= minSnapH && rect.width() > 40) {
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
        val candidate = rawCandidate.trim().lowercase()
        if (candidate.isEmpty()) return false
        for (label in lockedLabels) {
            if (label.isEmpty()) continue
            if (candidate == label ||
                candidate.startsWith("$label,") ||
                candidate.startsWith("$label ") ||
                candidate.endsWith(" $label") ||
                candidate.contains(" $label,") ||
                candidate.contains(", $label")
            ) {
                return true
            }
        }
        return false
    }

    private fun deduplicateAndClipRects(
        rects: List<Rect>,
        screenW: Int,
        screenH: Int,
        closeAllTopPx: Int?
    ): List<Rect> {
        if (rects.isEmpty()) return emptyList()
        val gapPx = (8f * resources.displayMetrics.density).toInt()
        val maxBottom = if (closeAllTopPx != null && closeAllTopPx > (screenH * 0.45f).toInt()) {
            (closeAllTopPx - gapPx).coerceAtMost(screenH)
        } else {
            (screenH * 0.77f).toInt()
        }
        val padPx = (2f * resources.displayMetrics.density).toInt()

        val clipped = rects.mapNotNull { r ->
            val l = (r.left - padPx).coerceIn(0, screenW)
            val t = (r.top - padPx).coerceIn(0, maxBottom)
            val ri = (r.right + padPx).coerceIn(0, screenW)
            val b = (r.bottom + padPx).coerceIn(0, maxBottom)
            if (ri - l >= 36 && b - t >= 120) Rect(l, t, ri, b) else null
        }

        // Prefer tighter inner snapshot rects when two rects heavily overlap
        val sorted = clipped.sortedBy { it.width() * it.height() }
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
                    (interArea * 100L / minArea) >= 55L
                }
            }
            if (!overlapsExisting) {
                kept.add(candidate)
            }
        }
        return kept
    }

    private fun computeFallbackCenterCardRect(closeAllTopPx: Int?): Rect {
        val (screenW, screenH) = resolveScreenSizePx()
        val left = (screenW * 0.16f).toInt()
        val right = (screenW * 0.84f).toInt()
        val top = (screenH * 0.16f).toInt()
        val gapPx = (14f * resources.displayMetrics.density).toInt()
        val bottom = if (closeAllTopPx != null && closeAllTopPx > (screenH * 0.50f).toInt()) {
            (closeAllTopPx - gapPx).coerceAtMost((screenH * 0.76f).toInt())
        } else {
            (screenH * 0.74f).toInt()
        }
        return Rect(left, top, right, bottom)
    }

    private fun buildLockedLabelSet(app: AegisLockApplication, packages: Set<String>): Set<String> {
        val scanner = app.installedAppsScanner
        val set = mutableSetOf<String>()
        for (pkg in packages) {
            val label = scanner.getAppLabelSync(pkg).trim().lowercase()
            if (label.length >= 2) {
                set.add(label)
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
