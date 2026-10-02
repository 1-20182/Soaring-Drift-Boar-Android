package com.melodyflow.app.glass

import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.ClipboardManager
import android.content.ClipData
import android.graphics.Bitmap
import android.net.Uri
import java.net.URLDecoder
import androidx.appcompat.app.AlertDialog
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animate
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.melodyflow.app.db.PlaylistEntity
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.glass.liquid.GlassCapabilityGate
import com.melodyflow.app.glass.liquid.LocalKTGlass
import com.melodyflow.app.glass.liquid.rememberKTGlassEnvironment
import com.melodyflow.app.glass.liquid.gs.ProvideLiquidGlass
import com.melodyflow.app.BuildConfig
import com.melodyflow.app.R
import com.melodyflow.app.anim.MfDynamicBackground
import com.melodyflow.app.anim.MfMotion
import com.melodyflow.app.anim.MfPageTransitions
import com.melodyflow.app.anim.MfSprings
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 页面切换的横向推移方向。
 * @return 1 = 新页从右侧推入（前进）；-1 = 新页从左侧推入（返回）；0 = 不位移（仅淡入淡出）
 *
 * Tab 按 主页→搜索→资料库 从左到右排序；二级页与歌单页统一排在 Tab 之后，
 * 因此「Tab → 二级页」天然是前进、「二级页 → Tab」天然是返回，符合直觉。
 */
private fun pageSlideDir(from: String, to: String): Int {
    if (from == to) return 0
    val order = mapOf("home" to 0, "search" to 1, "library" to 2)
    val f = order[from] ?: 3   // songlist 与所有 sub:* 都视为"更深层"
    val t = order[to] ?: 3
    return if (f == t) 0 else if (t > f) 1 else -1
}

/**
 * v19 玻璃体系 · 预览与验收载体（批次 1）
 *
 * 定位：**并行入口**，不接管 MainActivity。
 * 这样在 21 个页面逐批迁移期间，现有 View 版本照常可用，
 * 不会出现「改一半跑不起来」的窗口期。各批次真机验收通过后，
 * 再由最后一批把 LAUNCHER 切到 Compose 首页。
 *
 * 启动：adb shell am start -n com.melodyflow.app/.glass.GlassHomeActivity
 *
 * 关于背景：本 Activity 走沉浸式（隐藏系统状态栏），以 1:1 复现原型里的自定义状态栏。
 * 后续正式入口接真实数据时请保留系统状态栏，改用 WindowInsets 做避让。
 */
class GlassHomeActivity : FragmentActivity() {

