package com.melodyflow.app.ui.view

/**
 * ponytail: 视觉预设数据类 — 控制 GalaxySurfaceView + LyricStageView + 封面呈现方式。
 *
 * 每个预设定义：粒子形态、封面样式、镜头参数、歌词效果。
 * 简化版控制台（PresetConfigBottomSheet）让用户切换预设。
 *
 * 天花板：预设参数硬编码，不做用户自定义保存。升级路径：SharedPreferences 持久化用户调整。
 */
data class VisualPreset(
    val id: String,
    val name: String,
    val description: String,
    // 粒子参数
    val particleSpeedBoost: Float = 0f,      // 额外速度加成
    val particleSizeMultiplier: Float = 1f,   // 粒子大小倍率
    val particleAlphaBoost: Float = 0f,       // 额外亮度
    // 封面呈现
    val coverStyle: CoverStyle = CoverStyle.VINYL,
    // 镜头参数
    val breathAmplitudeX: Float = 2f,         // 呼吸微晃 X 振幅 (px)
    val breathAmplitudeY: Float = 2.5f,       // 呼吸微晃 Y 振幅 (px)
    val breathFreqX: Double = 0.31,           // 呼吸 X 频率 (Hz)
    val breathFreqY: Double = 0.37,           // 呼吸 Y 频率 (Hz)
    // 歌词效果
    val lyricGlowEnabled: Boolean = true,
    val lyricGlowRadius: Float = 8f,
    val lyricFocusScale: Float = 1.05f,
    val lyricBreathAmplitude: Float = 1.2f,
    // 背景色调
    val bgTintAlpha: Float = 0.12f,           // 背景主色色调 alpha
    // GL 宇宙场景（CosmicBackgroundView 用；Canvas GalaxySurfaceView 忽略）
    val sceneId: String = "horizon"
) {
    enum class CoverStyle {
        VINYL,      // 圆形黑胶唱片旋转
        SQUARE      // 方形封面卡片
    }

    companion object {
        val PRESETS = listOf(
            VisualPreset(
                id = "galaxy",
                name = "星河",
                description = "银河粒子 + 黑胶唱片",
                coverStyle = CoverStyle.VINYL,
                breathAmplitudeX = 2f,
                breathAmplitudeY = 2.5f,
                breathFreqX = 0.31,
                breathFreqY = 0.37,
                lyricGlowEnabled = true,
                lyricGlowRadius = 8f,
                lyricFocusScale = 1.05f,
                lyricBreathAmplitude = 1.2f,
                bgTintAlpha = 0.12f,
                sceneId = "horizon"
            ),
            VisualPreset(
                id = "vinyl",
                name = "黑胶唱片",
                description = "经典黑胶 + 低速粒子",
                particleSpeedBoost = -0.003f,
                particleSizeMultiplier = 0.8f,
                coverStyle = CoverStyle.VINYL,
                breathAmplitudeX = 1f,
                breathAmplitudeY = 1.5f,
                breathFreqX = 0.2,
                breathFreqY = 0.25,
                lyricGlowEnabled = true,
                lyricGlowRadius = 12f,
                lyricFocusScale = 1.02f,
                lyricBreathAmplitude = 0.8f,
                bgTintAlpha = 0.08f,
                sceneId = "solar"
            ),
            VisualPreset(
                id = "nebula",
                name = "星云",
                description = "密集粒子 + 方形封面",
                particleSpeedBoost = 0.005f,
                particleSizeMultiplier = 1.3f,
                particleAlphaBoost = 0.04f,
                coverStyle = CoverStyle.SQUARE,
                breathAmplitudeX = 3f,
                breathAmplitudeY = 3.5f,
                breathFreqX = 0.4,
                breathFreqY = 0.45,
                lyricGlowEnabled = true,
                lyricGlowRadius = 10f,
                lyricFocusScale = 1.08f,
                lyricBreathAmplitude = 1.5f,
                bgTintAlpha = 0.18f,
                sceneId = "solar"
            )
        )

        fun getById(id: String): VisualPreset =
            PRESETS.find { it.id == id } ?: PRESETS[0]
    }
}
