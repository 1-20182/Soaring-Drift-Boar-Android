package com.melodyflow.app.util

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.bumptech.glide.Glide
import com.melodyflow.app.R
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.ui.PlayerActivity

/**
 * ponytail: Mini 播放器工具类——封装 bindService + UI 更新 + 点击事件 + 生命周期自管，
 * 供所有功能页面（除设置页）复用，避免在每个 Activity 重复 200+ 行代码。
 *
 * 用法（Activity 只需一行）：
 *   override fun onCreate(...) {
 *       super.onCreate(...)
 *       MiniPlayerHelper.attach(this)   // 内部自动注册 LifecycleObserver，onResume 更新 / onDestroy 释放
 *   }
 *
 * 前提：Activity 布局必须 include @layout/layout_mini_player 且 include 的 id 为 miniPlayerContainer。
 */
class MiniPlayerHelper private constructor(private val activity: AppCompatActivity) : DefaultLifecycleObserver {

    private var miniPlayer: View? = null
    private var miniCoverContainer: View? = null
    private var ivMiniCover: ImageView? = null
    private var tvMiniTitle: TextView? = null
    private var tvMiniArtist: TextView? = null
    private var btnMiniPlay: ImageButton? = null
    private var btnMiniNext: ImageButton? = null
    private var btnMiniPrevious: ImageButton? = null
    private var miniProgressBar: View? = null

    private var musicService: MusicService? = null
    private var serviceBound = false
    private var coverRotationAnimator: ValueAnimator? = null

