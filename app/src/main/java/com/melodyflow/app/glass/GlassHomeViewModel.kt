package com.melodyflow.app.glass

import android.app.Application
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
        if (recent.isEmpty()) return
        eggActive = EggModeManager.getActive(ctx)
        val detected = runCatching { EggModeManager.detectFromHistory(recent.map { it.name to it.artist }) }
            .getOrDefault(EggModeManager.EggMode.NONE)
        if (detected != EggModeManager.EggMode.NONE) {
            EggModeManager.setDetected(ctx, detected)
            if (detected != eggActive && !EggModeManager.hasAsked(ctx, detected)) eggAsk = detected
        }
    }

    fun askEgg(mode: EggModeManager.EggMode) { eggAsk = mode }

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