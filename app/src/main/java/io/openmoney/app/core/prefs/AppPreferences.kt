package io.openmoney.app.core.prefs

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "openmoney_prefs")

enum class ThemeMode {
    SYSTEM, LIGHT, DARK, AMOLED
}

data class UserPreferences(
    val onboardingCompleted: Boolean = false,
    val baseCurrency: String = "USD",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val languageTag: String = "system", // "system", "en", "ar"
    val monthStartDay: Int = 1,
    val privacyMode: Boolean = false,
    val screenSecurityEnabled: Boolean = false,
    val pinHash: String = "",
    val pinSalt: String = "",
    val pinLength: Int = 4,
    val biometricEnabled: Boolean = false,
    val autoBackupTreeUri: String = "",
    val autoBackupRetention: Int = 7,
    val autoBackupEnabled: Boolean = false,
    val defaultAccountId: Long = 0L,
    val pinFailedAttempts: Int = 0,
    val pinLockoutUntilMillis: Long = 0L
) {
    val isPinLockEnabled: Boolean get() = pinHash.isNotEmpty() && pinSalt.isNotEmpty()
    fun isPinLockedOut(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (pinLockoutUntilMillis <= nowMillis) return false
        val remaining = runCatching {
            Math.subtractExact(pinLockoutUntilMillis, nowMillis)
        }.getOrDefault(Long.MAX_VALUE)
        return remaining in 1L..AppPreferences.MAX_LOCKOUT_MILLIS
    }
}

class AppPreferences(private val context: Context) {
    private object Keys {
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val BASE_CURRENCY = stringPreferencesKey("base_currency")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val LANGUAGE_TAG = stringPreferencesKey("language_tag")
        val MONTH_START_DAY = intPreferencesKey("month_start_day")
        val PRIVACY_MODE = booleanPreferencesKey("privacy_mode")
        val SCREEN_SECURITY = booleanPreferencesKey("screen_security")
        val PIN_HASH = stringPreferencesKey("pin_hash")
        val PIN_SALT = stringPreferencesKey("pin_salt")
        val PIN_LENGTH = intPreferencesKey("pin_length")
        val BIOMETRIC_ENABLED = booleanPreferencesKey("biometric_enabled")
        val AUTO_BACKUP_TREE_URI = stringPreferencesKey("auto_backup_tree_uri")
        val AUTO_BACKUP_RETENTION = intPreferencesKey("auto_backup_retention")
        val AUTO_BACKUP_ENABLED = booleanPreferencesKey("auto_backup_enabled")
        val DEFAULT_ACCOUNT_ID = longPreferencesKey("default_account_id")
        val PIN_FAILED_ATTEMPTS = intPreferencesKey("pin_failed_attempts")
        val PIN_LOCKOUT_UNTIL_MILLIS = longPreferencesKey("pin_lockout_until_millis")
    }