    private val handler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            updatePlayButton()
            updateProgressBar()
            handler.postDelayed(this, 500)
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (activity.isFinishing || activity.isDestroyed) return
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
            update()
            handler.post(progressRunnable)
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            serviceBound = false
            handler.removeCallbacks(progressRunnable)
        }
    }

    private fun attachInternal(): MiniPlayerHelper {
        miniPlayer = activity.findViewById(R.id.miniPlayerContainer)
        if (miniPlayer == null) return this  // 布局未 include——静默返回，detach 不会出错

        miniCoverContainer = miniPlayer!!.findViewById(R.id.miniCoverContainer)
        ivMiniCover = miniPlayer!!.findViewById(R.id.ivMiniCover)
        tvMiniTitle = miniPlayer!!.findViewById(R.id.tvMiniTitle)
        tvMiniArtist = miniPlayer!!.findViewById(R.id.tvMiniArtist)
        btnMiniPlay = miniPlayer!!.findViewById(R.id.btnMiniPlay)
        btnMiniNext = miniPlayer!!.findViewById(R.id.btnMiniNext)
        btnMiniPrevious = miniPlayer!!.findViewById(R.id.btnMiniPrevious)
        miniProgressBar = miniPlayer!!.findViewById(R.id.miniProgressBar)
        // ponytail: 进度条左对齐缩放——scaleX=position/duration 即可表示进度，无需改 width
        miniProgressBar?.pivotX = 0f

        coverRotationAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 20000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            addUpdateListener { ivMiniCover?.rotation = it.animatedValue as Float }
        }

        miniPlayer!!.setOnClickListener {
            val intent = Intent(activity, PlayerActivity::class.java)
            val options = android.app.ActivityOptions.makeSceneTransitionAnimation(
                activity, miniCoverContainer!!, "coverTransition"
            )
            activity.startActivity(intent, options.toBundle())
        }
        btnMiniPlay?.setOnClickListener {
            val intent = Intent(activity, MusicService::class.java).apply {
                action = MusicService.ACTION_PLAY_PAUSE
            }
            activity.startService(intent)
            update()
        }
        btnMiniNext?.setOnClickListener {
            val intent = Intent(activity, MusicService::class.java).apply {
                action = MusicService.ACTION_NEXT
            }
            activity.startService(intent)
            update()
        }
        btnMiniPrevious?.setOnClickListener {
            val intent = Intent(activity, MusicService::class.java).apply {
                action = MusicService.ACTION_PREVIOUS
            }
            activity.startService(intent)
            update()
        }

        val serviceIntent = Intent(activity, MusicService::class.java)
        activity.bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        return this
    }

    fun detach() {
        handler.removeCallbacks(progressRunnable)
        coverRotationAnimator?.cancel()
        coverRotationAnimator = null
        if (serviceBound) {
            try { activity.unbindService(serviceConnection) } catch (_: Exception) {}
            serviceBound = false
        }
        musicService = null
    }

    fun update() {
        if (miniPlayer == null) return
        val service = musicService ?: run { showPlaceholder(); return }
        val song = service.getCurrentSong()
        if (song != null) {
            if (miniPlayer?.visibility != View.VISIBLE) animateShow()
            tvMiniTitle?.text = song.name
            tvMiniArtist?.text = song.artist
            val coverSource = if (song.pic.isNotBlank() && !song.pic.startsWith("http")) {
                val picFile = java.io.File(song.pic)
                if (picFile.exists()) android.net.Uri.fromFile(picFile) else song.getCoverUrl()
            } else {
                song.getCoverUrl()
            }
            Glide.with(activity).load(coverSource)
                .placeholder(R.drawable.ic_music_note).error(R.drawable.ic_music_note)
                .centerCrop().into(ivMiniCover!!)
            updatePlayButton()
            updateProgressBar()
            updateCoverAnimation(service.isPlaying())
            btnMiniPlay?.isEnabled = true
            btnMiniPrevious?.isEnabled = true
            btnMiniNext?.isEnabled = true
        } else {
            showPlaceholder()
        }
    }

    private fun updatePlayButton() {
        val service = musicService ?: return
        btnMiniPlay?.setImageResource(
            if (service.isPlaying()) R.drawable.ic_pause else R.drawable.ic_play
        )
    }

    // ponytail: 进度条——按 position/duration 设 scaleX，0~1。无歌曲或时长 0 时隐藏。
    private fun updateProgressBar() {
        val service = musicService ?: run {
            miniProgressBar?.visibility = View.GONE
            return
        }
        val song = service.getCurrentSong() ?: run {
            miniProgressBar?.visibility = View.GONE
            return
        }
        val duration = service.getDuration().coerceAtLeast(1)
        val position = service.getCurrentPosition().coerceIn(0, duration)
        val fraction = position.toFloat() / duration.toFloat()
        miniProgressBar?.let { bar ->
            bar.scaleX = fraction
            bar.visibility = View.VISIBLE
        }
    }

    private fun updateCoverAnimation(isPlaying: Boolean) {
        if (isPlaying) {
            if (coverRotationAnimator?.isRunning != true) coverRotationAnimator?.start()
        } else {
            coverRotationAnimator?.pause()
        }
    }

    private fun showPlaceholder() {
        if (miniPlayer == null) return
        if (miniPlayer?.visibility != View.VISIBLE) animateShow()
        tvMiniTitle?.text = "悠音流"
        tvMiniArtist?.text = "点击选择歌曲"
        Glide.with(activity).load(R.drawable.ic_music_note).centerCrop().into(ivMiniCover!!)
        btnMiniPlay?.setImageResource(R.drawable.ic_play)
        btnMiniPlay?.isEnabled = false
        btnMiniPrevious?.isEnabled = false
        btnMiniNext?.isEnabled = false
        miniProgressBar?.visibility = View.GONE
        coverRotationAnimator?.cancel()
    }

    private fun animateShow() {
        miniPlayer?.let { mp ->
            mp.alpha = 0f
            mp.translationY = 100f
            mp.visibility = View.VISIBLE
            mp.animate().alpha(1f).translationY(0f).setDuration(400)
                .setInterpolator(DecelerateInterpolator(2f)).start()
        }
    }

    // ===== DefaultLifecycleObserver：Activity 只需 attach(this)，onResume/onDestroy 自动回调 =====
    override fun onResume(owner: LifecycleOwner) {
        update()
        if (serviceBound) handler.post(progressRunnable)
    }

    override fun onPause(owner: LifecycleOwner) {
        handler.removeCallbacks(progressRunnable)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        detach()
        owner.lifecycle.removeObserver(this)
    }

    companion object {
        /**
         * 绑定 mini 播放器并自管生命周期。Activity onCreate 调用一次即可，
         * 无需在 onResume/onDestroy 手动 update/detach。
         * 返回的 Helper 可选保留引用以备手动调用 update()。
         */
        fun attach(activity: AppCompatActivity): MiniPlayerHelper {
            val helper = MiniPlayerHelper(activity).attachInternal()
            activity.lifecycle.addObserver(helper)
            return helper
        }
    }
}
