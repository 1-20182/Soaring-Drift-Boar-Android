package com.melodyflow.app.glass

import android.app.Application
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.db.HistoryEntity
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import com.melodyflow.app.recommend.DailyRecommendCoordinator
import com.melodyflow.app.util.EggModeManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Glass Music 2.0 · 首页状态层（规范 §十三：Composable→ViewModel→UseCase→Repository）。
 *
 * 数据拉取从 Composable 下沉到这里：Composable 只 collectAsStateWithLifecycle 消费，
 * 不再在重组里直接调用 Repository。渲染层保持原样，本步零视觉回归。
 */
class GlassHomeViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx get() = getApplication<MelodyFlowApp>()
    private val repository get() = ctx.repository

    private val _charts = MutableStateFlow<List<Chart>>(emptyList())
    val charts = _charts.asStateFlow()

    private val _wall = MutableStateFlow<List<Chart>>(emptyList())
    val wall = _wall.asStateFlow()

    private val _recent = MutableStateFlow<List<HistoryEntity>>(emptyList())
    val recent = _recent.asStateFlow()

    private val _dailySongs = MutableStateFlow<List<Song>>(emptyList())
    val dailySongs = _dailySongs.asStateFlow()

    var eggActive by mutableStateOf(EggModeManager.EggMode.NONE); private set
    var eggAsk by mutableStateOf<EggModeManager.EggMode?>(null); private set
    /**
     * 最近**检测到**的彩蛋模式（未必已激活）。
     * 2026-09-27：暴露成状态，让首页头像在"检测到但没进"时就露出表情包——
     * 这是用户手动呼出彩蛋的唯一可见入口（自动弹窗被 hasAsked 闸门压制后不能再无路可走）。
     */
    var eggDetected by mutableStateOf(EggModeManager.EggMode.NONE); private set

    init {
        // 冷启动输入保护：首批数据延后 300ms 起跑（与旧内联实现一致，避免首帧饿死输入走 input ANR）
        viewModelScope.launch {
            delay(300)
            launch {
                _charts.value = runCatching { repository.getCharts() }
                    .getOrDefault(emptyList()).take(4)
            }
            launch {
                val r = runCatching { repository.getHistoryOnce() }
                    .getOrDefault(emptyList()).take(8)
                _recent.value = r
                detectEgg(r)
            }
            launch {
                _dailySongs.value = runCatching { DailyRecommendCoordinator(ctx).fetchDaily(target = 8) }
                    .getOrDefault(emptyList())
            }
        }
        viewModelScope.launch { loadWall() }
    }

    private suspend fun loadWall() {
        _wall.value = runCatching {
            val pls = (repository.getRecommendPlaylists() as? ApiResult.Success<List<Chart>>)?.data ?: emptyList()
            if (pls.isNotEmpty()) pls else repository.getCharts()
        }.getOrDefault(emptyList()).take(6)
    }

    fun reloadWall() { viewModelScope.launch { loadWall() } }

    private suspend fun detectEgg(recent: List<HistoryEntity>) {
        // 先无条件同步已激活/已检测到的模式：原实现把这两个赋值放在 recent.isEmpty() 早退之后，
        // 历史为空时连"已激活的彩蛋"都读不回来。现移到早退之前。
        eggActive = EggModeManager.getActive(ctx)
        eggDetected = EggModeManager.getDetected(ctx)
        if (recent.isEmpty()) return
        val detected = runCatching { EggModeManager.detectFromHistory(recent.map { it.name to it.artist }) }
            .getOrDefault(EggModeManager.EggMode.NONE)
        if (detected != EggModeManager.EggMode.NONE) {
            EggModeManager.setDetected(ctx, detected)
            eggDetected = detected
            if (detected != eggActive && !EggModeManager.hasAsked(ctx, detected)) eggAsk = detected
        }
    }

    fun askEgg(mode: EggModeManager.EggMode) { eggAsk = mode }

    /**
     * 首页头像点击的**统一入口**（2026-09-27 修"彩蛋无法被正常触发"的最后一环）。
     *
     * 原实现由 UI 侧算 `d = eggDetected ?: eggActive`，两者皆空时什么都不派发 ——
     * 而 [detectEgg] 只在 ViewModel init 跑一次，**播放完鸣潮歌曲返回主页时检测结果是旧的**，
     * 于是"正在播放鸣潮的歌、点头像却毫无反应"，正是用户报的现象。
     *
     * 现在点击即**现场重扫一次播放历史**（刚播的歌已写入历史，必能被扫到），
     * 命中就弹询问层（手动点击 = 用户主动要求，**有意无视 hasAsked 闸门**），
     * 仍未命中则给 Toast 明确反馈，保证入口 100% 有响应、不存在点了没反应的死区。
     */
    fun onEggTap() {
        viewModelScope.launch {
            val r = runCatching { repository.getHistoryOnce() }.getOrDefault(emptyList())
            if (r.isNotEmpty()) {
                _recent.value = r
                detectEgg(r)
            } else {
                // 历史为空也要把已激活/已检测状态同步回来（与 detectEgg 的早退保护同口径）
                eggActive = EggModeManager.getActive(ctx)
                eggDetected = EggModeManager.getDetected(ctx)
            }
            val d = if (eggDetected != EggModeManager.EggMode.NONE) eggDetected else eggActive
            if (d != EggModeManager.EggMode.NONE) {
                askEgg(d)
            } else {
                Toast.makeText(
                    ctx,
                    "没检测到彩蛋曲目：先播放「鸣潮」或「卡拉彼丘」的歌，再回来点这里",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun onEggEnter(mode: EggModeManager.EggMode) {
        EggModeManager.setActive(ctx, mode)
        EggModeManager.markAsked(ctx, mode)
        EggModeManager.applyLauncherIcon(ctx, mode)
        eggActive = mode
        eggAsk = null
    }

    fun onEggExit() {
        EggModeManager.exitMode(ctx)
        eggActive = EggModeManager.EggMode.NONE
        eggAsk = null
    }

    fun onEggDismiss(mode: EggModeManager.EggMode) {
        EggModeManager.markAsked(ctx, mode)
        eggAsk = null
    }
}