    val preferencesFlow: Flow<UserPreferences> = context.dataStore.data.map { prefs: Preferences ->
        UserPreferences(
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            baseCurrency = prefs[Keys.BASE_CURRENCY] ?: "USD",
            themeMode = runCatching {
                ThemeMode.valueOf(prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
            }.getOrDefault(ThemeMode.SYSTEM),
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
            languageTag = prefs[Keys.LANGUAGE_TAG] ?: "system",
            monthStartDay = (prefs[Keys.MONTH_START_DAY] ?: 1).coerceIn(1, 28),
            privacyMode = prefs[Keys.PRIVACY_MODE] ?: false,
            screenSecurityEnabled = prefs[Keys.SCREEN_SECURITY] ?: false,
            pinHash = prefs[Keys.PIN_HASH] ?: "",
            pinSalt = prefs[Keys.PIN_SALT] ?: "",
            pinLength = (prefs[Keys.PIN_LENGTH] ?: 4).coerceIn(4, 6),
            biometricEnabled = prefs[Keys.BIOMETRIC_ENABLED] ?: false,
            autoBackupTreeUri = prefs[Keys.AUTO_BACKUP_TREE_URI] ?: "",
            autoBackupRetention = (prefs[Keys.AUTO_BACKUP_RETENTION] ?: 7).coerceIn(1, 50),
            autoBackupEnabled = prefs[Keys.AUTO_BACKUP_ENABLED] ?: false,
            defaultAccountId = prefs[Keys.DEFAULT_ACCOUNT_ID] ?: 0L,
            pinFailedAttempts = (prefs[Keys.PIN_FAILED_ATTEMPTS] ?: 0).coerceAtLeast(0),
            pinLockoutUntilMillis = (prefs[Keys.PIN_LOCKOUT_UNTIL_MILLIS] ?: 0L).coerceAtLeast(0L)
        )
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.dataStore.edit { it[Keys.ONBOARDING_COMPLETED] = completed }
    }

    suspend fun setBaseCurrency(code: String) {
        context.dataStore.edit { it[Keys.BASE_CURRENCY] = code.uppercase() }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setLanguageTag(tag: String) {
        context.dataStore.edit { it[Keys.LANGUAGE_TAG] = tag }
    }

    suspend fun setMonthStartDay(day: Int) {
        context.dataStore.edit { it[Keys.MONTH_START_DAY] = day.coerceIn(1, 28) }
    }

    suspend fun setPrivacyMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PRIVACY_MODE] = enabled }
    }

    suspend fun togglePrivacyMode() {
        context.dataStore.edit { it[Keys.PRIVACY_MODE] = !(it[Keys.PRIVACY_MODE] ?: false) }
    }

    suspend fun setScreenSecurity(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SCREEN_SECURITY] = enabled }
    }

    suspend fun setPin(hash: String, salt: String, length: Int = 4) {
        context.dataStore.edit {
            it[Keys.PIN_HASH] = hash
            it[Keys.PIN_SALT] = salt
            it[Keys.PIN_LENGTH] = length.coerceIn(4, 6)
            it[Keys.PIN_FAILED_ATTEMPTS] = 0
            it[Keys.PIN_LOCKOUT_UNTIL_MILLIS] = 0L
        }
    }

    suspend fun clearPin() {
        context.dataStore.edit {
            it[Keys.PIN_HASH] = ""
            it[Keys.PIN_SALT] = ""
            it[Keys.PIN_LENGTH] = 4
            it[Keys.BIOMETRIC_ENABLED] = false
            it[Keys.PIN_FAILED_ATTEMPTS] = 0
            it[Keys.PIN_LOCKOUT_UNTIL_MILLIS] = 0L
        }
    }

    suspend fun recordFailedPinAttempt(nowMillis: Long = System.currentTimeMillis()): Pair<Int, Long> {
        var newAttempts = 0
        var lockoutUntil = 0L
        context.dataStore.edit { prefs ->
            val currentAttempts = (prefs[Keys.PIN_FAILED_ATTEMPTS] ?: 0).coerceAtLeast(0)
            newAttempts = if (currentAttempts < Int.MAX_VALUE) currentAttempts + 1 else Int.MAX_VALUE
            lockoutUntil = computeLockoutUntilMillis(newAttempts, nowMillis)
            prefs[Keys.PIN_FAILED_ATTEMPTS] = newAttempts
            prefs[Keys.PIN_LOCKOUT_UNTIL_MILLIS] = lockoutUntil
        }
        return newAttempts to lockoutUntil
    }

    suspend fun resetPinLockout() {
        context.dataStore.edit {
            it[Keys.PIN_FAILED_ATTEMPTS] = 0
            it[Keys.PIN_LOCKOUT_UNTIL_MILLIS] = 0L
        }
    }

    suspend fun setBiometricEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BIOMETRIC_ENABLED] = enabled }
    }

    suspend fun setAutoBackupConfig(treeUri: String, enabled: Boolean, retention: Int) {
        context.dataStore.edit {
            it[Keys.AUTO_BACKUP_TREE_URI] = treeUri
            it[Keys.AUTO_BACKUP_ENABLED] = enabled
            it[Keys.AUTO_BACKUP_RETENTION] = retention.coerceIn(1, 50)
        }
    }

    suspend fun setDefaultAccountId(accountId: Long) {
        context.dataStore.edit { it[Keys.DEFAULT_ACCOUNT_ID] = accountId }
    }

    companion object {
        const val MAX_LOCKOUT_MILLIS = 300_000L

        /**
         * Exponential lockout cooldown after consecutive failed PIN attempts:
         * - 1..4 attempts: no lockout (0)
         * - 5 attempts: 30s
         * - 6 attempts: 60s
         * - 7 attempts: 120s
         * - 8+ attempts: 300s cap (5 minutes)
         */
        fun computeLockoutUntilMillis(failedAttempts: Int, nowMillis: Long): Long {
            if (failedAttempts < 5) return 0L
            val durationMs = when (failedAttempts) {
                5 -> 30_000L
                6 -> 60_000L
                7 -> 120_000L
                else -> MAX_LOCKOUT_MILLIS
            }
            return if (nowMillis > Long.MAX_VALUE - durationMs) Long.MAX_VALUE else nowMillis + durationMs
        }
    }
}
