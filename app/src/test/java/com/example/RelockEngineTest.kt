package com.example

import com.example.data.model.RelockMode
import com.example.security.RelockEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelockEngineTest {

    @Test
    fun immediateMode_relocksWhenLeavingApp() {
        val engine = RelockEngine()
        val locked = setOf("com.android.settings", "com.example.chat")

        assertTrue(engine.shouldPromptLock("com.android.settings", locked, RelockMode.IMMEDIATE, 5, 1_000L))

        engine.markUnlocked("com.android.settings", 1_000L)
        assertFalse(engine.shouldPromptLock("com.android.settings", locked, RelockMode.IMMEDIATE, 5, 2_000L))

        // User switches away to another app -> immediately revokes unlocked session
        engine.onForegroundAppChanged("com.other.app", "com.example", RelockMode.IMMEDIATE)
        assertTrue(engine.shouldPromptLock("com.android.settings", locked, RelockMode.IMMEDIATE, 5, 3_000L))
    }

    @Test
    fun screenOffMode_staysUnlockedUntilScreenTurnsOff() {
        val engine = RelockEngine()
        val locked = setOf("com.android.settings")

        engine.markUnlocked("com.android.settings", 1_000L)
        engine.onForegroundAppChanged("com.other.app", "com.example", RelockMode.SCREEN_OFF)
        assertFalse(engine.shouldPromptLock("com.android.settings", locked, RelockMode.SCREEN_OFF, 5, 50_000L))

        engine.onScreenOff(RelockMode.SCREEN_OFF)
        assertTrue(engine.shouldPromptLock("com.android.settings", locked, RelockMode.SCREEN_OFF, 5, 51_000L))
    }

    @Test
    fun timerMode_relocksAfterGracePeriodExpires() {
        val engine = RelockEngine()
        val locked = setOf("com.android.settings")

        engine.markUnlocked("com.android.settings", 10_000L)
        // 4 minutes later -> still within 5-minute grace window
        assertFalse(engine.shouldPromptLock("com.android.settings", locked, RelockMode.TIMER, 5, 10_000L + 240_000L))
        // 5 minutes later -> expired, must prompt lock
        assertTrue(engine.shouldPromptLock("com.android.settings", locked, RelockMode.TIMER, 5, 10_000L + 300_000L))
    }

    @Test
    fun lockAllNow_revokesAllUnlockedSessionsImmediately() {
        val engine = RelockEngine()
        val locked = setOf("com.android.settings", "com.android.vending")

        engine.markUnlocked("com.android.settings", 1_000L)
        engine.markUnlocked("com.android.vending", 1_000L)
        engine.lockAllNow()

        assertTrue(engine.shouldPromptLock("com.android.settings", locked, RelockMode.SCREEN_OFF, 5, 2_000L))
        assertTrue(engine.shouldPromptLock("com.android.vending", locked, RelockMode.TIMER, 15, 2_000L))
    }
}
