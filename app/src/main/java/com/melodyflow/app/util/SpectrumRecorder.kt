package com.melodyflow.app.util

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.Surface
import android.view.View
import java.io.File

/**
 * ponytail: 频谱录制器。PixelCopy 截图 RadialSpectrumView → Canvas 写入 MediaCodec 输入
 * Surface → MediaMuxer 写 MP4 → MediaStore 保存相册，返回 content Uri 供分享胶囊使用。
 *
 * 录制源由 GalaxySurfaceView → RadialSpectrumView（构造函数收 View，util 不 import ui/ 解耦）。
 * 时长参数化 3-15s（coerceIn 兜底）。无音频视频（避免 MediaProjection 权限对话框）。
 *
 * 天花板：15fps + 720x720，PixelCopy 回调延迟可能导致丢帧。
 * 升级路径：VirtualDisplay 直接渲染到 MediaCodec Surface（需 MediaProjection 权限）。
 */
class SpectrumRecorder(
    private val targetView: View,
    private val tempDir: File
) {
    companion object {
        private const val TAG = "SpectrumRecorder"
        private const val MIME_TYPE = "video/avc"
        private const val FRAME_RATE = 15
        private const val I_FRAME_INTERVAL = 5
        private const val BIT_RATE = 2_000_000
        private const val VIDEO_WIDTH = 720
        private const val VIDEO_HEIGHT = 720
        private const val MIN_DURATION = 3
        private const val MAX_DURATION = 15

        fun computeFormatParams(width: Int, height: Int, fps: Int): Triple<Int, Int, Int> {
            require(width > 0 && height > 0 && fps > 0)
            val bitrate = (width * height * fps * 0.07).toInt()
            return Triple(width.coerceAtMost(1920), height.coerceAtMost(1920), bitrate.coerceAtLeast(500_000))
        }
    }

    private var mediaCodec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var muxer: MediaMuxer? = null
    private var videoTrackIndex = -1
    private var isRecording = false
    private var isMuxerStarted = false
    private var frameCount = 0
    private val handlerThread = HandlerThread("SpectrumRecorder").also { it.start() }
    private val handler = Handler(handlerThread.looper)
    private var durationFrames = FRAME_RATE * 10
    private var tempFile: File? = null
    private var songName = "unknown"
    private var onCompleted: ((android.net.Uri?) -> Unit)? = null

    fun start(durationSec: Int, songName: String, onComplete: (android.net.Uri?) -> Unit) {
        if (isRecording) return
        val clamped = durationSec.coerceIn(MIN_DURATION, MAX_DURATION)
        // ponytail: 文件名安全化 — 仅保留 word/中文，截断 40 字符
        this.songName = songName.replace(Regex("[^\\w\\u4e00-\\u9fa5]"), "").take(40).ifEmpty { "unknown" }
        onCompleted = onComplete
        durationFrames = FRAME_RATE * clamped
        frameCount = 0
        isRecording = true

        tempDir.mkdirs()
        tempFile = File(tempDir, "spectrum_${System.currentTimeMillis()}.mp4")
        Logger.d(TAG, "start: duration=${clamped}s song=$songName frames=$durationFrames")
        try {
            val format = MediaFormat.createVideoFormat(MIME_TYPE, VIDEO_WIDTH, VIDEO_HEIGHT).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, FRAME_RATE)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL)
            }
            mediaCodec = MediaCodec.createEncoderByType(MIME_TYPE).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            inputSurface = mediaCodec!!.createInputSurface()
            mediaCodec!!.start()
            muxer = MediaMuxer(tempFile!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            videoTrackIndex = -1
            isMuxerStarted = false
            scheduleNextFrame()
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to start recording", e)
            isRecording = false
            cleanup()
            handler.post { onComplete(null) }
        }
    }

    private fun scheduleNextFrame() {
        if (!isRecording) return
        handler.postDelayed({ captureFrame() }, 1000L / FRAME_RATE)
    }

    private fun captureFrame() {
        if (!isRecording || targetView.width == 0 || targetView.height == 0) {
            scheduleNextFrame()
            return
        }
        if (frameCount >= durationFrames) {
            stopRecording()
            return
        }

        val surface = inputSurface ?: run {
            scheduleNextFrame()
            return
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val window = (targetView.context as android.app.Activity).window
                // ponytail: 用 view 在 window 中的实际位置定位 srcRect（原 0,0 错捕窗口左上角）
                val loc = IntArray(2)
                targetView.getLocationInWindow(loc)
                val srcRect = Rect(loc[0], loc[1], loc[0] + targetView.width, loc[1] + targetView.height)
                val bitmap = Bitmap.createBitmap(
                    targetView.width.coerceAtMost(VIDEO_WIDTH),
                    targetView.height.coerceAtMost(VIDEO_HEIGHT),
                    Bitmap.Config.ARGB_8888
                )
                PixelCopy.request(window, srcRect, bitmap, PixelCopy.OnPixelCopyFinishedListener { result ->
                    try {
                        if (result == PixelCopy.SUCCESS) {
                            drawToSurface(bitmap, surface)
                            drainEncoder()
                            frameCount++
                        } else {
                            Logger.w(TAG, "PixelCopy failed: result=$result")
                        }
                    } catch (e: Exception) {
                        Logger.e(TAG, "Error in PixelCopy callback", e)
                        stopRecording()
                        return@OnPixelCopyFinishedListener
                    } finally {
                        bitmap.recycle()
                    }
                    scheduleNextFrame()
                }, handler)
            } else {
                val canvas = surface.lockCanvas(null)
                try {
                    targetView.draw(canvas)
                } finally {
                    surface.unlockCanvasAndPost(canvas)
                }
                drainEncoder()
                frameCount++
                scheduleNextFrame()
            }
        } catch (e: Exception) {
            Logger.e(TAG, "captureFrame failed", e)
            scheduleNextFrame()
        }
    }

    private fun drawToSurface(bitmap: Bitmap, surface: Surface) {
        val canvas = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            surface.lockHardwareCanvas()
        } else {
            surface.lockCanvas(null)
        }
        try {
            if (bitmap.width != VIDEO_WIDTH || bitmap.height != VIDEO_HEIGHT) {
                val matrix = Matrix().apply {
                    setScale(VIDEO_WIDTH.toFloat() / bitmap.width, VIDEO_HEIGHT.toFloat() / bitmap.height)
                }
                canvas.drawBitmap(bitmap, matrix, null)
            } else {
                canvas.drawBitmap(bitmap, 0f, 0f, null)
            }
        } finally {
            surface.unlockCanvasAndPost(canvas)
        }
    }

    private fun drainEncoder() {
        val codec = mediaCodec ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        while (true) {
            val outputBufferIndex = codec.dequeueOutputBuffer(bufferInfo, 0)
            when {
                outputBufferIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> return
                outputBufferIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (isMuxerStarted) return
                    val newFormat = codec.outputFormat
                    videoTrackIndex = muxer?.addTrack(newFormat) ?: -1
                    muxer?.start()
                    isMuxerStarted = true
                }
                outputBufferIndex >= 0 -> {
                    val outputBuffer = codec.getOutputBuffer(outputBufferIndex) ?: return
                    if (bufferInfo.size > 0 && isMuxerStarted) {
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        muxer?.writeSampleData(videoTrackIndex, outputBuffer, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outputBufferIndex, false)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                else -> return
            }
        }
    }

    private fun stopRecording() {
        if (!isRecording) return
        isRecording = false
        Logger.d(TAG, "stopRecording: $frameCount frames captured")

        try {
            mediaCodec?.signalEndOfInputStream()
            drainEncoder()
        } catch (e: Exception) {
            Logger.e(TAG, "Error during stop", e)
        }
        val file = tempFile
        cleanup()
        if (file != null && file.exists() && file.length() > 0) {
            val uri = saveToGallery(file, songName)
            Logger.d(TAG, "Recording complete: ${file.absolutePath} -> uri=$uri")
            file.delete()
            onCompleted?.invoke(uri)
        } else {
            Logger.w(TAG, "Recording produced empty file")
            onCompleted?.invoke(null)
        }
    }

    /** 保存到相册 Movies/MelodyFlow，返回 content Uri 供分享胶囊使用 */
    private fun saveToGallery(tempFile: File, songName: String): android.net.Uri? {
        val resolver = targetView.context.contentResolver
        val timestamp = System.currentTimeMillis()
        val fileName = "MelodyFlow_Spectrum_${songName}_$timestamp.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MelodyFlow")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "MelodyFlow"
                )
                dir.mkdirs()
                put(MediaStore.Video.Media.DATA, File(dir, fileName).absolutePath)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: run {
            Logger.w(TAG, "MediaStore insert returned null")
            return null
        }
        try {
            resolver.openOutputStream(uri)?.use { out ->
                tempFile.inputStream().use { it.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            return uri
        } catch (e: Exception) {
            Logger.e(TAG, "saveToGallery failed", e)
            return null
        }
    }

    private fun cleanup() {
        try { mediaCodec?.stop() } catch (_: Exception) {}
        try { mediaCodec?.release() } catch (_: Exception) {}
        try { inputSurface?.release() } catch (_: Exception) {}
        try { muxer?.stop() } catch (_: Exception) {}
        try { muxer?.release() } catch (_: Exception) {}
        mediaCodec = null
        inputSurface = null
        muxer = null
    }

    /** 提前结束录制并保存（用户再次轻触录制钮）—— post 到录制线程避免 MediaCodec 竞态 */
    fun stop() {
        if (!isRecording) return
        handler.post { stopRecording() }
    }

    fun cancel() {
        isRecording = false
        cleanup()
        handlerThread.quitSafely()
        Logger.d(TAG, "cancelled")
    }
}
