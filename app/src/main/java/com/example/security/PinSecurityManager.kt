package com.example.security

import android.util.Base64
import com.example.data.repository.SecurityPreferencesRepository
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.flow.first
import kotlin.math.ceil

sealed class PinVerifyResult {
    data object Success : PinVerifyResult()
    data class Invalid(val attemptsRemaining: Int) : PinVerifyResult()
    data class LockedOut(val remainingSeconds: Long) : PinVerifyResult()
}

class PinSecurityManager(
    private val prefsRepo: SecurityPreferencesRepository
) {
    companion object {
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 6
        const val MAX_FAILED_ATTEMPTS = 5
        const val COOLDOWN_DURATION_MS = 30_000L
        private const val PBKDF2_ITERATIONS = 100_000
        private const val KEY_LENGTH_BITS = 256
        private const val SALT_BYTES = 16
    }

    fun isValidPinFormat(pin: String): Boolean {
        return pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all { it.isDigit() }
    }

    suspend fun saveNewPin(pin: String) {
        require(isValidPinFormat(pin)) { "PIN must be 4 to 6 digits." }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val hash = deriveKey(pin, salt)
        prefsRepo.savePinCredential(
            hashBase64 = Base64.encodeToString(hash, Base64.NO_WRAP),
            saltBase64 = Base64.encodeToString(salt, Base64.NO_WRAP),
            pinLength = pin.length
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

        val salt = Base64.decode(stored.saltBase64, Base64.NO_WRAP)
        val expectedHash = Base64.decode(stored.hashBase64, Base64.NO_WRAP)
        val candidateHash = deriveKey(pin, salt)

        return if (MessageDigest.isEqual(expectedHash, candidateHash)) {
            prefsRepo.resetFailedAttempts()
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

    fun hashForTesting(pin: String, salt: ByteArray): ByteArray = deriveKey(pin, salt)

    private fun deriveKey(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }
}
