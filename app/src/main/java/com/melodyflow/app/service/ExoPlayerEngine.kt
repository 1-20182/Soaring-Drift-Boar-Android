package com.melodyflow.app.service

import android.content.Context
import android.os.Build
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.melodyflow.app.audio.PcmAudioProcessor
import com.melodyflow.app.piano.audio.PianoCapture
import com.melodyflow.app.piano.audio.PianoCaptureProcessor

/**
 * MediaPlayer→ExoPlayer 移植的替身引擎：把 MediaPlayer 常用的播放表面（isPlaying /
 * start / pause / stop / reset / release / seekTo / currentPosition / duration /
 * setDataSource / prepare / onPrepared / onCompletion / onError / setAudioAttributes /
 * setPlaybackSpeed / setVolume / audioSessionId）原样暴露给 MusicService，从而把引擎
 * 适配集中在本类一处，MusicService 的业务逻辑（试听拒绝/跨源兜底/预加载/睡眠淡出）少改。
 *
 * 构造时把 [PcmAudioProcessor] 注入 DefaultAudioSink，解码后的 16-bit PCM 会被转发到
 * [PcmSource]，前台波形 View 由此拿到真实 PCM（不再用 Android Visualizer / 不申请录音权限）。
 *
 * ponytail(ceiling): media3 AudioAttributes.Builder 不暴露 setSpatializationType，空间音频
 * 特殊位无法透传，仅保留 usage/contentType 映射；系统 CONTENT_TYPE_MUSIC 仍触发杜比。
 */
