package com.melodyflow.app.recognizer

import android.Manifest
import android.app.Application
import android.app.Dialog
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.melodyflow.app.ui.view.VinylLoadingView
import com.google.android.material.textview.MaterialTextView
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.anim.MfSheetDialog
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.data.SourcePrefs
import com.melodyflow.app.model.MusicSource
import com.melodyflow.app.model.MusicSourceManager
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.ui.anim.StaggerItemAnimator
import com.melodyflow.app.ui.view.lga.LgaMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 歌曲识别 Fragment。
 *
 * 显示录制按钮、进度指示、识别结果。
 * 需要 RECORD_AUDIO 权限，首次点击自动请求。
 */
class RecognizerFragment : BottomSheetDialogFragment() {

    private var tvTitle: MaterialTextView? = null
    private var tvStatus: MaterialTextView? = null
    private var tvCountdown: MaterialTextView? = null
    private var progressIndicator: VinylLoadingView? = null
    private var layoutResult: View? = null
    private var tvSongTitle: MaterialTextView? = null
    private var tvSongArtist: MaterialTextView? = null
    private var tvConfidence: MaterialTextView? = null
    private var tvPlayingState: MaterialTextView? = null
    private var tvCandidateHeader: MaterialTextView? = null
    private var rvCandidates: androidx.recyclerview.widget.RecyclerView? = null
    private lateinit var candidateAdapter: RecognizerCandidateAdapter
    private var btnRecognize: MaterialButton? = null
    private var btnRetry: MaterialButton? = null
    private var tvUsage: MaterialTextView? = null

    private val viewModel: RecognizerViewModel by viewModels()
    private var recognitionJob: Job? = null

