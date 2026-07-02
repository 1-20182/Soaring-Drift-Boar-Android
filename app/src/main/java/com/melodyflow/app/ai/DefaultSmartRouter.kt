package com.melodyflow.app.ai

import android.content.Context
import com.melodyflow.app.model.AIRecommendationRequest
import com.melodyflow.app.model.AIRecommendedSong
import com.melodyflow.app.model.Song
import com.melodyflow.app.recommendation.CandidateAligner
import com.melodyflow.app.recommendation.RecommendationMode
import com.melodyflow.app.recommendation.RecommendationResult
import com.melodyflow.app.service.AIService
import com.melodyflow.app.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/**
 * ponytail: SmartRouter 的最小可用实现。
 *
 * 路由决策（按优先级）：
 * 1. 云端 API（CLOUD_LLM）：用户在 AI 设置配置了 API 且 isEnabled → 调 AIService.getRecommendations()
 * 2. 本地 LLM（LOCAL_LLM）：模型已下载 → stub，返回空列表触发降级（待阶段 3-D 实现）
 * 3. 规则降级（RULE_FALLBACK）：从 repository 取榜单歌曲作为占位推荐
 *
 * 故意省略的复杂度（YAGNI）：
 * - 不实现 ONNX 嵌入路径：嵌入模型还未集成，等阶段 3-C 完成。
 * - 不缓存推荐结果：每次都重新请求。升级路径：加 RecommendationCacheManager（已有类）。
 *
 * 天花板：
 * - 云端 API 失败时直接降级到 RULE_FALLBACK，不重试。
 * - 端侧 LLM 路径返回空，相当于跳过。
 * - 没有网络状态监听，previewSource() 只基于 API 配置判断，不基于实时网络。
 */