    // ponytail: 监听系统内存压力回调，按级别 trim Glide 内存缓存。
    // 「换一批」等反复加载封面会让 Glide 位图缓存持续累积（MEM-01 高压后 PSS 744MB 的主因之一）。
    // 切到后台 / 内存吃紧时主动裁剪，防止逼近系统 LMK 阈值。
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            com.bumptech.glide.Glide.get(this).trimMemory(level)
        }
    }

    /** 外部注入的自定义背景图（用户从相册选的图走这里，会经过调性管线） */
    companion object {
        @Volatile
        var pendingCustomBackground: Bitmap? = null

        /** 鲜艳图源预设（官方图片背景，绕过冲淡管线）的待应用 Bitmap */
        @Volatile
        var pendingVibrantBackground: Bitmap? = null

        /** 外观/设置页即时切换背景后，用来通知 setContent 里的 custom 状态刷新 */
        @Volatile
        var onPendingCustomBackgroundChanged: (() -> Unit)? = null

        /** 外观/设置页切换鲜艳图源预设后，通知 setContent 里的 customVibrant 状态刷新 */
        @Volatile
        var onPendingVibrantBackgroundChanged: (() -> Unit)? = null

        /** 外观/设置页调整「背景模糊强度」后，通知 setContent 里 bgBlurPx 状态刷新（驱动背景重建） */
        @Volatile
        var onBgBlurChanged: ((Float) -> Unit)? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // ponytail: 去掉沉浸式——不再隐藏状态栏，让系统任务栏(时间/电量)常显；不再 in post 二次压制

        // 启动恢复：把持久化的背景预设（渐变 / 自定义图 / 图片预设）恢复到对应 pending 字段，
        // 顺便修复此前「预设在进程被杀后不恢复」的缺口（restoreBackgroundPreset 此前从未被调用）。
        restoreBackgroundPreset(this)

        val injected = pendingCustomBackground
        pendingCustomBackground = null
        val injectedVibrant = pendingVibrantBackground
        pendingVibrantBackground = null

        setContent {
            // 2026-09-23：跟 Operit 主题体系——初始化主题偏好运行时（背景/配色/状态栏/字体）
            com.melodyflow.app.glass.operit.ThemePrefsStore.init(applicationContext)
            // V26 全局字体：设置→字体 切换后全 App（玻璃 UI 所有文本）即时生效
            ProvideGlobalFont {
                ProvideLiquidGlass {
                    GlassThemeRoot(injected, injectedVibrant)
                }
            }
        }
        // 链接式一起听：冷启动若由 melodyflow://listen 深链拉起，自动弹出邀请
        handleListenInvite(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 应用已在运行（singleTop）时被深链再次拉起
        handleListenInvite(intent)
    }

    /** 回程转场播完后收起共享元素锚点（延迟见 [onResume] 注释）。 */
    private val hideCoverAnchor = Runnable { coverAnchor?.visibility = android.view.View.INVISIBLE }

    override fun onResume() {
        super.onResume()
        // 剪贴板兜底：好友复制链接后手动打开软件，自动检测并弹出一起听邀请
        checkClipboardForListenLink()
        // B4：共享元素锚点只在「发起转场的那一刻」与「回程 morph 播放期间」需要可见；
        // 其余时间收起，否则它会长期压在 Compose 迷你播放器之上（抽屉/浮层打开时会露出错误层级）。
        // **必须延迟收起**：从播放页返回时，系统要以本锚点为**目标**播放 sharedElementReturnTransition
        // （全屏封面 morph 回迷你条）；若在 onResume 立刻置 INVISIBLE，morph 目标会消失 → 封面凭空不见。
        // 延迟时长覆盖一次回程转场（MfMotion.D_REVEAL=400ms）+ 余量。
        coverAnchor?.let { anchor ->
            anchor.removeCallbacks(hideCoverAnchor)
            anchor.postDelayed(hideCoverAnchor, 450L)
        }
    }

    // 玻璃壳是「音乐驱动视觉」的前台消费者：迷你播放器真实频谱 + 动态渐变背景都读引擎数据。
    // 引用计数**必须与 onStart/onStop 配对**（框架保证成对）；若写在 onResume/onStop，
    // 被对话框或其他页面覆盖时 onResume 会多触发一次，refCount 只增不减 → 后台不空转的红线被击穿。
    // 与 PlayerActivity 共享持有权，最后一个持有者 onStop 才真正 stop()。见 BUG-VIZ-01。
    override fun onStart() {
        super.onStart()
        com.melodyflow.app.audio.MusicVisualizerEngine.acquire()
    }

    override fun onStop() {
        super.onStop()
        com.melodyflow.app.audio.MusicVisualizerEngine.release()
    }

    // ==================================================================
    // B4 · L2 真·共享元素转场：mini 封面 → 全屏封面（展开方向）
    // ==================================================================

    /**
     * 与 Compose 迷你播放器封面**等位**的锚点 View（挂在 `android.R.id.content` 上，天然位于 Compose 之上）。
     *
     * 为什么需要它：迷你播放器是 Compose 画的（[com.melodyflow.app.glass.MiniPlayerBar] 里的 NetCover），
     * 而系统的 `makeSceneTransitionAnimation` 只认**原生 View** 的 `transitionName` —— Compose 没有对应公开 API。
     * 于是本 Activity 维护一个"影子锚点"：位置 / 尺寸 / 位图始终跟随 Compose 侧上报的 mini 封面矩形，
     * 平时 `INVISIBLE`，只在发起共享元素转场前后短暂可见，供系统快照。
     *
     * 与其它两条"播放器展开"路径的分工（三者互不叠加）：
     *   · **手势跟手**：`PlayerExpandOverlay`（Compose，拖拽期间逐帧预览）；
     *   · **mini 点击**：本锚点 + 系统共享元素（框架 ChangeBounds morph）；
     *   · **列表行点击**：`SharedCoverBridge` + `PlayerActivity.playSharedCoverTransitionIfNeeded`（手写补间，Compose 行内无原生 View 可挂）。
     */
    private var coverAnchor: android.widget.ImageView? = null
    private var coverAnchorUrl: String? = null

    /** 锚点是否已同步到有效封面（无歌 / 无封面 URL 时为 false，此时不参与共享元素转场） */
    private var coverAnchorReady = false

    /** 迷你播放器封面在 [MiniPlayerBar] 内的布局常量 —— **与 GlassHomeScreen.MiniPlayerBar 保持同步** */
    private val MINI_COVER_DP = 42
    private val MINI_COVER_PAD_START_DP = 6

    private fun ensureCoverAnchor(): android.widget.ImageView {
        coverAnchor?.let { return it }
        val container = findViewById<android.view.ViewGroup>(android.R.id.content)
        val iv = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            transitionName = MfPageTransitions.TRANSITION_NAME_COVER
            visibility = android.view.View.INVISIBLE
            // 圆形裁切：与 Compose 侧 NetCover(cornerShape = CircleShape) 同形，
            // 这样 morph 起点看起来就是迷你播放器上的那个圆封面。
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                // 兜底色 = 品牌紫令牌（封面未加载完时的身份色，与 NetCover 占位一致）
                setColor(androidx.core.content.ContextCompat.getColor(this@GlassHomeActivity, R.color.mf_brand))
            }
            clipToOutline = true
        }
        container.addView(iv, android.widget.FrameLayout.LayoutParams(0, 0))
        coverAnchor = iv
        return iv
    }

    /**
     * 把锚点对齐到 Compose 上报的迷你播放器矩形（**窗口坐标**）。
     *
     * @param barRect `MiniPlayerBar` 整条的窗口坐标矩形（由 `onLayoutRect` 上报，localToWindow）
     * @param coverUrl 当前封面 URL；为 null/空 ⇒ 锚点收起且不参与转场
     */
    private fun syncMiniCoverAnchor(barRect: android.graphics.Rect, coverUrl: String?) {
        if (coverUrl.isNullOrBlank()) {
            coverAnchorReady = false
            coverAnchorUrl = null
            coverAnchor?.visibility = android.view.View.INVISIBLE
            return
        }
        val iv = ensureCoverAnchor()
        val d = resources.displayMetrics.density
        val size = (MINI_COVER_DP * d).toInt()
        val padStart = (MINI_COVER_PAD_START_DP * d).toInt()
        val left = barRect.left + padStart
        val top = barRect.top + (barRect.height() - size) / 2

        val base = IntArray(2)
        findViewById<android.view.View>(android.R.id.content).getLocationInWindow(base)

        val lp = iv.layoutParams as android.widget.FrameLayout.LayoutParams
        if (lp.width != size || lp.height != size) {
            lp.width = size
            lp.height = size
            iv.layoutParams = lp
        }
        iv.x = (left - base[0]).toFloat()
        iv.y = (top - base[1]).toFloat()

        if (coverAnchorUrl != coverUrl) {
            coverAnchorUrl = coverUrl
            com.bumptech.glide.Glide.with(this).load(coverUrl).centerCrop().into(iv)
        }
        coverAnchorReady = true
    }

    /**
     * 打开全屏播放器（**唯一入口**）。有可用封面锚点时走系统共享元素转场，否则退化为普通启动。
     *
     * 主链路优先：任何转场异常都被吞掉并回落到 `startActivity`，绝不让"打开播放页"失败。
     */
    private fun openPlayer(song: Song) {
        val intent = Intent(this, com.melodyflow.app.ui.PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra(MfPageTransitions.EXTRA_SHARED_ENTER, true)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val anchor = coverAnchor
        // app 内封面补间（**不用系统共享元素**）：把迷你条封面的屏幕矩形交给 SharedCoverBridge，
        // 由 PlayerActivity 用 ValueAnimator 播放"同一张封面"飞入全屏的补间。
        // 为什么弃用 makeSceneTransitionAnimation：系统转场由 Shell 执行、吃**设备**的 window/
        // transition_animation_scale，设备一开「移除动画」整段消失；app 内补间不受设备设置影响。
        if (anchor != null && coverAnchorReady && anchor.width > 0 && anchor.height > 0 &&
            !coverAnchorUrl.isNullOrBlank()
        ) {
            // 需要真实坐标 —— 锚点平时 INVISIBLE 仍有布局，可直接取屏坐标。
            anchor.visibility = android.view.View.VISIBLE
            val loc = IntArray(2)
            anchor.getLocationOnScreen(loc)
            com.melodyflow.app.anim.SharedCoverBridge.set(
                coverAnchorUrl,
                android.graphics.Rect(loc[0], loc[1], loc[0] + anchor.width, loc[1] + anchor.height)
            )
        }
        startActivity(intent)
    }

    /**
     * 解析 melodyflow://listen 深链，弹出「好友邀请你一起听」邀请框。
     * 点「立即一起听」即把该歌曲载入播放器（各自从自己音源播放同一首，即链接式一起听）。
     */
    private fun handleListenInvite(intent: Intent?) {
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        if (uri.scheme != "melodyflow" || uri.host != "listen") return
        val songId = uri.getQueryParameter("song") ?: return
        val name = uri.getQueryParameter("name")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) } ?: ""
        val artist = uri.getQueryParameter("artist")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) } ?: ""
        val src = uri.getQueryParameter("src") ?: "netease"
        val mid = uri.getQueryParameter("mid")
        // 延迟弹窗，等首页 Compose 挂载完成，避免遮挡启动动画
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            showListenInviteDialog(songId, name, artist, src, mid, fromClipboard = false)
        }, 400L)
    }

    private fun checkClipboardForListenLink() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 12+ 后台读剪贴板受限；前台 onResume 可读，由系统提示「已粘贴」
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = runCatching { cm.primaryClip }.getOrNull() ?: return
        if (clip.itemCount <= 0) return
        val text = clip.getItemAt(0)?.text?.toString() ?: return
        val marker = "melodyflow://listen"
        val idx = text.indexOf(marker)
        if (idx < 0) return
        val tail = text.substring(idx)
        val uri = runCatching { Uri.parse(tail.substringBefore(" ").substringBefore("\n")) }.getOrNull() ?: return
        if (uri.scheme != "melodyflow" || uri.host != "listen") return
        val songId = uri.getQueryParameter("song") ?: return
        val name = uri.getQueryParameter("name")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) } ?: ""
        val artist = uri.getQueryParameter("artist")?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) } ?: ""
        val src = uri.getQueryParameter("src") ?: "netease"
        val mid = uri.getQueryParameter("mid")
        if (lastClipboardInvite == tail) return
        lastClipboardInvite = tail
        showListenInviteDialog(songId, name, artist, src, mid, fromClipboard = true)
    }

    private var lastClipboardInvite: String? = null

    private fun showListenInviteDialog(songId: String, name: String, artist: String, src: String, mid: String?, fromClipboard: Boolean) {
        val title = if (name.isBlank()) "好友邀请你一起听" else "好友邀请你一起听《$name》"
        val msg = buildString {
            if (artist.isNotBlank()) append("演唱：$artist\n")
            append(if (fromClipboard) "检测到一起听链接，是否现在一起听？" else "是否现在和好友一起听这首歌？")
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton("立即一起听") { _, _ ->
                val song = Song(id = songId, name = name, artist = artist, album = "", pic = "", source = src, mid = mid)
                (application as com.melodyflow.app.MelodyFlowApp).repository.setPendingPlaylist(listOf(song))
                startActivity(Intent(this, com.melodyflow.app.ui.PlayerActivity::class.java).apply {
                    putExtra("song", song)
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }
            .setNegativeButton("稍后", null)
            .show()
    }

    /**
     * 2026-09-23 跟 Operit：主题/背景根。
     * 承载「背景状态 + 默认壁纸」并交给 [OperitTheme]（其内部把背景放进 layerBackdrop 捕获层，
     * 内容作为并列兄弟 → 玻璃卡采样真实背景，无递归）。对应 Operit Theme.kt 的根接线。
     */
    @Composable
    private fun GlassThemeRoot(
        injected: android.graphics.Bitmap?,
        injectedVibrant: android.graphics.Bitmap?
    ) {
        var custom by remember { mutableStateOf(injected) }
        var customVibrant by remember { mutableStateOf(injectedVibrant) }
        // BUG-02：背景模糊强度——由「外观」页滑块驱动，经 onBgBlurChanged 更新后重建背景
        var bgBlurPx by remember { mutableStateOf(getBgBlurPx(this@GlassHomeActivity)) }
        // ponytail: 外观页/相册选择即时切换背景——通过静态回调把新 Bitmap 贴合到 custom 状态，触发背景重组
        DisposableEffect(Unit) {
            onPendingCustomBackgroundChanged = {
                // 选渐变/自定义图时清掉鲜艳图源，二者互斥
                customVibrant = null
                custom = pendingCustomBackground
            }
            onPendingVibrantBackgroundChanged = {
                // 选图片预设时清掉渐变/自定义图，二者互斥
                custom = null
                customVibrant = pendingVibrantBackground
            }
            onBgBlurChanged = { px -> bgBlurPx = px }
            onDispose {
                onPendingCustomBackgroundChanged = null
                onPendingVibrantBackgroundChanged = null
                onBgBlurChanged = null
            }
        }
        // 背景两件套：清晰底图 + 预模糊（玻璃卡 / 浮层共用的采样源）。
        // 2026-09-28：默认壁纸（蓝夜钢琴 jpg）已退役，默认背景 = `source = null` 的
        // **极浅冷白渐变**（纯代码绘制，零解码零 IO）。详见 GlassTheme.kt 顶部说明。
        // ① 首帧兜底 backdrop = 默认渐变那份。它已被 MelodyFlowApp 启动时预热 → 命中缓存 → **同步就有值**，
        //    因此 Compose 第一帧就能画出真实背景，不会露出 fallbackBaseColor 纯色。
        val baseBackdrop = rememberGlassBackdrop(
            source = null,
            vibrant = false,
            blurPx = bgBlurPx
        )
        // ② 用户实际想要的背景（自定义图 / 鲜艳预设 / 默认渐变）。自定义源的两件套是**异步**生成的。
        val wantedSource = customVibrant ?: custom
        val activeBackdrop = rememberGlassBackdrop(
            source = wantedSource,
            vibrant = customVibrant != null,
            blurPx = bgBlurPx
        )
        // ③ 异步未就绪时先用兜底那份顶住 —— 否则自定义/预设背景用户会看到
        //    「开屏壁纸 → 纯色 → 自定义背景」的闪屏（用户明确反馈"自定义背景后频繁闪屏"）。
        val backdrop = activeBackdrop ?: baseBackdrop
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
            com.melodyflow.app.glass.operit.OperitTheme(
                // 兜底色：冷启动 backdrop 位图未就绪时留在屏幕上的底色。
                // 2026-09-28：改为与默认背景同源的浅色（见 GlassTokens.BackdropFallback）——
                // 背景已变浅，再用深色兜底会造出「深蓝一闪再变浅」，故同步改浅。
                fallbackBaseColor = GlassTokens.BackdropFallback,
                backgroundContent = {
                    // ① 捕获层 = **预模糊磨砂源**：玻璃卡 drawBackdrop 采样的就是这一层。
                    //    整屏只做一次 CPU 模糊（GlassBackdrop.blurSmall），GPU 侧零逐卡 blur，
                    //    这是"同屏 10+ 张磨砂卡仍能守住帧预算"的关键。
                    backdrop?.blurSmall?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    MfDynamicBackground(
                        coverUrl = null,
                        modifier = Modifier.fillMaxSize(),
                        enabled = false
                    )
                }
            ) {
                // ② 内容层最底：**锐利壁纸**（可见）。刻意不进捕获层——
                //    这样壁纸保持清晰，而玻璃卡采到的是上面那份磨砂源，二者各司其职。
                backdrop?.base?.let { bmp ->
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                GlassRootContent()
            }
        }
    }

    @Composable
    private fun GlassRootContent() {
            run {
            var route by remember { mutableStateOf<GlassRoute>(GlassRoute.Home) }
            var inSongList by remember { mutableStateOf(false) }
            var pendingChart by remember { mutableStateOf<Chart?>(null) }
            // 自建歌单详情（2026-09-25）：与 pendingChart 同构，但指向本地歌单（Compose 版详情页）
            var pendingPlaylist by remember { mutableStateOf<PlaylistEntity?>(null) }
            // ponytail: 用真正的返回栈替代单层 subPage——settings/about 等子页再 push 时不再顶掉上级，
            // 硬件 BACK 逐级弹回，不会出现"退过头 / 多按几下突然退出"的说不清 bug。
            val backStack = remember { mutableStateListOf<String>() }
            fun pushSub(p: String) { backStack.add(p) }
            fun popSub() { backStack.removeLastOrNull() }
            var drawerOpen by remember { mutableStateOf(false) }

            // 2026-09-13 横屏批次：横屏走「左 Tab 竖栏 + 右侧抽屉」全局导航（定稿原型 v5），
            // 竖屏维持「底部三 Tab + 左抽屉」。旋转时 LocalConfiguration 触发重组自动切换。
            val landscape = isLandscape()

            // ponytail: 系统返回键逐级弹栈（抽屉→二级页→歌单→回主页），而非一键退出整个 Activity；
            // 仅在"还能再退"时拦截返回键，退到主页后再按返回才走系统默认退出。
            val canGoBack = drawerOpen || backStack.isNotEmpty() || inSongList || pendingPlaylist != null || route != GlassRoute.Home
            BackHandler(enabled = canGoBack) {
                when {
                    drawerOpen -> drawerOpen = false
                    // 自建歌单详情是**最上层**：先于二级页返回栈弹出，否则在「我的歌单」里点歌单后
                    // 返回键会把二级页弹掉、详情反被留下（与下面 songlist 同一个坑）。
                    pendingPlaylist != null -> pendingPlaylist = null
                    // BUGFIX-2(2026-09-13)：歌单详情必须先于二级页返回栈——否则在「我的歌单」等
                    // 二级页内点歌单时返回键先弹二级页、详情被吞，出现"点按卡住、退出后才进详情"。
                    inSongList -> { inSongList = false; pendingChart = null }
                    backStack.isNotEmpty() -> popSub()
                    else -> route = GlassRoute.Home
                }
            }

            // 固定底部浮层数据源：绑定已运行的 MusicService，有当前歌曲才显示 MiniPlayer
            val scope = rememberCoroutineScope()
            var currentSong by remember { mutableStateOf<Song?>(null) }
            var miniPlaying by remember { mutableStateOf(false) }
            // Phase 4：MiniPlayer→FullPlayer 连续手势状态
            var miniRect by remember { mutableStateOf<Rect?>(null) }
            var expandProgress by remember { mutableFloatStateOf(0f) }
            var isExpanding by remember { mutableStateOf(false) }
            // Phase 11：overlay 可见性独立于逐帧变化的 expandProgress，避免拖拽期逐帧重组宿主
            var overlayVisible by remember { mutableStateOf(false) }

            // B4：把 Compose 侧的 mini 封面矩形 + 当前封面 URL 同步给原生"影子锚点"View。
            // 锚点平时不可见，仅在 openPlayer() 发起共享元素转场前后短暂可见 —— 见 syncMiniCoverAnchor 注释。
            LaunchedEffect(miniRect, currentSong) {
                val r = miniRect
                if (r == null) {
                    syncMiniCoverAnchor(android.graphics.Rect(), null)
                } else {
                    syncMiniCoverAnchor(
                        android.graphics.Rect(
                            r.left.roundToInt(), r.top.roundToInt(),
                            r.right.roundToInt(), r.bottom.roundToInt()
                        ),
                        currentSong?.getCoverUrl()
                    )
                }
            }
            // 打开全屏播放器：展示当前歌，不重建队列（否则丢歌单/回0:00——PLAYER-R2 bug）
            // B4：统一走 [openPlayer] —— 内部按锚点可用性决定是否使用系统共享元素转场
            val launchPlayer: () -> Unit = {
                currentSong?.let { s -> openPlayer(s) }
            }
            DisposableEffect(Unit) {
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        val svc = (binder as? MusicService.LocalBinder)?.getService() ?: return
                        scope.launch { svc.currentSongFlow.collect { currentSong = it } }
                        scope.launch { svc.isPlayingFlow.collect { miniPlaying = it } }
                    }
                    override fun onServiceDisconnected(name: ComponentName?) {}
                }
                val appCtx = this@GlassHomeActivity.applicationContext
                val intent = Intent(appCtx, MusicService::class.java)
                // ponytail: BIND_AUTO_CREATE 兜底——服务未运行时也拉起，否则底部小播放器永远收不到 currentSong
                runCatching { appCtx.startService(intent) }
                runCatching { appCtx.bindService(intent, conn, Context.BIND_AUTO_CREATE) }
                onDispose { runCatching { appCtx.unbindService(conn) } }
            }

            // 各页面独立的滚动状态容器：存在 Activity 级，页面退出动画不会把它清掉，
            // 因此"切走再切回"仍停在原来的位置，不会出现"整页重新刷新"的观感。
            // V28 性能优化：同时容纳 ScrollState（旧 verticalScroll 页面）与 LazyListState（LazyColumn 页面）。
            val pageScrollStates = remember { mutableMapOf<String, Any>() }

            // 2026-09-23：背景 / 主题 / backdrop 已上移到 [GlassThemeRoot] + [OperitTheme]
            // （照 Operit Theme.kt：背景层与内容层并列）。此处只保留玻璃环境 + 滚动状态 + 迷你播放器回调。

            // ponytail: 液态玻璃统一环境——设备分级(DeviceCapability) + GPU 预算。
            // 只在 Activity 根、且**进入 Compose 之前**建好,所有浮层(顶栏/底栏/MiniPlayer/FAB)共享一份,
            // 避免每个浮层各自创建 RenderEffect 句柄。
            val liquidGlass = rememberKTGlassEnvironment(this@GlassHomeActivity)

            CompositionLocalProvider(
                LocalKTGlass provides liquidGlass,
                LocalPageScrollStates provides pageScrollStates,
                LocalOpenMiniPlayer provides {
                    // ponytail: 小播放器点击只「打开」播放页，不重建队列——否则 listOf(当前歌)+clickIndex=0
                    // 会先 setPlaylist([当前歌]) 再 reset 进度，导致丢歌单/回到0:00（PLAYER-R2 bug）。
                    // 只带 song、不带 clickIndex：PlayerActivity 走「展示当前歌」分支，保留服务端队列与进度。
                    // B4：这里正是"播放器展开"的正门 —— 走系统共享元素转场（mini 圆封面 → 全屏封面 morph）。
                    currentSong?.let { s -> openPlayer(s) }
                }
            ) {
                // 内容层：背景由 [OperitTheme] 的 layerBackdrop 层承载（并列兄弟语义），此处仅内容。
                Box(Modifier.fillMaxSize()) {

            val tabSelected: (Int) -> Unit = {
                route = when (it) {
                    0 -> GlassRoute.Home
                    1 -> GlassRoute.Search
                    else -> GlassRoute.Library
                }
                inSongList = false
                pendingChart = null
                pendingPlaylist = null
                backStack.clear()
            }

            // 抽屉打开时主页退让：缩小 + 平移，明确"主页被推到后面"的层次关系
            // （竖屏抽屉在左→主页右移让位；横屏抽屉在右→主页左移让位）
            val drawerP by animateFloatAsState(
                targetValue = if (drawerOpen) 1f else 0f,
                animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                label = "pageRecede"
            )
            val density = LocalDensity.current
            val recedeShiftPx = remember(density) {
                with(density) { GlassTokens.DrawerPageShiftPx.dp.toPx() }
            }
            // #31 修复：enableEdgeToEdge 下内容会铺到系统导航栏底部，而底部浮层没有避让 →
            // 竖屏三键导航时 Tab 的可点区与导航栏重叠（实测 44px），点 Tab 会落到导航栏的 HOME 键直接退桌面。
            // 只取 navigationBars 的 **bottom**：横屏导航栏在侧边时它出现在 left/right，
            // 若用 navigationBarsPadding() 会让浮层被左右挤压，故这里只避让底部。
            // 这个高度同时加到「页面内容层」与「底部浮层」→ 两者同步上移，内容与浮层的相对让位关系不变。
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            // 页面 key：切换动画由它驱动；页面内容也由它决定，
            // 保证"正在淡出的旧页面"仍然渲染旧内容，而不是瞬间变成新页面。
            val pageKey: String = when {
                // 自建歌单详情优先级最高：同样叠在二级页之上，且必须能在「我的歌单」页内被打开。
                pendingPlaylist != null -> "playlistdetail"
                // BUGFIX-2(2026-09-13)：inSongList 优先于 backStack——二级页（如「我的歌单」）内
                // 点歌单行时，若 backStack 优先则 pageKey 仍是 sub:xxx，点击被吞（卡住），
                // 按返回弹掉二级页后才突然进详情。歌单详情是叠在二级页之上的最上层页面。
                inSongList -> "songlist"
                backStack.isNotEmpty() -> "sub:${backStack.last()}"
                route == GlassRoute.Home -> "home"
                route == GlassRoute.Search -> "search"
                else -> "library"
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = 1f - (1f - GlassTokens.DrawerPageScale) * drawerP
                        scaleX = s
                        scaleY = s
                        translationX = recedeShiftPx * drawerP * (if (landscape) -1f else 1f)
                        if (drawerP > 0.01f) {
                            shape = RoundedCornerShape(GlassTokens.Radius.Block)
                            clip = true
                        } else {
                            shape = RectangleShape
                            clip = false
                        }
                    }
            ) {
                AnimatedContent(
                    targetState = pageKey,
                    transitionSpec = {
                        // 【横向推移】Tab 之间 / 二级页进出，一律左右滑动，不用上下滑动。
                        // 位移只取 32% 屏宽并叠加淡入淡出，观感接近 iOS push/pop，
                        // 不会像整屏位移那样显得"翻页很重"。
                        val dir = pageSlideDir(initialState, targetState)
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInHorizontally(tween(320, easing = FastOutSlowInEasing)) {
                                (it * 0.32f * dir).roundToInt()
                            }
                                ) togetherWith (fadeOut(tween(170, easing = LinearOutSlowInEasing)) +
                            slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) {
                                (-it * 0.32f * dir).roundToInt()
                            })
                    },
                    label = "glassPageSwitch"
                ) { key ->
                    // 每个页面（含正在淡出的旧页）都拿到**自己**的 key，
                    // 才能各自持有独立的滚动状态，不会互相串位。
                    CompositionLocalProvider(LocalPageKey provides key) {
                    // 横屏：页面内容区给左 Tab 竖栏/右缘抽屉把手让位
                    // （V28 修正：inset 加在页面层而非 recede Box——导航壳层/MiniPlayer/抽屉保持贴真实屏幕缘）
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(
                                start = if (landscape) LandscapeChrome.ContentStartInset else 0.dp,
                                end = if (landscape) LandscapeChrome.ContentEndInset else 0.dp,
                                // #31：内容层与底部浮层同步让开系统导航栏，
                                // 保证浮层上移后不会压住页面最后一行内容（各页 PageBottom 语义保持不变）。
                                bottom = navBottom
                            )
                    ) {
            when {
                key.startsWith("sub:") -> when (key.removePrefix("sub:")) {
                    "radio" -> GlassRadioDetailScreen(
                        mode = "roam",
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    // 2026-09-13 用户反馈：私人电台与漫游电台一致——先进详情页再播放
                    "radio_private" -> GlassRadioDetailScreen(
                        mode = "private",
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "favorites" -> GlassFavoritesScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "playlists" -> GlassPlaylistsScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() },
                        onOpenSongList = { pendingChart = it; inSongList = true },
                        onOpenPlaylistRoute = { pendingPlaylist = it }
                    )
                    "history" -> GlassHistoryScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "import" -> GlassImportScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "localsongs" -> GlassLocalSongsScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "cached" -> GlassCachedScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "downloads" -> GlassDownloadsScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "clouddrive" -> GlassCloudDriveScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "storage" -> GlassStorageScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "sources" -> GlassSourcesScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "connectivity" -> GlassConnectivityScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "performance" -> GlassPerformanceScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "bg" -> GlassBgScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "settings" -> GlassSettingsScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() },
                        onOpenSub = { pushSub(it) }
                    )
                    "about" -> GlassAboutScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() },
                        onOpenSub = { pushSub(it) }
                    )
                    "lansync" -> GlassLansyncScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "feedback" -> GlassFeedbackScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "credits" -> GlassCreditsScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    "songdetail" -> GlassSongDetailScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onBack = { popSub() }
                    )
                    else -> GlassHomeScreen(
                        selectedTab = route.tabIndex,
                        onTabSelected = tabSelected,
                        onOpenSub = { pushSub(it) }
                    )
                }
                key == "playlistdetail" -> {
                    // pageKey 已保证 pendingPlaylist 非空；这里取对象本身（需要 id / name）
                    pendingPlaylist?.let { pl ->
                        GlassPlaylistDetailScreen(
                            playlistId = pl.id,
                            playlistTitle = pl.name,
                            selectedTab = route.tabIndex,
                            onTabSelected = tabSelected,
                            onBack = { pendingPlaylist = null }
                        )
                    }
                }
                key == "songlist" -> GlassSongListScreen(
                    chart = pendingChart,
                    selectedTab = route.tabIndex,
                    onTabSelected = tabSelected,
                    onBack = { inSongList = false }
                )
                key == "home" -> GlassHomeScreen(
                    selectedTab = route.tabIndex,
                    onTabSelected = tabSelected,
                    onOpenSub = { pushSub(it) },
                    onOpenDrawer = { android.util.Log.d("DrawerDBG", "home onOpenDrawer"); drawerOpen = true },
                    onOpenSongList = { pendingChart = it; inSongList = true }
                )
                key == "search" -> GlassSearchScreen(
                    selectedTab = route.tabIndex,
                    onTabSelected = tabSelected,
                    onOpenSongList = { pendingChart = it; inSongList = true }
                )
                key == "library" -> GlassLibraryScreen(
                    selectedTab = route.tabIndex,
                    onTabSelected = tabSelected,
                    onOpenSongList = { pendingChart = null; inSongList = true },
                    onOpenSub = { pushSub(it) },
                    onOpenPlaylistRoute = { pendingPlaylist = it },
                    onOpenDrawer = { drawerOpen = true }
                )
                }
                    } // 横屏内容 inset Box
                    }
            }

            // 固定底部浮层：MiniPlayer + 底部 Tab，全局只画一次，不随页面切换动
            // 横屏批次：Tab 由左侧竖栏接管，底部只留 MiniPlayer（居中悬浮）
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // #31：底部再让开系统导航栏高度（三键 47dp / 手势条更小），
                    // Tab 的点击区不再被导航栏吃掉（此前点 Tab 会误触系统 HOME 键退出应用）。
                    .padding(bottom = (if (landscape) 12.dp else 18.dp) + navBottom),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 当前有歌曲在播时才显示 MiniPlayer
                if (currentSong != null) {
                    // Phase 4：向上拖拽展开为全屏播放器（连续手势，progress 0~1 跟手）
                    // 量纲：540dp 满行程 → progress=1；松手 ≥0.5 提交进 PlayerActivity（SINGLE_TOP 无缝），
                    // <0.5 用 MfSprings.Lumber 回弹。progress 已下沉到 graphicsLayer（draw 相位），
                    // 拖拽期间不触发重组（Phase 11 性能优化，勿改回普通 Float 参数）。
                    Box(
                        modifier = Modifier
                            .pointerInput(Unit) {
                                // 量纲：540dp 拖满 → progress = 1（只算一次，避免每帧 toPx）
                                val distancePx = 540.dp.toPx()
                                // 松手速度追踪。此前项目里没有任何 VelocityTracker，收尾只能看位移，
                                // 快速轻扫（位移小、速度大）会被判成取消 —— 手感上就是"甩不动"。
                                val velocityTracker = VelocityTracker()
                                detectDragGestures(
                                    onDragStart = { isExpanding = true; overlayVisible = true },
                                    onDragEnd = {
                                        isExpanding = false
                                        // 松手速度（px/s）：向上拖为负，正是展开方向
                                        val vy = velocityTracker.calculateVelocity().y
                                        // 动量投射：把「速度还能带走的那一段」折算进判定，
                                        // 等效 Apple project(v, d)（系数见 MfMotion.MOMENTUM_PROJECTION）。
                                        // vy 为负（向上）时 -vy×k/distancePx 为正 → 进度变大。
                                        val projectedProgress =
                                            (expandProgress - vy * MfMotion.MOMENTUM_PROJECTION / distancePx)
                                                .coerceIn(0f, 1f)
                                        if (projectedProgress >= 0.5f) {
                                            // 提交：跳真实播放器（全屏态无缝）
                                            launchPlayer()
                                            expandProgress = 0f
                                            overlayVisible = false
                                        } else {
                                            // 回弹到 MiniPlayer。把手上速度交给弹簧（速度交接），
                                            // 向上甩动会先继续走一点再回，不会在松手那一刻被硬掐断。
                                            scope.launch {
                                                animate(
                                                    expandProgress,
                                                    0f,
                                                    initialVelocity = vy,
                                                    animationSpec = MfSprings.Lumber
                                                ) { v, _ -> expandProgress = v }
                                                overlayVisible = false
                                            }
                                        }
                                    },
                                    onDrag = { change, dragAmount ->
                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                        val delta = (-dragAmount.y / distancePx).coerceIn(-1f, 1f)
                                        expandProgress = (expandProgress + delta).coerceIn(0f, 1f)
                                    }
                                )
                            }
                    ) {
                        MiniPlayerBar(
                            song = currentSong,
                            isPlaying = miniPlaying,
                            onLayoutRect = { miniRect = it },
                            onClick = { launchPlayer() },
                            onTogglePlay = {
                                val appCtx = this@GlassHomeActivity.applicationContext
                                val pi = Intent(appCtx, MusicService::class.java).apply {
                                    action = MusicService.ACTION_PLAY_PAUSE
                                }
                                runCatching { appCtx.startService(pi) }
                            }
                        )
                    }
                    Spacer(Modifier.height(9.dp))
                }
                if (!landscape) {
                    BottomTabBar(selectedTab = route.tabIndex, onTabSelected = tabSelected)
                }
            }

            // 横屏全局导航层：左 Tab 竖栏 + 右缘抽屉把手（定稿原型 v5）
            if (landscape) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .statusBarsPadding()
                        .padding(start = 10.dp)
                ) {
                    LandscapeTabRail(selectedTab = route.tabIndex, onTabSelected = tabSelected)
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .statusBarsPadding()
                        // HandleEndMargin 让把手脱离 MIUI 右缘手势吞点区（贴边 10dp 整键点不开）
                        .padding(end = LandscapeChrome.HandleEndMargin)
                ) {
                    LandscapeDrawerHandle(onClick = {
                        android.util.Log.d("DrawerDBG", "landscape handle onClick fired")
                        drawerOpen = true
                    })
                }
            }

            // 玻璃抽屉（覆盖在最上层）：竖屏从左滑入，横屏从右滑入
            GlassDrawer(
                open = drawerOpen,
                onClose = { drawerOpen = false },
                onOpenSub = { pushSub(it) },
                fromEnd = landscape
            )

            // Phase 4：MiniPlayer→FullPlayer 连续手势预览浮层（最前层，覆盖抽屉之上）
            PlayerExpandOverlay(
                visible = overlayVisible,
                progress = { expandProgress },
                song = currentSong,
                isPlaying = miniPlaying,
                miniRect = miniRect,
                onTogglePlay = {
                    val appCtx = this@GlassHomeActivity.applicationContext
                    val pi = Intent(appCtx, MusicService::class.java).apply {
                        action = MusicService.ACTION_PLAY_PAUSE
                    }
                    runCatching { appCtx.startService(pi) }
                }
            )

            // ponytail: 新装 / 版本更新后弹一次渲染能力检测引导（可跳过，每版本仅一次）
            GlassCapabilityGate(context = this@GlassHomeActivity, versionCode = BuildConfig.VERSION_CODE)
                }
                }
            }
        }
    }

    // 2026-09-28：默认壁纸（蓝夜钢琴 jpg）已退役 —— 默认背景改为
    // GlassBackdrop.renderGradientBackdrop 的**极浅冷白渐变**（纯代码绘制，零解码零 IO）。
    // 原先上收到 GlassTheme.kt 的 `rememberDefaultWallpaper()` 进程级单例解码块已随之整块删除；
    // 现在主页与老层页面（GlassActivityRoot）统一以 `source = null` 表示「默认背景」，无需任何解码。
}

/** 玻璃体系主路由：决定底部三 Tab 与二级页的切换 */
sealed class GlassRoute(val tabIndex: Int) {
    object Home : GlassRoute(0)
    object Search : GlassRoute(1)
    object Library : GlassRoute(2)
}
