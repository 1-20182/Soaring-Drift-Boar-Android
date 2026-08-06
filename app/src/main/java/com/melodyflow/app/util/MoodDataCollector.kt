package com.melodyflow.app.util

import android.content.Context
import android.util.Log
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.db.PlayHistoryEntity
import com.melodyflow.app.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * ponytail: 情绪数据采集器。每 5 秒采样一次 FFT，歌曲切换/暂停时逐条写入数据库。
 * F2 修复：原实现将所有采样平均为一个点，导致情绪图只有 1 个数据点。
 * 现改为每个采样独立写入，保留时间轴上的情绪变化轨迹。
 * 天花板：采样频率固定 5s，不随歌曲时长自适应。升级路径：按歌曲百分比采样。
 */
class MoodDataCollector(private val context: Context) {

    // ponytail: F2 — 存储带时间戳的采样，flush 时逐条写入
    private val fftSamples = mutableListOf<Triple<Long, Float, Float>>() // (timestamp, energy, excitement)
    private var lastSampleTime = 0L
    private var currentSongId: String? = null
    private var currentSongTitle: String = ""
    private var currentArtist: String = ""
    private var currentSource: String = ""
    // ponytail: 自持 SupervisorJob scope，避免 Thread+runBlocking 反模式
    private val moodScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        private const val SAMPLE_INTERVAL_MS = 5_000L
        private const val TAG = "MoodDataCollector"
    }

    fun onSongChanged(song: Song?) {
        Log.d(TAG, "onSongChanged: song=${song?.name}, id=${song?.id}")
        flush()

        currentSongId = song?.id?.toString()
        currentSongTitle = song?.name ?: ""
        currentArtist = song?.artist ?: ""
        currentSource = song?.source ?: ""
        fftSamples.clear()
        lastSampleTime = 0L
    }

    fun sample(bands: FloatArray) {
        val now = System.currentTimeMillis()
        if (now - lastSampleTime < SAMPLE_INTERVAL_MS) return
        lastSampleTime = now

        val (energy, excitement) = MoodAnalyzer.analyze(bands)
        fftSamples.add(Triple(now, energy, excitement))
        Log.d(TAG, "sample: energy=$energy, excitement=$excitement, total=${fftSamples.size}")
    }

    fun flush() {
        if (fftSamples.isEmpty() || currentSongId == null) return

        val samples = fftSamples.toList()
        val songId = currentSongId
        val title = currentSongTitle
        val artist = currentArtist
        val source = currentSource
        Log.d(TAG, "flush: song=$title, samples=${samples.size}")

        // ponytail: 用 CoroutineScope(IO) 替代 Thread{ runBlocking }，批量 insert 替代 N+1 逐条。
        // ceiling: flush 协程不受 Activity 生命周期管理，但 MoodDataCollector 本身是单例生命周期，
        // app 退出时 JVM 进程结束协程自动取消，无泄漏风险。
        moodScope.launch {
            try {
                val db = MusicDatabase.getInstance(context)
                val entities = samples.map { (timestamp, energy, excitement) ->
                    PlayHistoryEntity(
                        songId = songId ?: "",
                        songTitle = title,
                        artist = artist,
                        source = source,
                        timestamp = timestamp,
                        energy = energy,
                        excitement = excitement
                    )
                }
                db.playHistoryDao().insertAll(entities)
                val thirtyDaysAgo = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
                db.playHistoryDao().deleteBefore(thirtyDaysAgo)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to flush mood data", e)
            }
        }

        fftSamples.clear()
    }
}
