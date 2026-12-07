package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.SecurityPreferencesRepository
import com.example.security.PinSecurityManager
import com.example.security.PinVerifyResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Aegis Lock", appName)
    }

    @Test
    fun `pin security hashes verifies and enforces cooldown`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurityPreferencesRepository(context)
        val manager = PinSecurityManager(prefs)

        manager.saveNewPin("4829")
        assertTrue(manager.verifyPin("4829", nowMs = 1_000L) is PinVerifyResult.Success)

        val invalid = manager.verifyPin("0000", nowMs = 2_000L)
        assertTrue(invalid is PinVerifyResult.Invalid)
        assertEquals(4, (invalid as PinVerifyResult.Invalid).attemptsRemaining)

        // Trigger remaining 4 failed attempts to engage brute-force cooldown
        manager.verifyPin("0001", nowMs = 3_000L)
        manager.verifyPin("0002", nowMs = 4_000L)
        manager.verifyPin("0003", nowMs = 5_000L)
        val lockedOut = manager.verifyPin("0004", nowMs = 6_000L)
        assertTrue(lockedOut is PinVerifyResult.LockedOut)

        // Even correct PIN is blocked during cooldown
        val duringCooldown = manager.verifyPin("4829", nowMs = 10_000L)
        assertTrue(duringCooldown is PinVerifyResult.LockedOut)

        // Succeeds again after 30s cooldown expires
        val afterCooldown = manager.verifyPin("4829", nowMs = 40_000L)
        assertTrue(afterCooldown is PinVerifyResult.Success)
    }
}
