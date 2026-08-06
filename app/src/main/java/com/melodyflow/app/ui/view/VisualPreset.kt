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
    val sceneId: String = "horizon",
    // 曲风预设三色（0 = 跟随封面色；非 0 = 预设基色，封面色叠加其上）
    val primaryColor: Int = 0,
    val secondaryColor: Int = 0,
    // 节拍强度系数（1.0 = 标准；>1 强节拍曲风；<1 柔和曲风）
    val beatIntensity: Float = 1.0f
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
            ),
            // ---- F1-F9 曲风预设（每个严格对应一种 sceneId + 三色 + 节拍系数）----
            VisualPreset(id="synthgrid", name="合成波",
                description="F1 电子 · 复古网格落日", sceneId="synthgrid",
                primaryColor=0xFFD933F2.toInt(), secondaryColor=0xFF4D1A8C.toInt(),
                beatIntensity=1.3f),
            VisualPreset(id="aurapulse", name="俱乐部",
                description="F2 舞曲 · 光晕脉冲", sceneId="aurapulse",
                primaryColor=0xFFD926F2.toInt(), secondaryColor=0xFF260D59.toInt(),
                beatIntensity=1.5f),
            VisualPreset(id="lightfog", name="梦幻",
                description="F3 梦幻流行 · 轻雾光斑", sceneId="lightfog",
                primaryColor=0xFF9966CC.toInt(), secondaryColor=0xFF4D598C.toInt(),
                beatIntensity=0.5f),
            VisualPreset(id="epicvista", name="史诗",
                description="F4 摇滚金属 · 壮阔远景", sceneId="epicvista",
                primaryColor=0xFFCC5933.toInt(), secondaryColor=0xFF59261A.toInt(),
                beatIntensity=1.0f),
            VisualPreset(id="rain", name="Lo-fi",
                description="F5 嘻哈 · 雨窗氛围", sceneId="rain",
                primaryColor=0xFFFF9E38.toInt(), secondaryColor=0xFF4D3373.toInt(),
                beatIntensity=0.4f),
            VisualPreset(id="soundwave", name="BoomBap",
                description="F5 嘻哈 · 声波节拍", sceneId="soundwave",
                primaryColor=0xFFE67326.toInt(), secondaryColor=0xFF40261A.toInt(),
                beatIntensity=1.1f),
            VisualPreset(id="jazzmood", name="爵士",
                description="F6 爵士 · 暖调氛围", sceneId="jazzmood",
                primaryColor=0xFF995926.toInt(), secondaryColor=0xFF33261A.toInt(),
                beatIntensity=0.6f),
            VisualPreset(id="prismbeam", name="融合爵士",
                description="F6 融合 · 棱镜光束", sceneId="prismbeam",
                primaryColor=0xFFB366E6.toInt(), secondaryColor=0xFF4D80B3.toInt(),
                beatIntensity=0.8f),
            VisualPreset(id="forestwarm", name="民谣",
                description="F7 民谣 · 秋林暖光", sceneId="forestwarm",
                primaryColor=0xFFFF8C33.toInt(), secondaryColor=0xFF73401A.toInt(),
                beatIntensity=0.4f),
            VisualPreset(id="mistyhighland", name="凯尔特",
                description="F7 凯尔特 · 迷雾高地", sceneId="mistyhighland",
                primaryColor=0xFF4D7359.toInt(), secondaryColor=0xFF334D40.toInt(),
                beatIntensity=0.5f),
            VisualPreset(id="inkwash", name="水墨",
                description="F9 世界 · 水墨山水", sceneId="inkwash",
                primaryColor=0xFF403833.toInt(), secondaryColor=0xFF8C8073.toInt(),
                beatIntensity=0.5f),
            VisualPreset(id="minimallight", name="极简",
                description="F8 古典现代 · 极简光", sceneId="minimallight",
                primaryColor=0xFF66738C.toInt(), secondaryColor=0xFF333847.toInt(),
                beatIntensity=0.4f),
            // ponytail: 封面景深视差——基于当前歌曲封面图做动态视差背景，参照 Wallpaper Engine
            VisualPreset(id="coverparallax", name="封面视差",
                description="封面景深视差 · 图片动起来", sceneId="coverparallax",
                primaryColor=0, secondaryColor=0,
                beatIntensity=0.6f)
        )

        fun getById(id: String): VisualPreset =
            PRESETS.find { it.id == id } ?: PRESETS[0]
    }
}