class DefaultSmartRouter(
    private val context: Context
) : SmartRouter {

    // ponytail: 复用 MelodyFlowApp 的 repository 单例，避免新建 MusicRepository
    private val repository by lazy {
        (context.applicationContext as com.melodyflow.app.MelodyFlowApp).repository
    }

    // ponytail: 复用 v2.4.0 已有的 CandidateAligner（带测试），把 LLM 输出对齐到曲库可播放。
    // search/searchArtist 包一层 lambda 是因为 repo 函数有默认参数 source，方法引用类型不匹配。
    private val aligner by lazy {
        CandidateAligner(
            search = { q -> repository.search(q) },
            searchArtist = { q -> repository.searchArtist(q) }
        )
    }

    private val _userPreference = MutableStateFlow(UserPreference.FAST)
    override val userPreference: kotlinx.coroutines.flow.StateFlow<UserPreference> =
        _userPreference.asStateFlow()

    override fun setUserPreference(pref: UserPreference) {
        _userPreference.value = pref
    }

    override fun onNetworkStateChanged(isOnline: Boolean, isWifi: Boolean, isMetered: Boolean) {
        // ponytail: 当前阶段不基于网络状态动态切换，仅记录日志。
        // 升级路径：DATA_SAVER 偏好下，无 Wi-Fi 时强制走 LOCAL_LLM。
        Logger.d(TAG, "onNetworkStateChanged: online=$isOnline, wifi=$isWifi, metered=$isMetered")
    }

    override suspend fun previewSource(request: RecommendationRequest): RecommendationSource {
        val config = loadAIConfig()
        return when {
            config?.isEnabled == true && config.apiUrl.isNotBlank() &&
                    config.apiKey.isNotBlank() && config.model.isNotBlank() -> {
                RecommendationSource.CLOUD_LLM
            }
            isLocalLlmReady() -> RecommendationSource.LOCAL_LLM
            else -> RecommendationSource.RULE_FALLBACK
        }
    }

    override fun recommend(request: RecommendationRequest): Flow<RoutedRecommendation> = flow {
        val startTime = System.currentTimeMillis()
        val source = previewSource(request)

        val results = when (source) {
            RecommendationSource.CLOUD_LLM -> {
                val config = loadAIConfig()
                if (config == null) {
                    buildFallback(request, startTime, "AI config load failed")
                } else {
                    try {
                        val service = AIService(config)
                        val aiRequest = AIRecommendationRequest(
                            favoriteSongs = emptyList(),
                            recentHistory = emptyList(),
                            userPrompt = request.userPrompt,
                            limit = request.limit
                        )
                        val response = service.getRecommendations(aiRequest, request.mode)
                        val songs = response?.recommendations ?: emptyList()
                        if (songs.isEmpty()) {
                            buildFallback(request, startTime, "Cloud LLM returned empty")
                        } else {
                            // ponytail: LLM 输出仅含歌名/歌手，对齐曲库回填 songId/url/pic 让推荐可播放。
                            // 三级降级（歌名+歌手→仅歌名→仅歌手首首）+ 缺位补全（同歌手→风格）由 CandidateAligner 负责。
                            val aligned = aligner.align(songs, request.limit).aligned
                            if (aligned.isEmpty()) {
                                buildFallback(request, startTime, "CandidateAligner: 0 songs matched in library")
                            } else {
                                aligned.map { song ->
                                    RoutedRecommendation(
                                        result = song.toRecommendationResult(request.mode),
                                        source = RecommendationSource.CLOUD_LLM,
                                        latencyMs = System.currentTimeMillis() - startTime,
                                        fellBack = false
                                    )
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Logger.e(TAG, "Cloud LLM failed: ${e.message}", e)
                        buildFallback(request, startTime, "Cloud LLM failed: ${e.message}")
                    }
                }
            }
            RecommendationSource.LOCAL_LLM -> {
                // ponytail: 端侧 LLM 推理待阶段 3-D 实现，当前直接降级。
                buildFallback(request, startTime, "Local LLM not implemented yet")
            }
            RecommendationSource.ONNX_EMBEDDING -> {
                buildFallback(request, startTime, "ONNX embedding not integrated yet")
            }
            RecommendationSource.RULE_FALLBACK -> {
                buildFallback(request, startTime, null)
            }
        }

        results.forEach { emit(it) }
    }

    private suspend fun buildFallback(
        request: RecommendationRequest,
        startTime: Long,
        fallbackReason: String?
    ): List<RoutedRecommendation> {
        val charts = withContext(Dispatchers.IO) { repository.getCharts() }
        val firstChart = charts.firstOrNull() ?: return emptyList()
        val songs = withContext(Dispatchers.IO) {
            try {
                repository.getPlaylist(firstChart.id)
            } catch (e: Exception) {
                Logger.e(TAG, "Fallback playlist load failed: ${e.message}")
                emptyList()
            }
        }
        return songs.take(request.limit).map { song ->
            RoutedRecommendation(
                result = song.toRecommendationResult(request.mode),
                source = RecommendationSource.RULE_FALLBACK,
                latencyMs = System.currentTimeMillis() - startTime,
                fellBack = fallbackReason != null,
                fallbackReason = fallbackReason
            )
        }
    }

    private fun isLocalLlmReady(): Boolean {
        // ponytail: 检查默认 LLM 是否已下载。端侧推理待阶段 3-D 实现。
        val mgr = SimpleModelDownloadManager.getInstance(context)
        val defaultLlm = ModelCatalog.defaultLlm
        return kotlinx.coroutines.runBlocking { mgr.isDownloadedAndValid(defaultLlm.id) }
    }

    private suspend fun loadAIConfig(): com.melodyflow.app.model.AIConfig? {
        return withContext(Dispatchers.IO) {
            try {
                repository.getAIConfig()
            } catch (e: Exception) {
                Logger.e(TAG, "loadAIConfig failed: ${e.message}")
                null
            }
        }
    }

    private fun AIRecommendedSong.toRecommendationResult(mode: RecommendationMode): RecommendationResult {
        val reason = reason ?: when (mode) {
            RecommendationMode.DAILY -> "每日推荐"
            RecommendationMode.SIMILAR -> "相似歌曲"
            RecommendationMode.RADIO -> "场景电台"
        }
        return RecommendationResult(
            songId = songId ?: "",
            songName = songName,
            artist = artist,
            coverUrl = coverUrl ?: pic,
            reason = reason,
            score = 0.8f
        )
    }

    private fun Song.toRecommendationResult(mode: RecommendationMode): RecommendationResult {
        val reason = when (mode) {
            RecommendationMode.DAILY -> "每日推荐"
            RecommendationMode.SIMILAR -> "相似歌曲"
            RecommendationMode.RADIO -> "场景电台"
        }
        return RecommendationResult(
            songId = id,
            songName = name,
            artist = artist,
            coverUrl = getCoverUrl(),
            reason = reason,
            score = 0.6f
        )
    }

    companion object {
        private const val TAG = "DefaultSmartRouter"

        @Volatile
        private var instance: DefaultSmartRouter? = null

        fun getInstance(context: Context): DefaultSmartRouter {
            return instance ?: synchronized(this) {
                instance ?: DefaultSmartRouter(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }
}