class ExoPlayerEngine private constructor(
    val player: ExoPlayer,
    val audioSessionId: Int
) {

    // 业务回调（MediaPlayer 语义）：回调参数为引擎自身，`mediaPlayer === it` 的判等逻辑可复用
    var onPrepared: ((ExoPlayerEngine) -> Unit)? = null
    var onCompletion: ((ExoPlayerEngine) -> Unit)? = null
    var onError: ((engine: ExoPlayerEngine, what: Int, extra: Int) -> Boolean)? = null

    private var preparedFired = false
    private var itemAssigned = false

    // ---------- 播放表面（MediaPlayer 兼容） ----------

    val isPlaying: Boolean get() = try { player.isPlaying } catch (_: Exception) { false }
    val playbackState: Int get() = try { player.playbackState } catch (_: Exception) { Player.STATE_IDLE }

    val currentPosition: Int
        get() = try {
            player.currentPosition.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        } catch (_: Exception) { 0 }

    val duration: Int
        get() = try {
            val d = player.duration
            if (d == C.TIME_UNSET || d <= 0L) 0 else d.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        } catch (_: Exception) { 0 }

    fun setDataSource(path: String) = setMediaItem(MediaItem.fromUri(path))

    fun setDataSource(context: Context, uri: android.net.Uri) = setMediaItem(MediaItem.fromUri(uri))

    /**
     * 带 HTTP 头的 setDataSource（计划③ WebDAV Basic 鉴权）。
     * media3 1.4.1 的 [MediaItem.Builder] 不支持设置请求头，必须改用
     * [DefaultHttpDataSource.Factory.setDefaultRequestProperties] + [DefaultMediaSourceFactory]
     * 构建带鉴权头的 MediaSource 透传。header 为空时退化为普通 setMediaItem。
     */
    fun setDataSource(path: String, headers: Map<String, String>) {
        val item = MediaItem.fromUri(path)
        if (headers.isEmpty()) {
            setMediaItem(item)
            return
        }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
        val mediaSource = DefaultMediaSourceFactory(httpFactory).createMediaSource(item)
        itemAssigned = true
        preparedFired = false
        player.setMediaSource(mediaSource)
    }

    private fun setMediaItem(item: MediaItem) {
        itemAssigned = true
        preparedFired = false
        player.setMediaItem(item)
    }

    fun prepare() { player.prepare() }
    fun prepareAsync() = prepare()
    fun start() { player.play() }
    fun pause() { player.pause() }
    fun stop() { runCatching { player.stop() } }
    fun seekTo(ms: Int) { runCatching { player.seekTo(ms.toLong()) } }
    fun setPlaybackSpeed(speed: Float) { runCatching { player.setPlaybackSpeed(speed) } }
    fun setVolume(leftVol: Float, rightVol: Float) {
        runCatching { player.setVolume(leftVol.coerceIn(0f, 1f)) }
    }

    fun setAudioAttributes(attrs: android.media.AudioAttributes) {
        try {
            val b = AudioAttributes.Builder()
                .setUsage(attrs.usage)
                .setContentType(attrs.contentType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                b.setAllowedCapturePolicy(attrs.allowedCapturePolicy)
            }
            player.setAudioAttributes(b.build(), false)
        } catch (e: Exception) {
            android.util.Log.w("ExoPlayerEngine", "setAudioAttributes failed: ${e.message}")
        }
    }

    /** reset：停止并清空媒体项，回到可复用状态（等价 MediaPlayer.reset） */
    fun reset() {
        itemAssigned = false
        preparedFired = false
        runCatching { player.stop() }
        runCatching { player.clearMediaItems() }
    }

    /** release：终态释放，之后不可复用 */
    fun release() {
        onPrepared = null; onCompletion = null; onError = null
        runCatching { player.release() }
    }

    private fun wireListeners() {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        if (!preparedFired && itemAssigned) {
                            preparedFired = true
                            onPrepared?.invoke(this@ExoPlayerEngine)
                        }
                    }
                    Player.STATE_ENDED -> onCompletion?.invoke(this@ExoPlayerEngine)
                    else -> {}
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val (what, extra) = mapError(error.errorCode)
                onError?.invoke(this@ExoPlayerEngine, what, extra)
            }
        })
    }

    /** 把 media3 errorCode 映射回旧 MediaPlayer 语义，复用 MusicService 既有的瞬时错误重试逻辑 */
    private fun mapError(code: Int): Pair<Int, Int> = when (code) {
        PlaybackException.ERROR_CODE_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> 1 to -110
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        PlaybackException.ERROR_CODE_UNSPECIFIED -> 1 to -2147483648
        else -> (-38) to code
    }

    companion object {
        fun create(appContext: Context): ExoPlayerEngine {
            // PcmAudioProcessor 内部已把降采样后的 PCM 直接投递到 PcmSource；media3 1.4.x 已取消
            // buildAudioProcessors 扩展点，改为重写 buildAudioSink 在 DefaultAudioSink.Builder 上
            // setAudioProcessors 注入，其余默认参数与 DefaultRenderersFactory 一致。
            val pcmProcessor = PcmAudioProcessor()
            // AI 钢琴谱转录：追加连续 PCM 采集处理器（与波形处理器并存，二者皆透明透传）。
            // 取共享环形缓冲，供前台转录引擎读取；不持有 Context。
            val pianoProcessor = PianoCaptureProcessor(PianoCapture.get())
            val renderersFactory = object : DefaultRenderersFactory(appContext) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean
                ): AudioSink = DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(pcmProcessor, pianoProcessor))
                    .build()
            }
            val player = ExoPlayer.Builder(appContext)
                .setRenderersFactory(renderersFactory)
                .setWakeMode(C.WAKE_MODE_LOCAL)
                .setAudioAttributes(AudioAttributes.DEFAULT, false)
                .build()
            // 音频会话 ID 从 player 取（LoudnessEnhancer 据此绑定）；取不到回退随机值避免崩溃
            val sessionId: Int = runCatching { player.audioSessionId }
                .getOrElse { (System.currentTimeMillis() and 0xFFFFFF).toInt() }
            val engine = ExoPlayerEngine(player, sessionId)
            engine.wireListeners()
            return engine
        }
    }
}