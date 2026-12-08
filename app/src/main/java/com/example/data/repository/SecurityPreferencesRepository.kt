package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.RelockMode
import com.example.data.model.SecuritySettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.aegisSecurityDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "aegis_security_prefs"
)

data class StoredPinCredential(
    val hashBase64: String,
    val saltBase64: String,
    val pinLength: Int,
    val iterations: Int
)

class SecurityPreferencesRepository(private val context: Context) {

    private object Keys {
        val PIN_HASH = stringPreferencesKey("pin_hash")
        val PIN_SALT = stringPreferencesKey("pin_salt")
        val PIN_LENGTH = intPreferencesKey("pin_length")
        val PIN_ITERATIONS = intPreferencesKey("pin_iterations")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        val PROTECTION_ENABLED = booleanPreferencesKey("protection_enabled")
        val FAILED_ATTEMPTS = intPreferencesKey("failed_attempts")
        val LOCKOUT_UNTIL_MS = longPreferencesKey("lockout_until_ms")
    }

    @Volatile
    private var cachedCredential: StoredPinCredential? = null

    val settings: Flow<SecuritySettings> = context.aegisSecurityDataStore.data.map { prefs ->
        val hash = prefs[Keys.PIN_HASH]
        val salt = prefs[Keys.PIN_SALT]
        val len = prefs[Keys.PIN_LENGTH] ?: 4
        val iterations = prefs[Keys.PIN_ITERATIONS] ?: 100_000
        if (!hash.isNullOrBlank() && !salt.isNullOrBlank()) {
            cachedCredential = StoredPinCredential(hash, salt, len, iterations)
        } else {
            cachedCredential = null
        }
        SecuritySettings(
            hasPin = !hash.isNullOrBlank() && !salt.isNullOrBlank(),
            pinLength = len,
            biometricEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: false,
            protectionEnabled = prefs[Keys.PROTECTION_ENABLED] ?: false,
            relockMode = RelockMode.IMMEDIATE,
            relockTimerMinutes = 5,
            failedAttempts = prefs[Keys.FAILED_ATTEMPTS] ?: 0,
            lockoutUntilEpochMs = prefs[Keys.LOCKOUT_UNTIL_MS] ?: 0L
        )
    }

    suspend fun getStoredPinCredential(): StoredPinCredential? {
        cachedCredential?.let { return it }
        val prefs = context.aegisSecurityDataStore.data.first()
        val hash = prefs[Keys.PIN_HASH] ?: return null
        val salt = prefs[Keys.PIN_SALT] ?: return null
        if (hash.isBlank() || salt.isBlank()) return null
        val cred = StoredPinCredential(
            hashBase64 = hash,
            saltBase64 = salt,
            pinLength = prefs[Keys.PIN_LENGTH] ?: 4,
            iterations = prefs[Keys.PIN_ITERATIONS] ?: 100_000
        )
        cachedCredential = cred
        return cred
    }

    suspend fun savePinCredential(
        hashBase64: String,
        saltBase64: String,
        pinLength: Int,
        iterations: Int
    ) {
        cachedCredential = StoredPinCredential(hashBase64, saltBase64, pinLength, iterations)
        context.aegisSecurityDataStore.edit { prefs ->
            prefs[Keys.PIN_HASH] = hashBase64
            prefs[Keys.PIN_SALT] = saltBase64
            prefs[Keys.PIN_LENGTH] = pinLength
            prefs[Keys.PIN_ITERATIONS] = iterations
            prefs[Keys.FAILED_ATTEMPTS] = 0
            prefs[Keys.LOCKOUT_UNTIL_MS] = 0L
        }
    }

    suspend fun setBiometricEnabled(enabled: Boolean) {
        context.aegisSecurityDataStore.edit { prefs ->
            prefs[Keys.BIOMETRIC_ENABLED] = enabled
        }
    }

    suspend fun setProtectionEnabled(enabled: Boolean) {
        context.aegisSecurityDataStore.edit { prefs ->
            prefs[Keys.PROTECTION_ENABLED] = enabled
        }
    }

    suspend fun recordFailedAttempt(newCount: Int, lockoutUntilMs: Long) {
        context.aegisSecurityDataStore.edit { prefs ->
            prefs[Keys.FAILED_ATTEMPTS] = newCount
            prefs[Keys.LOCKOUT_UNTIL_MS] = lockoutUntilMs
        }
    }

    suspend fun resetFailedAttempts() {
        context.aegisSecurityDataStore.edit { prefs ->
            if ((prefs[Keys.FAILED_ATTEMPTS] ?: 0) != 0 || (prefs[Keys.LOCKOUT_UNTIL_MS] ?: 0L) != 0L) {
                prefs[Keys.FAILED_ATTEMPTS] = 0
                prefs[Keys.LOCKOUT_UNTIL_MS] = 0L
            }
        }
    }
}
