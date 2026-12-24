package com.moneylens.app.buddy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BuddyPreferences(
    val enabled: Boolean = true,
    val xFraction: Float = 1f,
    val yFraction: Float = 1f,
    val tourCompleted: Boolean = false,
    val voiceEnabled: Boolean = false
)

class BuddyPreferencesStore private constructor(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(readFromPrefs())
    val state: StateFlow<BuddyPreferences> = _state.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _state.value = _state.value.copy(enabled = enabled)
    }

    fun setPositionFraction(xFraction: Float, yFraction: Float) {
        val clampedX = xFraction.coerceIn(0f, 1f)
        val clampedY = yFraction.coerceIn(0f, 1f)
        prefs.edit()
            .putFloat(KEY_X_FRACTION, clampedX)
            .putFloat(KEY_Y_FRACTION, clampedY)
            .apply()
        _state.value = _state.value.copy(xFraction = clampedX, yFraction = clampedY)
    }

    fun setTourCompleted(completed: Boolean) {
        prefs.edit().putBoolean(KEY_TOUR_COMPLETED, completed).apply()
        _state.value = _state.value.copy(tourCompleted = completed)
    }

    fun setVoiceEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_VOICE_ENABLED, enabled).apply()
        _state.value = _state.value.copy(voiceEnabled = enabled)
    }

    private fun readFromPrefs(): BuddyPreferences = BuddyPreferences(
        enabled = prefs.getBoolean(KEY_ENABLED, true),
        xFraction = prefs.getFloat(KEY_X_FRACTION, 1f).coerceIn(0f, 1f),
        yFraction = prefs.getFloat(KEY_Y_FRACTION, 1f).coerceIn(0f, 1f),
        tourCompleted = prefs.getBoolean(KEY_TOUR_COMPLETED, false),
        voiceEnabled = prefs.getBoolean(KEY_VOICE_ENABLED, false)
    )

    companion object {
        private const val PREFS_NAME = "moneylens_buddy_prefs"
        private const val KEY_VOICE_ENABLED = "buddy_voice_enabled"
        private const val KEY_TOUR_COMPLETED = "buddy_tour_completed"
        private const val KEY_ENABLED = "buddy_enabled"
        private const val KEY_X_FRACTION = "buddy_x_fraction"
        private const val KEY_Y_FRACTION = "buddy_y_fraction"

        @Volatile
        private var instance: BuddyPreferencesStore? = null

        fun getInstance(context: Context): BuddyPreferencesStore {
            return instance ?: synchronized(this) {
                instance ?: BuddyPreferencesStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
