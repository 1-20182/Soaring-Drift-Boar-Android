package com.melodyflow.app.ui.onboarding

import android.graphics.RectF

/**
 * A single onboarding step.
 *
 * @param title             Step title shown in large text
 * @param description       Body text with the instruction
 * @param targetViewId      Runtime-resolved: find view by ID in the activity and use its screen rect as highlight
 * @param highlightFallback Fallback fractional coords if targetViewId resolves to null
 * @param highlight         DEPRECATED: legacy fractional rect, kept for backward compat
 * @param arrowFrom         DEPRECATED: legacy arrow, no longer drawn
 * @param arrowTo           DEPRECATED: legacy arrow, no longer drawn
 * @param targetPage        Which ViewPager2 page to switch to (0=home, 1=search, 2=my)
 */
data class OnboardingStep(
    val title: String,
    val description: String,
    val targetViewId: Int? = null,
    val highlightFallback: RectF? = null,
    @Deprecated("Use targetViewId instead") val highlight: RectF? = null,
    @Deprecated("No longer drawn") val arrowFrom: FloatArray? = null,
    @Deprecated("No longer drawn") val arrowTo: FloatArray? = null,
    val targetPage: Int? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as OnboardingStep
        if (title != other.title) return false
        if (description != other.description) return false
        return true
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + description.hashCode()
        return result
    }
}
