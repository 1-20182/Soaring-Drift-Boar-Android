package com.melodyflow.app.ui.onboarding

import android.content.Context
import android.content.SharedPreferences

/**
 * Tracks whether the onboarding tutorial has been completed.
 * Uses the existing "MelodyFlow" SharedPreferences file.
 */
object OnboardingManager {

    private const val KEY_COMPLETED = "onboarding_completed"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("MelodyFlow", Context.MODE_PRIVATE)

    fun isCompleted(context: Context): Boolean =
        prefs(context).getBoolean(KEY_COMPLETED, false)

    fun markCompleted(context: Context) {
        prefs(context).edit().putBoolean(KEY_COMPLETED, true).apply()
    }

    /** For "新手引导" re-entry from settings — reset so the activity can replay. */
    fun reset(context: Context) {
        prefs(context).edit().remove(KEY_COMPLETED).apply()
    }
}