    // ===== 后台播放（绑定 MusicService，不跳播放页，停留本面板） =====
    private var musicService: MusicService? = null
    private var serviceBound = false
    private var pendingSong: Song? = null
    private var pendingSongCandidateId: String? = null
    /** 已自动播放过的候选结果（避免 setState 重复触发自动播放） */
    private val autoPlayHandled = mutableSetOf<String>()
    /** 结果区是否已播放入场动画（避免每次状态刷新重复动画导致闪烁） */
    private var resultAnimated = false
    /** 候选列表指纹：仅在新一次识别结果变化时才重设列表（避免播放状态刷新重复入场动画） */
    private var lastCandidateKey: String? = null

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
            // 服务就绪后补放因未绑定而暂存的待播放歌曲
            pendingSong?.let { song ->
                val id = pendingSongCandidateId
                pendingSong = null
                pendingSongCandidateId = null
                musicService?.playSong(song)
                if (id != null) viewModel.markPlaying(id)
            }
            // 视图已存在且刚发生识别成功但还没自动播放时补触发
            maybeAutoPlayCurrent()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            serviceBound = false
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startRecognition()
        else Toast.makeText(requireContext(), "需要麦克风权限才能识别歌曲", Toast.LENGTH_SHORT).show()
    }

    /**
     * 三档主题（2026-10-29）：宿主 `WebPlayerActivity` 走「不重建」路线，
     * 运行中切档时它的 configuration 不会跟着变 → 弹窗主题与弹窗内控件会停在旧档位。
     * 这里把档位重新写进一个 configuration context，保证每次打开识曲都按**当前档位**取色
     * （玻璃卡 mf_glass_bg / 药丸 mf_surface_container_highest / 强调色 mf_primary）。
     */
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        MfSheetDialog(com.melodyflow.app.util.ThemeMode.wrap(requireContext()), theme)

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View? {
        // 同上：布局里的 @color 引用按档位重新解析，否则深色弹窗里会插入一张浅色玻璃卡
        val themed = inflater.cloneInContext(com.melodyflow.app.util.ThemeMode.wrap(requireContext()))
        // ponytail: 识别走 ACRCloud REST API（真实识别，非本地 demo 指纹库）
        val root = themed.inflate(R.layout.fragment_recognizer, container, false)
        bindViews(root)
        setupListeners()
        observeViewModel()
        viewModel.loadUsage()
        return root
    }

    override fun onStart() {
        super.onStart()
        bindMusicService()
    }

    override fun onStop() {
        super.onStop()
        unbindMusicService()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        unbindMusicService()
        viewModel.releaseCapture()
        recognitionJob?.cancel()
        recognitionJob = null
        autoPlayHandled.clear()
        resultAnimated = false
        lastCandidateKey = null
        tvTitle = null
        tvStatus = null
        tvCountdown = null
        progressIndicator = null
        layoutResult = null
        tvSongTitle = null
        tvSongArtist = null
        tvConfidence = null
        tvPlayingState = null
        tvCandidateHeader = null
        rvCandidates = null
        btnRecognize = null
        btnRetry = null
        tvUsage = null
    }

    private fun bindViews(root: View) {
        tvTitle = root.findViewById(R.id.tvTitle)
        tvStatus = root.findViewById(R.id.tvStatus)
        tvCountdown = root.findViewById(R.id.tvCountdown)
        progressIndicator = root.findViewById(R.id.progressIndicator)
        layoutResult = root.findViewById(R.id.layoutResult)
        tvSongTitle = root.findViewById(R.id.tvSongTitle)
        tvSongArtist = root.findViewById(R.id.tvSongArtist)
        tvConfidence = root.findViewById(R.id.tvConfidence)
        tvPlayingState = root.findViewById(R.id.tvPlayingState)
        tvCandidateHeader = root.findViewById(R.id.tvCandidateHeader)
        rvCandidates = root.findViewById(R.id.rvCandidates)
        btnRecognize = root.findViewById(R.id.btnRecognize)
        btnRetry = root.findViewById(R.id.btnRetry)
        tvUsage = root.findViewById(R.id.tvUsage)
        rvCandidates?.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(requireContext())
        // 与全局一致：候选列表逐项 slideUp+fade 错峰入场
        rvCandidates?.itemAnimator = StaggerItemAnimator()
    }

    private fun setupListeners() {
        candidateAdapter = RecognizerCandidateAdapter(onClick = { candidate ->
            playCandidate(candidate)
        })
        rvCandidates?.adapter = candidateAdapter

        btnRecognize?.setOnClickListener {
            if (ContextCompat.checkSelfPermission(
                    requireContext(), Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                startRecognition()
            } else {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        btnRetry?.setOnClickListener { resetUi() }
        // 与全局一致：按钮按压缩放反馈（尊重「减弱动效」）
        btnRecognize?.let { LgaMotion.attachPress(it) }
        btnRetry?.let { LgaMotion.attachPress(it) }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state -> renderState(state) }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.usage.collect { text ->
                    tvUsage?.text = text
                    tvUsage?.visibility =
                        if (text.isNullOrBlank()) View.GONE else View.VISIBLE
                }
            }
        }
    }

    private fun startRecognition() {
        recognitionJob?.cancel()
        viewModel.startRecognition()
    }

    private fun renderState(state: RecognizerUiState) {
        when (state) {
            is RecognizerUiState.Idle -> {
                btnRecognize?.isEnabled = true
                btnRetry?.visibility = View.GONE
                progressIndicator?.visibility = View.GONE
                tvCountdown?.visibility = View.GONE
                layoutResult?.visibility = View.GONE
                tvStatus?.text = "点击下方按钮开始识别"
                tvStatus?.visibility = View.VISIBLE
            }
            is RecognizerUiState.Recording -> {
                btnRecognize?.isEnabled = false
                btnRetry?.visibility = View.GONE
                progressIndicator?.visibility = View.VISIBLE
                tvCountdown?.visibility = View.VISIBLE
                layoutResult?.visibility = View.GONE
                tvStatus?.text = "正在录音…"
                tvStatus?.visibility = View.VISIBLE
                tvCountdown?.text = "${state.remainingSeconds}"
                pulseCountdown()
            }
            is RecognizerUiState.Processing -> {
                progressIndicator?.visibility = View.VISIBLE
                tvCountdown?.visibility = View.GONE
                layoutResult?.visibility = View.GONE
                tvStatus?.text = "正在识别…"
            }
            is RecognizerUiState.Success -> renderSuccess(state)
            is RecognizerUiState.Error -> {
                btnRecognize?.isEnabled = true
                btnRetry?.visibility = View.VISIBLE
                progressIndicator?.visibility = View.GONE
                tvCountdown?.visibility = View.GONE
                layoutResult?.visibility = View.GONE
                tvStatus?.text = state.message
                tvStatus?.visibility = View.VISIBLE
            }
        }
    }

    /** 渲染识别成功：顶部当前播放候选 + 下方候选列表；并自动播放最高分候选。 */
    private fun renderSuccess(state: RecognizerUiState.Success) {
        btnRecognize?.isEnabled = true
        btnRetry?.visibility = View.VISIBLE
        progressIndicator?.visibility = View.GONE
        tvCountdown?.visibility = View.GONE
        layoutResult?.visibility = View.VISIBLE
        tvStatus?.visibility = View.GONE

        // 结果首次出现时做一次入场动画（fade + slideUp + scale），与全局一致
        if (!resultAnimated) {
            resultAnimated = true
            layoutResult?.let { LgaMotion.enter(it, index = 0) }
        }

        // 顶部：当前展示候选（默认最高分首条）
        val display = state.displayCandidate
        tvSongTitle?.text = display?.title ?: "未知歌曲"
        tvSongArtist?.text = display?.artist ?: "未知歌手"
        tvConfidence?.text = display?.let { "准确度 ${(it.confidence * 100).toInt()}%" } ?: ""

        // 播放状态文案
        val searching = state.searchingCandidateId
        val playing = state.playingCandidateId
        tvPlayingState?.text = when {
            playing != null && playing == display?.songId -> "正在播放 ▶"
            searching != null -> "正在搜索可播放版本…"
            state.playError != null -> "暂未找到可播放版本，点击下方候选重试"
            else -> "已识别 · 即将自动播放最高分版本"
        }

        // 候选列表（含全部候选，当前播放高亮）
        if (state.candidates.size > 1) {
            tvCandidateHeader?.visibility = View.VISIBLE
            rvCandidates?.visibility = View.VISIBLE
        } else {
            tvCandidateHeader?.visibility = View.GONE
            rvCandidates?.visibility = View.GONE
        }
        candidateAdapter.playingId = playing
        candidateAdapter.searchingId = searching
        // 仅在新一次识别结果变化时重设列表（触发 stagger 入场），播放状态刷新不重设
        val key = state.candidates.joinToString("|") { it.songId }
        if (key != lastCandidateKey) {
            lastCandidateKey = key
            candidateAdapter.submit(state.candidates)
        }

        // 自动播放最高分候选（仅一次）
        maybeAutoPlayCurrent()
    }

    /** 自动播放当前最高分候选（尚未播放且未在解析时触发一次）。 */
    private fun maybeAutoPlayCurrent() {
        val cur = viewModel.state.value as? RecognizerUiState.Success ?: return
        val top = cur.candidates.firstOrNull() ?: return
        val id = top.songId
        // 已在播放/正在解析，或已处理过该候选，则跳过
        if (top.songId == cur.playingCandidateId) return
        if (top.songId == cur.searchingCandidateId) return
        if (id in autoPlayHandled) return
        autoPlayHandled.add(id)
        playCandidate(top)
    }

    /**
     * 按候选解析可播放版本并后台播放（不跳播放页，停留本面板）。
     * 解析失败时标记错误。
     */
    private fun playCandidate(candidate: RecognizerResult) {
        viewModel.markSearching(candidate.songId)
        viewModel.viewModelScope.launch {
            // 跨源版本已携带可播放 Song，直接播；ACRCloud 命中项再走跨源解析
            val song = candidate.playable ?: viewModel.resolvePlayableSong(candidate)
            if (song != null) {
                playSongInBackground(song, candidate.songId)
            } else {
                viewModel.markPlayError(candidate.songId, "未找到可播放版本")
            }
        }
    }

    /** 通过 MusicService 后台播放；若服务未绑定则暂存待服务就绪后播放。 */
    private fun playSongInBackground(song: Song, candidateId: String) {
        if (serviceBound && musicService != null) {
            musicService?.playSong(song)
            viewModel.markPlaying(candidateId)
        } else {
            pendingSong = song
            pendingSongCandidateId = candidateId
        }
    }

    private fun bindMusicService() {
        if (serviceBound || musicService != null) return
        try {
            requireContext().startService(Intent(requireContext(), MusicService::class.java))
            requireContext().bindService(
                Intent(requireContext(), MusicService::class.java),
                serviceConnection,
                android.content.Context.BIND_AUTO_CREATE
            )
        } catch (e: Exception) {
            Log.w("Recognizer", "绑定播放服务失败: ${e.message}")
        }
    }

    private fun unbindMusicService() {
        if (serviceBound) {
            serviceBound = false
            try { requireContext().unbindService(serviceConnection) } catch (e: Exception) {}
        }
        musicService = null
    }

    /** 倒计时数字跳动（scale 收缩→回弹），尊重「减弱动效」。 */
    private fun pulseCountdown() {
        val v = tvCountdown ?: return
        if (LgaMotion.loopMotionOff(v.context)) return
        v.animate().cancel()
        v.scaleX = 0.72f
        v.scaleY = 0.72f
        v.animate()
            .scaleX(1f).scaleY(1f)
            .setDuration(LgaMotion.DUR_MEDIUM)
            .setInterpolator(LgaMotion.springBouncy(v.context))
            .start()
    }

    private fun resetUi() {
        viewModel.reset()
        autoPlayHandled.clear()
        resultAnimated = false
        lastCandidateKey = null
    }
}

