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
            setTextColor(0xFFE0E0E0.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            root.addView(this, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 24 })
        }

        // 预设 Chips
        val chipGroup = ChipGroup(context).apply {
            isSingleSelection = true
        }

        VisualPreset.PRESETS.forEach { preset ->
            Chip(context).apply {
                text = preset.name
                isCheckable = true
                isChecked = preset.id == currentPresetId
                setChipBackgroundColorResource(R.color.surface_variant)
                setTextColor(0xFFE0E0E0.toInt())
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

        // 场景 Chips（GL 宇宙背景：仅保留太阳系）
        TextView(context).apply {
            text = "宇宙场景"
            textSize = 16f
            setTextColor(0xFFE0E0E0.toInt())
            root.addView(this, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 28 })
        }

        val sceneGroup = ChipGroup(context).apply { isSingleSelection = true }
        listOf(
            "solar" to "太阳系"
        ).forEach { (id, label) ->
            Chip(context).apply {
                text = label
                isCheckable = true
                isChecked = id == currentSceneId
                setChipBackgroundColorResource(R.color.surface_variant)
                setTextColor(0xFFE0E0E0.toInt())
                setOnCheckedChangeListener { _, checked ->
                    if (checked) {
                        currentSceneId = id
                        sceneListener?.onSceneSelected(id)
                    }
                }
                sceneGroup.addView(this)
            }
        }
        root.addView(sceneGroup, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 12 })

        // 描述区
        val descText = TextView(context).apply {
            text = VisualPreset.getById(currentPresetId).description
            textSize = 14f
            setTextColor(0xFFAAAAAA.toInt())
            id = View.generateViewId()
        }
        root.addView(descText, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 16 })

        // 切换预设时更新描述
        chipGroup.setOnCheckedStateChangeListener { _, _ ->
            val selected = VisualPreset.getById(currentPresetId)
            descText.text = selected.description
        }

        return root
    }
}
