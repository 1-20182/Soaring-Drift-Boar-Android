package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.AttributeSet
import android.net.Uri
import android.view.Surface
import android.view.TextureView

/**
 * 视频动态背景（spec: player-easter-egg-aimisi-video）。
 *
 * TextureView + MediaPlayer 静音循环播放本地 MP4，替代 GLSL shader 降低 GPU 开销。
 * 全屏 fitXY 拉伸——视频已裁剪为 9:16，TextureView 默认行为将 buffer 拉伸填满 View。
 *
 * ponytail: 不设 setTransform——TextureView 默认 fitXY，手动 Matrix 反而导致缩放错误。
 * （回退自双层 CONTAIN/COVER 自适应版：其无法完整显示，回归本基线可完整铺满。）
 * PlayerBackground 8 方法中仅 setPlaying 有效，其余 no-op。
 */
class VideoBackgroundView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : TextureView(context, attrs), PlayerBackground {

    private var mediaPlayer: MediaPlayer? = null
    private var videoUri: Uri? = null
    private var isActivityPaused = false
    private var wantPlaying = true
    // H4: 标记 MediaPlayer 是否已完成 prepare，避免在 Preparing 状态调用 start() 抛 IllegalStateException。
    @Volatile private var isPrepared = false
    // ponytail: 标记已主动销毁——防止 onSurfaceTextureDestroyed 在 super.onDestroy 拆 View 树时重复 release。
    @Volatile private var destroyed = false

    init {
        surfaceTextureListener = object : SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                startVideo(surface)
            }
            // CQ-2: 旋转/窗口尺寸变化时 SurfaceTexture 被重建但尺寸变更；若当前未渲染则重绑。
            // 原来空实现导致旋转后 MediaPlayer 仍挂在旧 Surface 上 → 黑屏。重绑定走 startVideo(release+重建+repare)。
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                if (videoUri != null && !isPrepared) startVideo(surface)
            }
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                releasePlayer()
                return true
            }
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
    }

    fun setVideoUri(uri: Uri) {
        this.videoUri = uri
        // CQ-2: 消除 surfaceTexture!! 非空断言——surfaceTexture 在可用性回调前可能为 null
        val st = surfaceTexture
        if (st != null && isAvailable) startVideo(st)
    }

    private fun startVideo(surface: SurfaceTexture) {
        val uri = videoUri ?: return
        releasePlayer()
        isPrepared = false
        mediaPlayer = MediaPlayer().apply {
            // H3: 显式声明音频用途为 UNKNOWN，避免作为 music 流抢占音频焦点/音量路由。
            // 重压后视频已无音轨，此处做双保险。
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_UNKNOWN)
                    .setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN)
                    .build()
            )
            setSurface(Surface(surface))
            setDataSource(context, uri)
            setVolume(0f, 0f)
            isLooping = true
            setOnPreparedListener {
                isPrepared = true
                if (wantPlaying && !isActivityPaused && !destroyed) it.start()
            }
            setOnErrorListener { _, what, extra ->
                com.melodyflow.app.util.Logger.e("VideoBackground", "MediaPlayer error what=$what extra=$extra")
                true
            }
            prepareAsync()
        }
    }

    private fun releasePlayer() {
        mediaPlayer?.let { mp ->
            try { mp.stop() } catch (_: Exception) { }
            mp.release()
        }
        mediaPlayer = null
        isPrepared = false
    }

    /**
     * ponytail: Activity 销毁前显式调用。先标记 destroyed 阻止 prepareAsync 回调再 start，
     * 再 release MediaPlayer，避免 super.onDestroy 拆 View 树时 onSurfaceTextureDestroyed
     * 重复 release 或 prepareAsync 完成回调访问已释放播放器。
     */
    fun releaseForDestroy() {
        destroyed = true
        releasePlayer()
    }

    fun onActivityResume() {
        isActivityPaused = false
        // H4: 仅在已 prepared 时 start，并包 try-catch 兜底（切歌重建播放器时 prepare 尚未完成时可能被调用）。
        if (wantPlaying && isPrepared) {
            try { mediaPlayer?.start() } catch (_: IllegalStateException) { }
        }
    }

    fun onActivityPause() {
        isActivityPaused = true
        try { mediaPlayer?.pause() } catch (_: IllegalStateException) { }
    }

    // --- PlayerBackground 实现（仅 setPlaying 有效，其余 no-op）---

    override fun setPlaying(playing: Boolean) {
        wantPlaying = playing
        if (isActivityPaused) return
        // H4: prepare 未完成时不直接 start（留给 onPrepared 回调），完成后再 start；统一 try-catch 兜底。
        try {
            if (playing) {
                if (isPrepared) mediaPlayer?.start()
            } else {
                mediaPlayer?.pause()
            }
        } catch (_: IllegalStateException) { }
    }

    override fun setProgress(ratio: Float) {}
    override fun setTint(primary: Int, secondary: Int) {}
    override fun setCoverBitmap(bmp: Bitmap?) {}
    override fun setCoverBitmapClear(bmp: Bitmap?) {}
    override fun setDiscScale(scale: Float) {}
    override fun applyPreset(preset: VisualPreset) {}
}