/**
 * 识别器 UI 状态密封类
 */
sealed class RecognizerUiState {
    data object Idle : RecognizerUiState()
    data class Recording(val remainingSeconds: Int) : RecognizerUiState()
    data object Processing : RecognizerUiState()

    /**
     * 识别成功。
     * @param candidates 全部候选（ACRCloud 命中，按 score 降序，首条最高分）
     * @param searchingCandidateId 正在跨源解析可播放版本的候选 id
     * @param playingCandidateId 已开始播放的候选 id
     * @param playError 解析/播放失败提示
     */
    data class Success(
        val candidates: List<RecognizerResult>,
        val searchingCandidateId: String? = null,
        val playingCandidateId: String? = null,
        val playError: String? = null
    ) : RecognizerUiState() {

        /** 当前展示 / 正在播放的候选（默认取最高分首条）。 */
        val displayCandidate: RecognizerResult?
            get() = candidates.firstOrNull { it.songId == playingCandidateId }
                ?: candidates.firstOrNull()
    }

    data class Error(val message: String) : RecognizerUiState()
}

/** ponytail: 跨源扩充的候选版本数量封顶，防超大列表拖慢渲染（升级路径见 collectPlayableVersions）。 */
private const val MAX_VERSION_CANDIDATES = 20

/**
 * 识别器 ViewModel。
 *
 * 由于录音需要 10 秒，内部使用 viewModelScope 管理协程生命周期，
 * 倒计时和录音并行运行，倒计时每秒更新 UI 状态。
 */
