package com.melodyflow.app.ui.view

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.melodyflow.app.R

/**
 * ponytail: V20 简化版视觉预设控制台 — 底部 Sheet。
 *
 * 3 个预设切换 Chip + 每个预设有名称和描述。
 * 选中预设后通过 OnPresetSelected 回调通知 PlayerActivity。
 *
 * 天花板：不做实时参数滑块调整（YAGNI — 简化版）。
 * 升级路径：加入 SeekBar 微调 breath/glow/speed，SharedPreferences 保存用户偏好。
 */
class PresetConfigBottomSheet : BottomSheetDialogFragment() {

    interface OnPresetSelectedListener {
        fun onPresetSelected(preset: VisualPreset)
    }

    // ponytail: fun interface → SAM 转换，使 setOnSceneSelectedListener { sceneId -> ... } lambda 合法
    fun interface OnSceneSelectedListener { fun onSceneSelected(sceneId: String) }

    private var listener: OnPresetSelectedListener? = null
    private var currentPresetId: String = VisualPreset.PRESETS[0].id
    private var sceneListener: OnSceneSelectedListener? = null
    private var currentSceneId: String = "solar"

    fun setListener(l: OnPresetSelectedListener) {
        listener = l
    }

    fun setCurrentPreset(id: String) {
        currentPresetId = id
    }

    fun setOnSceneSelectedListener(l: OnSceneSelectedListener) {
        sceneListener = l
    }

    fun setCurrentScene(id: String) {
        currentSceneId = id
    }

    @SuppressLint("SetTextI18n")
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val context = requireContext()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 40, 48, 60)
        }

        // 标题
        TextView(context).apply {
            text = "视觉预设"
            textSize = 20f
            // ponytail: 用主题属性 ?attr/colorOnSurface，跟随 DayNight 主题自动切换
            // 旧代码硬编码 0xFFE0E0E0 浅灰在浅色 BottomSheet 上几乎不可见
            setTextColor(android.util.TypedValue().apply {
                context.theme.resolveAttribute(android.R.attr.textColorPrimary, this, true)
            }.data)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            root.addView(this, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 24 })
        }

        // 预设 Chips
        val chipGroup = ChipGroup(context).apply { isSingleSelection = true }
        VisualPreset.PRESETS.forEach { preset ->
            Chip(context).apply {
                text = preset.name
                isCheckable = true
                isChecked = preset.id == currentPresetId
                setChipBackgroundColorResource(R.color.surface_variant)
                // ponytail: 跟随主题文字色，避免浅灰在浅底不可读
                setTextColor(android.util.TypedValue().apply {
                    context.theme.resolveAttribute(android.R.attr.textColorPrimary, this, true)
                }.data)
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) {
                        currentPresetId = preset.id
                        listener?.onPresetSelected(preset)
                    }
                }
                chipGroup.addView(this)
            }
        }
        root.addView(chipGroup, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 16 })

        // 场景 Chips（提取到 buildSceneSection 控制方法长度）
        val sceneChips = buildSceneSection(context, root)

        // 描述区
        val descText = TextView(context).apply {
            text = VisualPreset.getById(currentPresetId).description
            textSize = 14f
            // ponytail: 次级文字用 textColorSecondary 跟随主题
            setTextColor(android.util.TypedValue().apply {
                context.theme.resolveAttribute(android.R.attr.textColorSecondary, this, true)
            }.data)
            id = View.generateViewId()
        }
        root.addView(descText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 16 })

        // 切换预设时更新描述 + 同步场景 Chip（预设 → 场景联动）
        chipGroup.setOnCheckedStateChangeListener { _, _ ->
            val selected = VisualPreset.getById(currentPresetId)
            descText.text = selected.description
            currentSceneId = selected.sceneId
            sceneChips[selected.sceneId]?.isChecked = true
        }

        return root
    }

    /** 构建动态场景 Chip 区，返回 sceneId → Chip 映射（供预设→场景联动用） */
    @SuppressLint("SetTextI18n")
    private fun buildSceneSection(
        context: android.content.Context,
        root: LinearLayout
    ): Map<String, Chip> {
        TextView(context).apply {
            text = "动态场景"
            textSize = 16f
            // ponytail: 跟随主题文字色
            setTextColor(android.util.TypedValue().apply {
                context.theme.resolveAttribute(android.R.attr.textColorPrimary, this, true)
            }.data)
            root.addView(this, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 28 })
        }
        val sceneGroup = ChipGroup(context).apply { isSingleSelection = true }
        val scenes = listOf(
            "horizon" to "地平线", "starfield" to "星场", "nebula" to "星云",
            "galaxy" to "银河", "solar" to "太阳",
            "synthgrid" to "合成波", "aurapulse" to "俱乐部", "lightfog" to "梦幻",
            "epicvista" to "史诗", "rain" to "Lo-fi雨窗", "soundwave" to "声波",
            "jazzmood" to "爵士", "prismbeam" to "棱镜", "forestwarm" to "秋林",
            "mistyhighland" to "迷雾高地", "inkwash" to "水墨", "minimallight" to "极简光"
        )
        val sceneChips = mutableMapOf<String, Chip>()
        scenes.forEach { (id, label) ->
            Chip(context).apply {
                text = label
                isCheckable = true
                isChecked = id == currentSceneId
                setChipBackgroundColorResource(R.color.surface_variant)
                // ponytail: 跟随主题文字色
                setTextColor(android.util.TypedValue().apply {
                    context.theme.resolveAttribute(android.R.attr.textColorPrimary, this, true)
                }.data)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) {
                        currentSceneId = id
                        sceneListener?.onSceneSelected(id)
                    }
                }
                sceneChips[id] = this
                sceneGroup.addView(this)
            }
        }
        root.addView(sceneGroup, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 12 })
        return sceneChips
    }
}
