package com.example.security

import android.util.Base64
import com.example.data.repository.SecurityPreferencesRepository
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.ceil

sealed class PinVerifyResult {
    data object Success : PinVerifyResult()
    data class Invalid(val attemptsRemaining: Int) : PinVerifyResult()
    data class LockedOut(val remainingSeconds: Long) : PinVerifyResult()
}

class PinSecurityManager(
    private val prefsRepo: SecurityPreferencesRepository
) {
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 6
        const val MAX_FAILED_ATTEMPTS = 5
        const val COOLDOWN_DURATION_MS = 30_000L
        // Fast mobile-tuned PBKDF2 cost (~10-20ms on Android) paired with 5-attempt lockout
        const val FAST_PBKDF2_ITERATIONS = 10_000
        private const val KEY_LENGTH_BITS = 256
        private const val SALT_BYTES = 16
    }

    fun isValidPinFormat(pin: String): Boolean {
        return pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all { it.isDigit() }
    }

    suspend fun saveNewPin(pin: String) {
        require(isValidPinFormat(pin)) { "PIN must be 4 to 6 digits." }
        val (hashB64, saltB64) = withContext(Dispatchers.Default) {
            val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
            val hash = deriveKey(pin, salt, FAST_PBKDF2_ITERATIONS)
            Base64.encodeToString(hash, Base64.NO_WRAP) to Base64.encodeToString(salt, Base64.NO_WRAP)
        }
        prefsRepo.savePinCredential(
            hashBase64 = hashB64,
            saltBase64 = saltB64,
            pinLength = pin.length,
            iterations = FAST_PBKDF2_ITERATIONS
        )
    }

    suspend fun verifyPin(pin: String, nowMs: Long = System.currentTimeMillis()): PinVerifyResult {
        val currentSettings = prefsRepo.settings.first()
        if (currentSettings.lockoutUntilEpochMs > nowMs) {
            val remainingSec = ceil((currentSettings.lockoutUntilEpochMs - nowMs) / 1000.0).toLong()
            return PinVerifyResult.LockedOut(remainingSec.coerceAtLeast(1L))
        }

        val stored = prefsRepo.getStoredPinCredential()
            ?: return PinVerifyResult.Invalid(MAX_FAILED_ATTEMPTS)

        val matched = withContext(Dispatchers.Default) {
            val salt = Base64.decode(stored.saltBase64, Base64.NO_WRAP)
            val expectedHash = Base64.decode(stored.hashBase64, Base64.NO_WRAP)
            val candidateHash = deriveKey(pin, salt, stored.iterations)
            MessageDigest.isEqual(expectedHash, candidateHash)
        }

        return if (matched) {
            // Reset failed attempts & upgrade legacy slow iteration counts asynchronously
            // so the lock screen dismisses immediately without waiting for disk I/O.
            backgroundScope.launch {
                if (currentSettings.failedAttempts > 0 || currentSettings.lockoutUntilEpochMs > 0L) {
                    prefsRepo.resetFailedAttempts()
                }
                if (stored.iterations != FAST_PBKDF2_ITERATIONS) {
                    saveNewPin(pin)
                }
            }
            PinVerifyResult.Success
        } else {
            val newFailures = currentSettings.failedAttempts + 1
            if (newFailures >= MAX_FAILED_ATTEMPTS) {
                val lockoutUntil = nowMs + COOLDOWN_DURATION_MS
                prefsRepo.recordFailedAttempt(0, lockoutUntil)
                PinVerifyResult.LockedOut(COOLDOWN_DURATION_MS / 1000L)
            } else {
                prefsRepo.recordFailedAttempt(newFailures, 0L)
                PinVerifyResult.Invalid(MAX_FAILED_ATTEMPTS - newFailures)
            }
        }
    }

    /**
     * Checks a PIN candidate against the stored PBKDF2 hash without mutating failure counters,
     * used by the working Calculator stealth screen so normal calculator numbers never trigger lockouts.
     */
    suspend fun verifyPinSilently(pin: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isValidPinFormat(pin)) return false
        val currentSettings = prefsRepo.settings.first()
        if (currentSettings.lockoutUntilEpochMs > nowMs) return false
        val stored = prefsRepo.getStoredPinCredential() ?: return false
        return withContext(Dispatchers.Default) {
            val salt = Base64.decode(stored.saltBase64, Base64.NO_WRAP)
            val expectedHash = Base64.decode(stored.hashBase64, Base64.NO_WRAP)
            val candidateHash = deriveKey(pin, salt, stored.iterations)
            MessageDigest.isEqual(expectedHash, candidateHash)
        }
    }

    private fun deriveKey(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }
}