internal class RecognizerViewModel(application: Application) : AndroidViewModel(application) {

    private val _state = kotlinx.coroutines.flow.MutableStateFlow<RecognizerUiState>(RecognizerUiState.Idle)
    val state: kotlinx.coroutines.flow.StateFlow<RecognizerUiState> = _state

    // 用量显示（今日/本月请求次数），由 ACRCloud 控制台 day-stat 查询
    private val _usage = kotlinx.coroutines.flow.MutableStateFlow("")
    val usage: kotlinx.coroutines.flow.StateFlow<String> = _usage

    private val recognizer = SongRecognizer(getApplication<Application>())

    private val repository: MusicRepository
        get() = (getApplication<Application>() as MelodyFlowApp).repository

    private var recognitionJob: Job? = null
    private var audioCapture: AudioCapture? = null

    /** 拉取 ACRCloud API 用量并更新显示。 */
    fun loadUsage() {
        viewModelScope.launch {
            _usage.value = withContext(Dispatchers.IO) {
                AcrCloudClient(getApplication<Application>()).fetchUsage()
            }
        }
    }

    /** 开始识别（录音 + 倒计时 + 匹配）。不是 suspend 函数，内部启动协程。 */
    fun startRecognition() {
        recognitionJob?.cancel()
        audioCapture?.release()
        audioCapture = null
        recognitionJob = viewModelScope.launch {
            Log.d("RecognizerVM", "startRecognition → Recording(10)")
            _state.value = RecognizerUiState.Recording(10)

            // 倒计时和录音并行
            val countdownJob = launch {
                for (sec in 9 downTo 0) {
                    kotlinx.coroutines.delay(1000L)
                    _state.value = RecognizerUiState.Recording(sec)
                }
            }

            val capture = AudioCapture()
            audioCapture = capture
            val pcm = try {
                withContext(Dispatchers.IO) {
                    capture.record()
                }
            } catch (e: Exception) {
                audioCapture = null
                countdownJob.cancel()
                _state.value = RecognizerUiState.Error("录音失败: ${e.localizedMessage ?: "未知错误"}")
                return@launch
            }

            audioCapture = null
            countdownJob.cancel()
            processPcm(pcm)
        }
    }

