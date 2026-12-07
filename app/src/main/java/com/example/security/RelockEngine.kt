package com.example.security

import com.example.data.model.RelockMode
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Manages active unlock sessions across Immediate, Screen Off, and Timed Grace Period modes.
 */
class RelockEngine {
    private val unlockedAtMs = ConcurrentHashMap<String, Long>()
    @Volatile
    private var lastForegroundPackage: String? = null

    private val _unlockedSessionCount = MutableStateFlow(0)
    val unlockedSessionCount: StateFlow<Int> = _unlockedSessionCount.asStateFlow()

    fun onForegroundAppChanged(
        newPackage: String,
        selfPackage: String,
        mode: RelockMode
    ) {
        if (newPackage == selfPackage) return
        val previous = lastForegroundPackage
        if (previous != null && previous != newPackage) {
            if (mode == RelockMode.IMMEDIATE) {
                unlockedAtMs.remove(previous)
                publishCount()
            }
        }
        lastForegroundPackage = newPackage
    }

    fun shouldPromptLock(
        packageName: String,
        effectiveLockedPackages: Set<String>,
        mode: RelockMode,
        timerMinutes: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (packageName !in effectiveLockedPackages) return false

        val unlockedTimestamp = unlockedAtMs[packageName] ?: return true

        return when (mode) {
            RelockMode.IMMEDIATE -> false
            RelockMode.SCREEN_OFF -> false
            RelockMode.TIMER -> {
                val graceMs = timerMinutes.coerceAtLeast(1) * 60_000L
                val expired = (nowMs - unlockedTimestamp) >= graceMs
                if (expired) {
                    unlockedAtMs.remove(packageName)
                    publishCount()
                }
                expired
            }
        }
    }

    fun markUnlocked(packageName: String, nowMs: Long = System.currentTimeMillis()) {
        unlockedAtMs[packageName] = nowMs
        lastForegroundPackage = packageName
        publishCount()
    }

    fun onScreenOff(mode: RelockMode) {
        if (mode == RelockMode.SCREEN_OFF || mode == RelockMode.IMMEDIATE) {
            unlockedAtMs.clear()
            lastForegroundPackage = null
            publishCount()
        }
    }

    fun lockAllNow() {
        unlockedAtMs.clear()
        lastForegroundPackage = null
        publishCount()
    }

    private fun publishCount() {
        _unlockedSessionCount.value = unlockedAtMs.size
    }
}
