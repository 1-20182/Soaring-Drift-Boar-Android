package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import android.graphics.Bitmap

/**
 * 视频动态背景（spec: player-easter-egg-aimisi-video）。
 *
 * TextureView + MediaPlayer 静音循环播放本地 MP4，替代 GLSL shader 降低 GPU 开销。
 * 全屏 fitXY 拉伸——视频已裁剪为 9:16，TextureView 默认行为将 buffer 拉伸填满 View。
 *
 * ponytail: 不设 setTransform——TextureView 默认 fitXY，手动 Matrix 反而导致缩放错误。
 * PlayerBackground 8 方法中仅 setPlaying 有效，其余 no-op。
 */
class VideoBackgroundView(context: Context) : TextureView(context), PlayerBackground {

    private var mediaPlayer: MediaPlayer? = null
    private var videoUri: Uri? = null
    private var isActivityPaused = false
    private var wantPlaying = true
    // ponytail: 标记已主动销毁——防止 onSurfaceTextureDestroyed 在 super.onDestroy 拆 View 树时重复 release。
    @Volatile private var destroyed = false

    init {
        surfaceTextureListener = object : SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                startVideo(surface)
            }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                releasePlayer()
                return true
            }
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
    }

    fun setVideoUri(uri: Uri) {
        this.videoUri = uri
        if (isAvailable) startVideo(surfaceTexture!!)
    }

    private fun startVideo(surface: SurfaceTexture) {
        val uri = videoUri ?: return
        releasePlayer()
        mediaPlayer = MediaPlayer().apply {
            setSurface(Surface(surface))
            setDataSource(context, uri)
            setVolume(0f, 0f)
            isLooping = true
            setOnPreparedListener {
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
        if (wantPlaying) mediaPlayer?.start()
    }

    fun onActivityPause() {
        isActivityPaused = true
        mediaPlayer?.pause()
    }

    // --- PlayerBackground 实现（仅 setPlaying 有效，其余 no-op）---

    override fun setPlaying(playing: Boolean) {
        wantPlaying = playing
        if (isActivityPaused) return
        if (playing) mediaPlayer?.start() else mediaPlayer?.pause()
    }

    override fun setBeatLevel(level: Float) {}
    override fun setProgress(ratio: Float) {}
    override fun setTint(primary: Int, secondary: Int) {}
    override fun setCoverBitmap(bmp: Bitmap?) {}
    override fun setCoverBitmapClear(bmp: Bitmap?) {}
    override fun setDiscScale(scale: Float) {}
    override fun applyPreset(preset: VisualPreset) {}
}