    /** 立即释放麦克风并取消识别（关面板 / 重置 / ViewModel 销毁时调用）。 */
    fun releaseCapture() {
        Log.d(AudioCapture.TAG, "releaseCapture — job=${recognitionJob != null}, audioCapture=${audioCapture != null}")
        recognitionJob?.cancel()
        audioCapture?.release()
        audioCapture = null
    }

    private suspend fun processPcm(pcm: ShortArray) {
        Log.d("RecognizerVM", "processPcm → Processing")
        _state.value = RecognizerUiState.Processing

        val acrCandidates = recognizer.recognizeFromPcm(pcm)
        // 扩充候选：ACRCloud 对 10s 样本通常只给 1 首主歌，按「歌名+歌手」跨源再搜出
        // 该歌的多个可播放版本，便于识别不精准/想换版本时手动挑选。
        val candidates = if (acrCandidates.isEmpty()) {
            emptyList()
        } else {
            val versions = collectPlayableVersions(acrCandidates.first())
            (acrCandidates + versions).distinctBy { it.songId + "|" + it.source }
        }
        Log.d("RecognizerVM", "识别完成 acr=${acrCandidates.size} 总候选=${candidates.size} → ${if (candidates.isEmpty()) "Error(NO_MATCH)" else "Success"}")

        _state.value = if (candidates.isEmpty()) {
            RecognizerUiState.Error("未识别到匹配的歌曲，请重试")
        } else {
            RecognizerUiState.Success(candidates = candidates)
        }
        loadUsage() // 识别完成后刷新用量
    }

