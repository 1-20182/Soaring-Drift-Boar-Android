package com.melodyflow.app.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.melodyflow.app.R
import com.melodyflow.app.data.LxMarketItem
import com.melodyflow.app.data.LxPluginManager
import com.melodyflow.app.ui.view.lga.LgaToggleView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 落雪插件管理弹层（音源页「落雪插件」入口）。
 *
 * - 已安装：列 [LxPluginManager].all()，每行带启用开关 + 卸载。
 * - 插件市场：真实拉取清单，每行「安装」。
 * - 本地导入：委托给调用方弹文件选择器（[onPickLocalFile]），返回后由外部调 [refresh]。
 *
 * 纯 UI 壳：管理逻辑全部在 [LxPluginManager]，这里只渲染与转发，崩溃面为零。
 * ponytail: 采用单实例自刷新，安装/导入/卸载/开关后 [refresh] 就地重建列表，避免反复开弹窗。
 */
class LxPluginManagerDialog(
    private val context: Context,
    private val onPickLocalFile: () -> Unit
) {
    private lateinit var container: LinearLayout
    private var scope: CoroutineScope? = null

    // ponytail: 社区已验证可用的落雪音源名，用于市场「推荐」分组置顶；无网/清单不全时也能亮出可靠项。
    // 涵盖 pdone 固定源（SixYin/Huibq/Flower/LX/ikun/Grass/JuheApi/QDY 同源）与集合仓库中口碑稳定的源。
    private companion object {
        val RECOMMENDED_NAMES = setOf(
            "SixYin", "Huibq", "Flower", "LX", "ikun", "Grass", "JuheApi",
            "sixyin1.2.1", "monster", "nya", "zhizun",
            "肥猫不肥", "野花音源", "野草音源", "梓澄公益音源二代v1.2.3.4.5", "無名v0.0.3",
            "聚合API接口(decrypt)", "聚合API接口2.0", "聚合v3", "聚合API V3(by lerd)",
            "小熊猫v1.1.1", "lx-music-source V3.0", "ikun_latest",
        )
    }

    fun show(scope: CoroutineScope) {
        this.scope = scope
        container = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(context).apply {
            isFillViewport = false
            addView(
                container,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
        MaterialAlertDialogBuilder(context)
            .setTitle("落雪插件")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .show()
        refresh()
    }

    /** 就地重建内容（安装/导入/卸载/开关/市场刷新后调用） */
    fun refresh() {
        container.removeAllViews()
        renderLocalImport()
        renderInstalled()
        renderMarket()
    }

    private fun dp(v: Int): Int = (context.resources.displayMetrics.density * v).toInt()

    private fun sectionTitle(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 13f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(ContextCompat.getColor(context, R.color.mf_text_3))
        setPadding(dp(8), dp(14), dp(8), dp(6))
    }

    private fun rowName(name: String, sub: String): TextView = TextView(context).apply {
        text = name
        textSize = 14.5f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(ContextCompat.getColor(context, R.color.mf_text))
        setSingleLine(true)
        contentDescription = sub
    }

    private fun rowSub(sub: String): TextView = TextView(context).apply {
        text = sub
        textSize = 12f
        setTextColor(ContextCompat.getColor(context, R.color.mf_text_3))
        setSingleLine(true)
    }

    private fun actionBtn(text: String): TextView = TextView(context).apply {
        this.text = text
        textSize = 13.5f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(ContextCompat.getColor(context, R.color.lga_brand_primary_bright))
        setPadding(dp(8), dp(6), dp(8), dp(6))
        gravity = Gravity.CENTER
    }

    /** 一个水平行：名称(主/副) + 右侧按钮区 */
    private fun makeRow(
        name: String,
        sub: String,
        right: TextView? = null,
        toggle: LgaToggleView? = null,
        onNameClick: (() -> Unit)? = null
    ): LinearLayout {
        val info = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            val tv = rowName(name, sub)
            if (onNameClick != null) {
                tv.setTextColor(ContextCompat.getColor(context, R.color.lga_brand_primary_bright))
                tv.setOnClickListener { onNameClick() }
            }
            addView(tv)
            addView(rowSub(sub))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            addView(info)
            toggle?.let { addView(it) }
            right?.let { addView(it) }
        }
        return row
    }

    // ------- 本地导入 -------

    private fun renderLocalImport() {
        container.addView(sectionTitle("本地导入"))
        val btn = TextView(context).apply {
            text = "导入 .js 插件文件"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.lga_brand_primary_bright))
            setBackgroundResource(R.drawable.bg_input_round)
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { onPickLocalFile() }
        }
        container.addView(btn)
    }

    // ------- 已安装 -------

    private fun renderInstalled() {
        container.addView(sectionTitle("已安装插件"))
        val installed = LxPluginManager.all()
        if (installed.isEmpty()) {
            container.addView(TextView(context).apply {
                text = "暂无已安装插件"
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.mf_text_3))
                setPadding(dp(8), dp(4), dp(8), dp(8))
            })
            return
        }
        installed.forEach { info ->
            val toggle = LgaToggleView(context).apply {
                setCheckedSilently(info.enabled)
                setOnCheckedChangeListener { checked ->
                    LxPluginManager.setEnabled(info.id, checked)
                    refresh()
                }
            }
            val uninstall = actionBtn("卸载").apply {
                setOnClickListener {
                    LxPluginManager.uninstall(info.id)
                    toast("已卸载：${info.name}")
                    refresh()
                }
            }
            container.addView(
                makeRow(
                    name = info.name,
                    sub = "版本 ${info.version.ifBlank { "-" }}" + (if (info.url.isBlank()) " · 本地导入" else ""),
                    toggle = toggle,
                    right = uninstall,
                    onNameClick = { showPluginEditor(info.id, info.name) }
                )
            )
        }
    }

    // ------- 源码编辑器 -------

    /** 打开内嵌源码编辑弹层：查看/编辑插件 .js，保存即写回文件 */
    private fun showPluginEditor(id: String, displayName: String) {
        val file = File(LxPluginManager.pluginsDir(), "$id/index.js")
        if (!file.exists()) { toast("插件文件不存在"); return }

        val editor = EditText(context).apply {
            setText(file.readText())
            textSize = 12f
            typeface = Typeface.DEFAULT
            setTextColor(ContextCompat.getColor(context, R.color.mf_text))
            setHintTextColor(ContextCompat.getColor(context, R.color.mf_text_3))
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(12), dp(12), dp(12))
            minHeight = dp(300)
            isVerticalScrollBarEnabled = true
        }
        val scroll = ScrollView(context).apply { addView(editor) }

        MaterialAlertDialogBuilder(context)
            .setTitle("编辑：$displayName")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val newCode = editor.text.toString()
                if (newCode.isBlank()) { toast("源码不能为空"); return@setPositiveButton }
                if (!newCode.contains("exports") && !newCode.contains("init")) {
                    toast("缺少 exports/init，可能非插件代码")
                    return@setPositiveButton
                }
                runCatching {
                    file.writeText(newCode)
                    // 重新注册插件（使新代码生效）
                    LxPluginManager.setEnabled(id, false)
                    LxPluginManager.setEnabled(id, true)
                    toast("已保存")
                }.onFailure { toast("保存失败：${it.message}") }
            }
            .setNeutralButton("重置") { _, _ ->
                runCatching {
                    val info = LxPluginManager.issueById(id) ?: return@setNeutralButton
                    if (info.url.isNotBlank()) {
                        scope?.launch {
                            val r = withContext(Dispatchers.IO) { LxPluginManager.installFromMarket(
                                com.melodyflow.app.data.LxMarketItem(info.name, info.url, info.version)
                            ) }
                            if (r.ok) toast("已重置为市场版本") else toast("重置失败：${r.error}")
                            refresh()
                        }
                    } else {
                        toast("本地导入插件无重置源")
                    }
                }
            }.show()
    }

    // ------- 插件市场 -------

    private fun renderMarket() {
        container.addView(sectionTitle("插件市场"))
        val loading = TextView(context).apply {
            text = "加载市场中..."
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.mf_text_3))
            setPadding(dp(8), dp(4), dp(8), dp(8))
        }
        container.addView(loading)
        scope?.launch {
            val list = withContext(Dispatchers.IO) { LxPluginManager.fetchMarket() }
            container.removeView(loading)
            if (list.isEmpty()) {
                container.addView(TextView(context).apply {
                    text = "市场暂不可用（网络或源地址不可达）"
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(context, R.color.mf_text_3))
                    setPadding(dp(8), dp(4), dp(8), dp(8))
                })
                return@launch
            }
            // ponytail: 推荐位——把社区已验证可信的插件置顶分组展示（其余归「全部」），
            // 降低用户挑选成本；名称来自市场数据，market 主导权仍在远端清单，这里只做本地高亮排序。
            val recommended = list.filter { it.name in RECOMMENDED_NAMES }
            val rest = list.filter { it.name !in RECOMMENDED_NAMES }
            if (recommended.isNotEmpty()) {
                container.addView(sectionTitle("推荐"))
                recommended.forEach { appendMarketRow(it) }
                container.addView(sectionTitle("全部"))
            }
            rest.forEach { item -> appendMarketRow(item) }
        }
    }

    private fun appendMarketRow(item: LxMarketItem) {
        val already = LxPluginManager.all().firstOrNull { it.name == item.name } != null
        val btn = actionBtn(if (already) "已装" else "安装").apply {
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (already) R.color.mf_text_3 else R.color.lga_brand_primary_bright
                )
            )
            setOnClickListener {
                if (already) return@setOnClickListener
                confirmInstallMarket(item)
            }
        }
        container.addView(makeRow(
            name = item.name,
            sub = "版本 ${item.version.ifBlank { "-" }}",
            right = btn,
            onNameClick = { showMarketPluginDetail(item) }
        ))
    }

    // ------- 市场插件详情 -------

    /** 查看市场插件详情：优先拉取 README 说明（自动加速），失败则回退 JS 头部注释 */
    private fun showMarketPluginDetail(item: LxMarketItem) {
        val loading = "加载说明中..."
        val content = TextView(context).apply {
            text = loading
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.mf_text))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            minHeight = dp(80)
        }
        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(item.name)
            .setView(content)
            .setNegativeButton("关闭", null)
            .setPositiveButton(if (LxPluginManager.all().any { it.name == item.name }) "已安装" else "安装") { _, _ ->
                val already = LxPluginManager.all().any { it.name == item.name }
                if (already) return@setPositiveButton
                confirmInstallMarket(item)
            }
            .show()

        scope?.launch {
            // ponytail: 展示 README 全文说明（fetchMarketItemReadme 内部走 fetchResource 加速竞速，
            // 直连/gh-proxy/gh.idayer 任一可达即可）；无 README 或拉取失败再回退 JS 头部注释。
            val readme = withContext(Dispatchers.IO) { LxPluginManager.fetchMarketItemReadme(item) }
            val desc = if (!readme.isNullOrBlank()) readme
            else withContext(Dispatchers.IO) { fetchPluginDesc(item.url) }
            content.text = desc
        }
    }

    // ------- 安装前确认（来源 + 权限提示） -------

    /** 市场插件安装前确认：展示名称/版本/来源 + JS 执行权限提示，确认后执行安装 */
    private fun confirmInstallMarket(item: LxMarketItem) {
        val source = "市场：${item.url}"
        MaterialAlertDialogBuilder(context)
            .setTitle("确认安装")
            .setMessage(
                "插件：${item.name}\n" +
                "版本：${item.version.ifBlank { "-" }}\n" +
                "来源：$source\n\n" +
                "权限提示：该插件将执行其 JS 搜索脚本，可提交你的搜索关键词并返回歌曲结果。\n" +
                "请仅安装你可信的来源；安装后可在插件列表中随时关闭或卸载。"
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("安装") { _, _ ->
                scope?.launch {
                    val r = withContext(Dispatchers.IO) { LxPluginManager.installFromMarket(item) }
                    if (r.ok) toast("已安装：${r.name}") else toast("安装失败：${r.error}")
                    refresh()
                }
            }
            .show()
    }

    /** 拉取 JS 头部注释（前 4KB），提取 // 或 /* */ 注释块作为功能描述 */
    private fun fetchPluginDesc(url: String): String {
        // ponytail: 走加速下载（直连 + gh-proxy/gh.idayer 镜像竞速），raw.githubusercontent.com
        // 直连国内常超时，此前会一直显示「加载说明中...」或「无法加载插件说明」。
        val lines = kotlinx.coroutines.runBlocking { com.melodyflow.app.data.LxPluginManager.fetchResource(url) }

        if (lines.isNullOrBlank()) return "（无法加载插件说明）"

        // 提取注释块：/* ... */ 或 // 行
        val sb = StringBuilder()
        var inBlock = false
        for (line in lines.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("/*")) {
                inBlock = true
                sb.appendLine(trimmed.removePrefix("/*").removePrefix("!").trim())
            } else if (inBlock) {
                val idx = trimmed.indexOf("*/")
                if (idx >= 0) {
                    sb.appendLine(trimmed.substring(0, idx).trim())
                    break
                }
                sb.appendLine(trimmed.removePrefix("*").removePrefix(" ").trim())
            } else if (trimmed.startsWith("//")) {
                sb.appendLine(trimmed.removePrefix("//").trim())
            } else if (trimmed.isNotBlank() && sb.isEmpty()) {
                // 跳过非注释非空行，直到遇到第一个注释块
            } else if (sb.isNotEmpty() && !trimmed.startsWith("//") && !trimmed.startsWith("/*") && !trimmed.startsWith("*")) {
                break // 注释块结束
            }
        }
        return sb.ifBlank { "（该插件未提供功能说明）" }.trimEnd().toString()
    }

    private fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }
}