package com.melodyflow.app.ui

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.data.CacheManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 存储管理（设计稿屏⑥「我的 · 存储管理」）。
 * 展示音乐 / 图片 / 歌词三类缓存占用，支持一键清除缓存。
 */
class StorageManagerActivity : AppCompatActivity() {

    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private val cacheManager by lazy { (application as MelodyFlowApp).cacheManager }

    private lateinit var tvMusic: TextView
    private lateinit var tvPic: TextView
    private lateinit var tvLrc: TextView
    private lateinit var tvTotal: TextView
    private lateinit var btnClear: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_storage_manager)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        tvMusic = findViewById(R.id.tvMusicSize)
        tvPic = findViewById(R.id.tvPicSize)
        tvLrc = findViewById(R.id.tvLrcSize)
        tvTotal = findViewById(R.id.tvTotalSize)
        btnClear = findViewById(R.id.btnClear)

        btnClear.setOnClickListener { confirmClear() }
    }

    override fun onResume() {
        super.onResume()
        loadStats()
    }

    private fun loadStats() {
        scope.launch {
            val stats = withContext(Dispatchers.IO) { cacheManager.getCacheStats() }
            tvMusic.text = formatBytes(stats.musicBytes)
            tvPic.text = formatBytes(stats.picBytes)
            tvLrc.text = formatBytes(stats.lrcBytes)
            tvTotal.text = formatBytes(stats.totalBytes)
            btnClear.isEnabled = stats.totalBytes > 0
        }
    }

    private fun confirmClear() {
        MaterialAlertDialogBuilder(this)
            .setTitle("清除缓存")
            .setMessage("将删除全部已下载的歌曲、封面与歌词缓存，收藏与本地音乐不受影响。确定继续？")
            .setPositiveButton("清除") { _, _ -> doClear() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun doClear() {
        scope.launch {
            withContext(Dispatchers.IO) { cacheManager.clearAllCache() }
            loadStats()
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return when {
            mb < 1 -> "${(bytes / 1024.0).toInt()} KB"
            mb < 1024 -> "%.1f MB".format(mb)
            else -> "%.2f GB".format(mb / 1024.0)
        }
    }
}