    /** 跨源扩充候选版本：按候选歌名+歌手在已启用源搜索，包装成可直接播放的候选行。 */
    private suspend fun collectPlayableVersions(candidate: RecognizerResult): List<RecognizerResult> =
        withContext(Dispatchers.IO) {
            val query = buildString {
                append(candidate.title)
                val artist = candidate.artist
                if (artist.isNotBlank() && artist != "未知歌手") append(' ').append(artist)
            }
            val app = getApplication<Application>()
            try {
                val enabled = SourcePrefs.getEnabledSources(app).toMutableSet()
                    .apply { add(MusicSource.NETEASE.server) }
                val srcs = MusicSourceManager.getVisibleSources().filter {
                    if (it == MusicSource.CUSTOM && MusicRepository.getCustomMetingUrl(app) == null) false
                    else it.server in enabled
                }
                val out = mutableListOf<RecognizerResult>()
                val seen = HashSet<String>()
                // CQ-27: 多源并发搜索，弱网下不再逐源串行排队；结果按源顺序合并去重，仍截断到 MAX_VERSION_CANDIDATES。
                coroutineScope {
                    val deferred = srcs.map { src -> async(Dispatchers.IO) { repository.search(query, src) } }
                    for ((src, d) in srcs.zip(deferred)) {
                        val data = (d.await() as? ApiResult.Success)?.data ?: emptyList()
                        for (song in data) {
                            if (song.name.isBlank()) continue
                            val key = "${song.name}|${song.artist}|${song.source}"
                            if (!seen.add(key)) continue
                            out += RecognizerResult(
                                songId = song.id,
                                title = song.name,
                                artist = song.artist,
                                confidence = 0f,
                                playable = song,
                                source = src.displayName
                            )
                        }
                        // ponytail: 候选数量封顶，避免超大列表拖慢渲染；升级路径：按相关度排序后截断到更优子集。
                        if (out.size >= MAX_VERSION_CANDIDATES) break
                    }
                }
                out
            } catch (e: Exception) {
                Log.e("RecognizerVM", "扩充候选版本失败: ${e.message}")
                emptyList()
            }
        }

    // ============ 播放（识别结果 → 自动搜索 → 应用内可播放版本） ============

    /**
     * 用候选的「歌曲名 + 歌手名」跨源搜索，返回应用内可播放的首条版本。
     * 聚合范围与顺序保持和搜索页一致（SourcePrefs 顺序 + 网易云兜底）。
     */
    suspend fun resolvePlayableSong(candidate: RecognizerResult): Song? = withContext(Dispatchers.IO) {
        val query = buildString {
            append(candidate.title)
            val artist = candidate.artist
            if (artist.isNotBlank() && artist != "未知歌手") append(' ').append(artist)
        }
        val app = getApplication<Application>()
        try {
            val enabled = SourcePrefs.getEnabledSources(app).toMutableSet()
                .apply { add(MusicSource.NETEASE.server) }
            val srcs = MusicSourceManager.getVisibleSources().filter {
                if (it == MusicSource.CUSTOM && MusicRepository.getCustomMetingUrl(app) == null) false
                else it.server in enabled
            }
            val perSrc = srcs.associate { src ->
                src.server to ((repository.search(query, src) as? ApiResult.Success)?.data ?: emptyList())
            }
            val ordered = SourcePrefs.getOrder(app).mapNotNull { perSrc[it] }.flatten()
            ordered.firstOrNull()
        } catch (e: Exception) {
            Log.e("RecognizerVM", "解析可播放版本失败: ${e.message}")
            null
        }
    }

    /** 标记某候选正在跨源解析。 */
    fun markSearching(candidateId: String) {
        updateSuccess { it.copy(searchingCandidateId = candidateId, playError = null) }
    }

    /** 标记某候选已开始播放。 */
    fun markPlaying(candidateId: String) {
        updateSuccess { it.copy(searchingCandidateId = null, playingCandidateId = candidateId, playError = null) }
    }

    /** 标记某候选解析/播放失败。 */
    fun markPlayError(candidateId: String, message: String) {
        updateSuccess { it.copy(searchingCandidateId = null, playError = message) }
    }

    private inline fun updateSuccess(transform: (RecognizerUiState.Success) -> RecognizerUiState.Success) {
        val cur = _state.value
        if (cur is RecognizerUiState.Success) _state.value = transform(cur)
    }

    fun reset() {
        releaseCapture()
        Log.d("RecognizerVM", "reset → Idle")
        _state.value = RecognizerUiState.Idle
    }

    override fun onCleared() {
        super.onCleared()
        releaseCapture()
    }
}