package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.BlurSensitivity
import com.example.data.model.ScanThresholds
import com.example.ui.screens.SmartSortOption
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.userPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "snapsweep_user_preferences"
)

data class UserPreferences(
    val hasCompletedOnboarding: Boolean = false,
    val hasSeenGestureGuide: Boolean = false,
    val hasUserRatedApp: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val isAutoPurgeEnabled: Boolean = true,
    val activeSortOption: SmartSortOption = SmartSortOption.HIGHEST_CLUTTER,
    val cleanupStreakDays: Int = 0,
    val lastCleanupDateMillis: Long = 0L,
    val weeklyNotifyThreshold: Int = DEFAULT_WEEKLY_NOTIFY_THRESHOLD,
    val screenshotMinAgeDays: Int = ScanThresholds.DEFAULT_SCREENSHOT_MIN_AGE_DAYS,
    val heavyMediaMinMb: Int = ScanThresholds.DEFAULT_HEAVY_MEDIA_MIN_MB,
    val blurSensitivity: BlurSensitivity = BlurSensitivity.BALANCED
) {
    val scanThresholds: ScanThresholds
        get() = ScanThresholds(
            screenshotMinAgeDays = screenshotMinAgeDays,
            heavyMediaMinMb = heavyMediaMinMb,
            blurSensitivity = blurSensitivity
        )

    companion object {
        const val DEFAULT_WEEKLY_NOTIFY_THRESHOLD = 5
    }
}

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val HAS_COMPLETED_ONBOARDING = booleanPreferencesKey("has_completed_onboarding")
        val HAS_SEEN_GESTURE_GUIDE = booleanPreferencesKey("has_seen_gesture_guide")
        val HAS_USER_RATED_APP = booleanPreferencesKey("has_user_rated_app")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val IS_AUTO_PURGE_ENABLED = booleanPreferencesKey("is_auto_purge_enabled")
        val ACTIVE_SORT_OPTION = stringPreferencesKey("active_sort_option")
        val CLEANUP_STREAK_DAYS = intPreferencesKey("cleanup_streak_days")
        val LAST_CLEANUP_DATE_MILLIS = longPreferencesKey("last_cleanup_date_millis")
        val WEEKLY_NOTIFY_THRESHOLD = intPreferencesKey("weekly_notify_threshold")
        val SCREENSHOT_MIN_AGE_DAYS = intPreferencesKey("screenshot_min_age_days")
        val HEAVY_MEDIA_MIN_MB = intPreferencesKey("heavy_media_min_mb")
        val BLUR_SENSITIVITY = stringPreferencesKey("blur_sensitivity")
    }

    val preferencesFlow: Flow<UserPreferences> = context.userPrefsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            val themeName = prefs[Keys.THEME_MODE]
            val sortName = prefs[Keys.ACTIVE_SORT_OPTION]
            val blurName = prefs[Keys.BLUR_SENSITIVITY]
            UserPreferences(
                hasCompletedOnboarding = prefs[Keys.HAS_COMPLETED_ONBOARDING] ?: false,
                hasSeenGestureGuide = prefs[Keys.HAS_SEEN_GESTURE_GUIDE] ?: false,
                hasUserRatedApp = prefs[Keys.HAS_USER_RATED_APP] ?: false,
                themeMode = ThemeMode.entries.firstOrNull { it.name == themeName } ?: ThemeMode.SYSTEM,
                isAutoPurgeEnabled = prefs[Keys.IS_AUTO_PURGE_ENABLED] ?: true,
                activeSortOption = SmartSortOption.entries.firstOrNull { it.name == sortName }
                    ?: SmartSortOption.HIGHEST_CLUTTER,
                cleanupStreakDays = prefs[Keys.CLEANUP_STREAK_DAYS] ?: 0,
                lastCleanupDateMillis = prefs[Keys.LAST_CLEANUP_DATE_MILLIS] ?: 0L,
                weeklyNotifyThreshold = (prefs[Keys.WEEKLY_NOTIFY_THRESHOLD]
                    ?: UserPreferences.DEFAULT_WEEKLY_NOTIFY_THRESHOLD).coerceAtLeast(1),
                screenshotMinAgeDays = (prefs[Keys.SCREENSHOT_MIN_AGE_DAYS]
                    ?: ScanThresholds.DEFAULT_SCREENSHOT_MIN_AGE_DAYS).coerceAtLeast(0),
                heavyMediaMinMb = (prefs[Keys.HEAVY_MEDIA_MIN_MB]
                    ?: ScanThresholds.DEFAULT_HEAVY_MEDIA_MIN_MB).coerceAtLeast(1),
                blurSensitivity = BlurSensitivity.entries.firstOrNull { it.name == blurName }
                    ?: BlurSensitivity.BALANCED
            )
        }

    suspend fun setHasCompletedOnboarding(completed: Boolean) {
        context.userPrefsDataStore.edit { it[Keys.HAS_COMPLETED_ONBOARDING] = completed }
    }

    suspend fun setHasSeenGestureGuide(seen: Boolean) {
        context.userPrefsDataStore.edit { it[Keys.HAS_SEEN_GESTURE_GUIDE] = seen }
    }

    suspend fun setHasUserRatedApp(rated: Boolean) {
        context.userPrefsDataStore.edit { it[Keys.HAS_USER_RATED_APP] = rated }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.userPrefsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAutoPurgeEnabled(enabled: Boolean) {
        context.userPrefsDataStore.edit { it[Keys.IS_AUTO_PURGE_ENABLED] = enabled }
    }

    suspend fun setActiveSortOption(option: SmartSortOption) {
        context.userPrefsDataStore.edit { it[Keys.ACTIVE_SORT_OPTION] = option.name }
    }

    suspend fun setStreak(streakDays: Int, lastCleanupMillis: Long) {
        context.userPrefsDataStore.edit {
            it[Keys.CLEANUP_STREAK_DAYS] = streakDays
            it[Keys.LAST_CLEANUP_DATE_MILLIS] = lastCleanupMillis
        }
    }

    suspend fun setWeeklyNotifyThreshold(threshold: Int) {
        context.userPrefsDataStore.edit {
            it[Keys.WEEKLY_NOTIFY_THRESHOLD] = threshold.coerceAtLeast(1)
        }
    }

    suspend fun setScreenshotMinAgeDays(days: Int) {
        context.userPrefsDataStore.edit {
            it[Keys.SCREENSHOT_MIN_AGE_DAYS] = days.coerceAtLeast(0)
        }
    }

    suspend fun setHeavyMediaMinMb(mb: Int) {
        context.userPrefsDataStore.edit {
            it[Keys.HEAVY_MEDIA_MIN_MB] = mb.coerceAtLeast(1)
        }
    }

    suspend fun setBlurSensitivity(sensitivity: BlurSensitivity) {
        context.userPrefsDataStore.edit {
            it[Keys.BLUR_SENSITIVITY] = sensitivity.name
        }
    }
}
