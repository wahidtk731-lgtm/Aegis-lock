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
    val pinLength: Int
)

class SecurityPreferencesRepository(private val context: Context) {

    private object Keys {
        val PIN_HASH = stringPreferencesKey("pin_hash")
        val PIN_SALT = stringPreferencesKey("pin_salt")
        val PIN_LENGTH = intPreferencesKey("pin_length")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        val PROTECTION_ENABLED = booleanPreferencesKey("protection_enabled")
        val RELOCK_MODE = stringPreferencesKey("relock_mode")
        val RELOCK_TIMER_MINUTES = intPreferencesKey("relock_timer_minutes")
        val FAILED_ATTEMPTS = intPreferencesKey("failed_attempts")
        val LOCKOUT_UNTIL_MS = longPreferencesKey("lockout_until_ms")
        val STARTER_PROFILES_SEEDED = booleanPreferencesKey("starter_profiles_seeded")
    }

    val settings: Flow<SecuritySettings> = context.aegisSecurityDataStore.data.map { prefs ->
        val hash = prefs[Keys.PIN_HASH]
        val salt = prefs[Keys.PIN_SALT]
        SecuritySettings(
            hasPin = !hash.isNullOrBlank() && !salt.isNullOrBlank(),
            pinLength = prefs[Keys.PIN_LENGTH] ?: 4,
            biometricEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: false,
            protectionEnabled = prefs[Keys.PROTECTION_ENABLED] ?: false,
            relockMode = RelockMode.fromKey(prefs[Keys.RELOCK_MODE]),
            relockTimerMinutes = prefs[Keys.RELOCK_TIMER_MINUTES] ?: 5,
            failedAttempts = prefs[Keys.FAILED_ATTEMPTS] ?: 0,
            lockoutUntilEpochMs = prefs[Keys.LOCKOUT_UNTIL_MS] ?: 0L,
            starterProfilesSeeded = prefs[Keys.STARTER_PROFILES_SEEDED] ?: false
        )
    }

    suspend fun getStoredPinCredential(): StoredPinCredential? {
        val prefs = context.aegisSecurityDataStore.data.first()
        val hash = prefs[Keys.PIN_HASH] ?: return null
        val salt = prefs[Keys.PIN_SALT] ?: return null
        val len = prefs[Keys.PIN_LENGTH] ?: 4
        if (hash.isBlank() || salt.isBlank()) return null
        return StoredPinCredential(hashBase64 = hash, saltBase64 = salt, pinLength = len)
    }

    suspend fun savePinCredential(hashBase64: String, saltBase64: String, pinLength: Int) {
        context.aegisSecurityDataStore.edit { prefs ->
            prefs[Keys.PIN_HASH] = hashBase64
            prefs[Keys.PIN_SALT] = saltBase64
            prefs[Keys.PIN_LENGTH] = pinLength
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

    suspend fun setRelockMode(mode: RelockMode) {
        context.aegisSecurityDataStore.edit { prefs ->
            prefs[Keys.RELOCK_MODE] = mode.storageKey
        }
    }

    suspend fun setRelockTimerMinutes(minutes: Int) {
        context.aegisSecurityDataStore.edit { prefs ->
            prefs[Keys.RELOCK_TIMER_MINUTES] = minutes.coerceIn(1, 60)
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
            prefs[Keys.FAILED_ATTEMPTS] = 0
            prefs[Keys.LOCKOUT_UNTIL_MS] = 0L
        }
    }

    suspend fun markStarterProfilesSeeded() {
        context.aegisSecurityDataStore.edit { prefs ->
            prefs[Keys.STARTER_PROFILES_SEEDED] = true
        }
    }
}
