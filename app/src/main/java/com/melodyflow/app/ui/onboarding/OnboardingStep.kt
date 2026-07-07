package com.melodyflow.app.ui.onboarding

import android.graphics.RectF

/**
 * A single onboarding step.
 *
 * @param title        Step title shown in large text
 * @param description  Body text with the instruction
 * @param highlight    Fractional rect (0..1) of the screen to cut out, or null for no highlight.
 *                     e.g. RectF(0.1f, 0.15f, 0.9f, 0.35f) = left 10%, top 15%, right 90%, bottom 35%
 * @param arrowFrom    Fractional point where the arrow tip points (near the highlight), or null
 * @param arrowTo      Fractional point where the arrow starts (near the text), or null
 */
data class OnboardingStep(
    val title: String,
    val description: String,
    val highlight: RectF? = null,
    val arrowFrom: FloatArray? = null,  // [fx, fy] — tip (near target)
    val arrowTo: FloatArray? = null,    // [fx, fy] — tail (near text)
    val targetPage: Int? = null         // 0=首页, 1=搜索, 2=我的; null=不切换
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as OnboardingStep
        if (title != other.title) return false
        if (description != other.description) return false
        if (highlight != other.highlight) return false
        return true
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + description.hashCode()
        result = 31 * result + (highlight?.hashCode() ?: 0)
        return result
    }
}
