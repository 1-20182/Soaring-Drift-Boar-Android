package com.melodyflow.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.card.MaterialCardView
import com.melodyflow.app.R
import com.melodyflow.app.databinding.ActivityListenTogetherBinding
import com.melodyflow.app.listentogether.ListenTogetherManager
import com.melodyflow.app.listentogether.ListenTogetherManager.Mode
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 一起听歌 Activity — 暗色沉浸式全屏。
 *
 * 三种状态（ViewFlipper）：
 * 0 = 设置页（创建房间 / 加入房间 / 输入房主IP地址）
 * 1 = 主机模式（显示IP地址供客人连接，控制播放，推送 state）
 * 2 = 从机模式（监听 state，同步本地播放）
 *
 * 不需要任何外部服务器或账号注册。
 * 局域网直连，互联网需端口映射或热点共享。
 */
class ListenTogetherActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListenTogetherBinding
    private lateinit var manager: ListenTogetherManager

    private var currentMode: ListenTogetherManager.Mode = Mode.LAN

    // 主机播放列表
    private var hostPlaylist: List<Song> = emptyList()
    // 从机收到的播放列表
    private var guestPlaylist: List<Song> = emptyList()

    private lateinit var hostPlaylistAdapter: SimplePlaylistAdapter
    private lateinit var guestPlaylistAdapter: SimplePlaylistAdapter

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        // 暗色沉浸式
        delegate.localNightMode = androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        binding = ActivityListenTogetherBinding.inflate(layoutInflater)
        setContentView(binding.root)

        manager = ListenTogetherManager(this)

        setupSetupState()
        setupHostState()
        setupGuestState()
    }

    // ============ 状态0: 设置页 ============

    private fun setupSetupState() {
        binding.btnBack.setOnClickListener { finish() }

        // 模式切换
        binding.chipGroupMode.setOnCheckedStateChangeListener { _, checkedIds ->
            currentMode = if (binding.chipFirebase.isChecked)
                Mode.FIREBASE else Mode.LAN
            updateModeUI()
        }
        updateModeUI()

        // 创建房间
        binding.btnCreateRoom.setOnClickListener {
            val service = getMusicService()
            val playlist = service?.getPlaylist() ?: emptyList()
            if (playlist.isEmpty()) {
                Toast.makeText(this, "当前播放列表为空，请先播放歌曲", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            try {
                when (currentMode) {
                    Mode.LAN -> {
                        val serverAddress = manager.startServer(playlist)
                        hostPlaylist = playlist
                        showHostState(serverAddress)
                        Toast.makeText(this, "房间已创建，好友可自动发现", Toast.LENGTH_SHORT).show()
                    }
                    Mode.FIREBASE -> {
                        val code = manager.startFirebaseRoom(playlist)
                        hostPlaylist = playlist
                        showHostState(code)
                        Toast.makeText(this, "异地房间已创建，分享邀请码给好友", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(this, "创建失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        // 手动输入折叠/展开
        binding.tvManualInputToggle.setOnClickListener {
            val section = binding.manualInputSection
            if (section.visibility == View.GONE) {
                section.visibility = View.VISIBLE
                binding.tvManualInputToggle.text = "收起 ▴"
            } else {
                section.visibility = View.GONE
                binding.tvManualInputToggle.text = if (currentMode == Mode.LAN)
                    "没有找到？手动输入连接码 ▾" else "输入邀请码 ▾"
            }
        }

        // 加入房间
        binding.btnJoinRoom.setOnClickListener {
            val input = binding.etHostAddress.text.toString().trim()
            if (input.isBlank()) {
                Toast.makeText(this, if (currentMode == Mode.FIREBASE) "请输入6位邀请码" else "请输入连接码", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (currentMode == Mode.FIREBASE) {
                joinFirebaseRoom(input)
            } else {
                connectToHost(input)
            }
        }

        // LAN 模式启动扫描
        startRoomDiscovery()
    }

    private fun updateModeUI() {
        val isLan = currentMode == Mode.LAN
        binding.discoveredRoomsContainer.visibility = if (isLan) View.VISIBLE else View.GONE
        binding.tvScanningHint.visibility = if (isLan) View.VISIBLE else View.GONE
        binding.tvManualInputToggle.text = if (isLan) "没有找到？手动输入连接码 ▾" else "输入邀请码 ▾"
        binding.etHostAddress.hint = if (isLan) "192.168.1.5:9888" else "6位邀请码"
        // Firebase 模式下，直接显示手动输入区域
        binding.manualInputSection.visibility = if (isLan) View.GONE else View.VISIBLE
    }

    private fun startRoomDiscovery() {
        binding.tvScanningHint.text = "正在扫描..."
        manager.startDiscovery { room ->
            if (isDestroyed) return@startDiscovery
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                addDiscoveredRoomCard(room)
                binding.tvScanningHint.text = "已发现 ${binding.discoveredRoomsContainer.childCount} 个房间"
            }
        }
    }

    private fun addDiscoveredRoomCard(room: ListenTogetherManager.DiscoveredRoom) {
        // 避免重复添加
        val existing = binding.discoveredRoomsContainer.findViewWithTag<View>(room.address)
        if (existing != null) return

        val card = MaterialCardView(this).apply {
            tag = room.address
            radius = 16f
            cardElevation = 0f
            strokeWidth = 0
            setCardBackgroundColor(0xFF1A1A24.toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 8 }
            isClickable = true
            isFocusable = true
            foreground = android.util.TypedValue().let {
                context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
                context.getDrawable(it.resourceId)
            }
            setOnClickListener {
                connectToHost(room.address)
            }
        }

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 28, 40, 28)
        }

        inner.addView(TextView(this).apply {
            text = room.name
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        inner.addView(TextView(this).apply {
            text = "点击加入"
            setTextColor(0xFF69F0AE.toInt())
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 4 }
        })

        card.addView(inner)
        binding.discoveredRoomsContainer.addView(card)
    }

    private fun connectToHost(hostAddress: String) {
        // 停止扫描，避免占用端口
        manager.stopDiscovery()
        manager.connectToHost(
            hostAddress,
            onState = { state -> runOnUiThread { if (!isDestroyed) applyGuestState(state) } },
            onPlaylist = { songs -> runOnUiThread { if (!isDestroyed) updateGuestPlaylist(songs) } },
            onDisconnect = { runOnUiThread {
                if (!isDestroyed) {
                    Toast.makeText(this, "与房主断开连接", Toast.LENGTH_SHORT).show()
                    leaveAndFinish()
                }
            }}
        )
        binding.viewFlipper.displayedChild = 2
        Toast.makeText(this, "正在连接...", Toast.LENGTH_SHORT).show()
    }

    private fun joinFirebaseRoom(code: String) {
        try {
            manager.joinFirebaseRoom(
                code,
                onState = { state -> runOnUiThread { if (!isDestroyed) applyGuestState(state) } },
                onPlaylist = { songs -> runOnUiThread { if (!isDestroyed) updateGuestPlaylist(songs) } },
                onDisconnect = { runOnUiThread {
                    if (!isDestroyed) {
                        Toast.makeText(this, "房间已关闭", Toast.LENGTH_SHORT).show()
                        leaveAndFinish()
                    }
                }}
            )
            binding.viewFlipper.displayedChild = 2
            Toast.makeText(this, "已加入房间", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "加入失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // ============ 状态1: 主机模式 ============

    private fun setupHostState() {
        binding.btnBackHost.setOnClickListener { leaveAndFinish() }

        binding.btnCopyCode.setOnClickListener {
            val code = binding.tvHostRoomCode.tag as? String ?: ""
            if (code.isNotBlank()) {
                val shareText = if (currentMode == Mode.FIREBASE)
                    "和我一起听歌！邀请码：$code" else "和我一起听歌！连接码：$code"
                val shareIntent = Intent().apply {
                    action = Intent.ACTION_SEND
                    putExtra(Intent.EXTRA_TEXT, shareText)
                    type = "text/plain"
                }
                startActivity(Intent.createChooser(shareIntent, "分享给好友"))
            }
        }

        binding.btnHostPlayPause.setOnClickListener {
            val service = getMusicService() ?: return@setOnClickListener
            service.startService(android.content.Intent(service, MusicService::class.java).apply {
                action = MusicService.ACTION_PLAY_PAUSE
            })
            val isPlaying = service.isPlaying()
            val pos = service.getCurrentPosition().toLong()
            val idx = getCurrentSongIndex(service)
            manager.updateState(idx, pos, !isPlaying)
            updateHostPlayPauseIcon(!isPlaying)
        }

        binding.btnHostNext.setOnClickListener {
            val service = getMusicService() ?: return@setOnClickListener
            service.startService(android.content.Intent(service, MusicService::class.java).apply {
                action = MusicService.ACTION_NEXT
            })
        }

        binding.btnLeaveHost.setOnClickListener { leaveAndFinish() }

        hostPlaylistAdapter = SimplePlaylistAdapter()
        binding.rvHostPlaylist.layoutManager = LinearLayoutManager(this)
        binding.rvHostPlaylist.adapter = hostPlaylistAdapter

        // 监听客人加入/离开
        manager.setHostCallbacks(
            onGuestJoin = { count -> runOnUiThread { if (!isDestroyed) updateGuestCount(count) } },
            onGuestLeave = { count -> runOnUiThread { if (!isDestroyed) updateGuestCount(count) } }
        )
    }

    private fun showHostState(codeOrAddress: String) {
        if (currentMode == Mode.FIREBASE) {
            // Firebase 模式：显示6位邀请码
            binding.tvHostRoomCode.text = codeOrAddress
            binding.tvHostRoomCode.tag = codeOrAddress
        } else {
            // LAN 模式：显示房间名，地址存 tag
            binding.tvHostRoomCode.text = "${android.os.Build.MODEL}的房间"
            binding.tvHostRoomCode.tag = codeOrAddress
        }
        binding.viewFlipper.displayedChild = 1

        // 显示播放列表
        hostPlaylistAdapter.setItems(hostPlaylist.map { SimplePlaylistItem(it.name, it.artist, it.pic) })
        updateHostSongInfo()
        updateGuestCount(0)

        // 定时推送 state — 每 2 秒
        startHostStateSync()
    }

    private var hostSyncJob: kotlinx.coroutines.Job? = null

    private fun startHostStateSync() {
        hostSyncJob?.cancel()
        hostSyncJob = lifecycleScope.launch {
            while (true) {
                kotlinx.coroutines.delay(2000)
                val service = getMusicService() ?: continue
                if (isDestroyed) break
                val idx = getCurrentSongIndex(service)
                val pos = service.getCurrentPosition().toLong()
                val playing = service.isPlaying()
                manager.updateState(idx, pos, playing)
                if (!isDestroyed) updateHostSongInfo()
            }
        }
    }

    private fun updateHostSongInfo() {
        val service = getMusicService() ?: return
        val song = service.getCurrentSong()
        binding.tvHostSongName.text = song?.name ?: "未在播放"
        binding.tvHostArtist.text = song?.artist ?: ""
        val coverUrl = song?.getCoverUrl()
        if (!coverUrl.isNullOrBlank()) {
            Glide.with(applicationContext).load(coverUrl).centerCrop()
                .placeholder(R.drawable.ic_music_note).into(binding.ivHostCover)
        } else {
            binding.ivHostCover.setImageResource(R.drawable.ic_music_note)
        }
        updateHostPlayPauseIcon(service.isPlaying())
    }

    private fun updateHostPlayPauseIcon(playing: Boolean) {
        binding.btnHostPlayPause.setImageResource(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )
    }

    private fun updateGuestCount(count: Int) {
        binding.tvGuestCountHost.text = "已连接 ${count} 位听众"
    }

    // ============ 状态2: 从机模式 ============

    private fun setupGuestState() {
        binding.btnBackGuest.setOnClickListener { leaveAndFinish() }
        binding.btnLeaveGuest.setOnClickListener { leaveAndFinish() }

        guestPlaylistAdapter = SimplePlaylistAdapter()
        binding.rvGuestPlaylist.layoutManager = LinearLayoutManager(this)
        binding.rvGuestPlaylist.adapter = guestPlaylistAdapter
    }

    private fun updateGuestPlaylist(songs: List<Song>) {
        if (isDestroyed) return
        guestPlaylist = songs
        guestPlaylistAdapter.setItems(songs.map { SimplePlaylistItem(it.name, it.artist, it.pic) })
    }

    private fun applyGuestState(state: ListenTogetherManager.SyncState) {
        if (isDestroyed) return

        val idx = state.songIndex
        if (idx in guestPlaylist.indices) {
            val song = guestPlaylist[idx]
            binding.tvGuestSongName.text = song.name
            binding.tvGuestArtist.text = song.artist
            val pic = song.pic
            if (pic.isNotBlank()) {
                Glide.with(applicationContext).load(pic).centerCrop()
                    .placeholder(R.drawable.ic_music_note).into(binding.ivGuestCover)
            } else {
                binding.ivGuestCover.setImageResource(R.drawable.ic_music_note)
            }
        }

        binding.ivGuestPlaying.setImageResource(
            if (state.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        )

        // 同步播放
        val service = getMusicService() ?: return
        val currentSong = service.getCurrentSong()
        val targetSong = if (idx in guestPlaylist.indices) guestPlaylist[idx] else null

        if (targetSong != null) {
            if (currentSong?.id != targetSong.id) {
                service.playSong(targetSong, idx)
            }
            // seek 同步（仅偏差 >3s 时 seek）
            val localPos = service.getCurrentPosition().toLong()
            val elapsed = System.currentTimeMillis() - state.timestamp
            val expectedPos = if (state.playing) state.position + elapsed else state.position
            val diff = kotlin.math.abs(expectedPos - localPos)
            if (diff > 3000) {
                service.seekTo(expectedPos.toInt().coerceAtLeast(0))
            }
        }

        // 播放/暂停同步
        val isLocallyPlaying = service.isPlaying()
        if (state.playing && !isLocallyPlaying) {
            service.startService(android.content.Intent(service, MusicService::class.java).apply {
                action = MusicService.ACTION_PLAY_PAUSE
            })
        } else if (!state.playing && isLocallyPlaying) {
            service.startService(android.content.Intent(service, MusicService::class.java).apply {
                action = MusicService.ACTION_PLAY_PAUSE
            })
        }
    }

    // ============ 通用 ============

    private fun getMusicService(): MusicService? {
        return MainActivity.getLatestInstance()?.musicService
    }

    private fun getCurrentSongIndex(service: MusicService): Int {
        val currentSong = service.getCurrentSong() ?: return 0
        val playlist = service.getPlaylist()
        return playlist.indexOfFirst { it.id == currentSong.id }.coerceAtLeast(0)
    }

    private fun leaveAndFinish() {
        manager.stopDiscovery()
        manager.destroy()
        hostSyncJob?.cancel()
        finish()
    }

    override fun onResume() {
        super.onResume()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityResumed(this)
    }

    override fun onPause() {
        super.onPause()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityPaused(this)
    }

    override fun onDestroy() {
        manager.stopDiscovery()
        hostSyncJob?.cancel()
        manager.destroy()
        super.onDestroy()
    }

    // ============ 简单播放列表 Adapter ============

    private data class SimplePlaylistItem(
        val name: String,
        val artist: String,
        val pic: String
    )

    private inner class SimplePlaylistAdapter :
        RecyclerView.Adapter<SimplePlaylistAdapter.VH>() {

        private val items = mutableListOf<SimplePlaylistItem>()

        fun setItems(newItems: List<SimplePlaylistItem>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_home_card, parent, false)
            return VH(view)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.name.text = if (item.artist.isNotBlank()) "${item.name} - ${item.artist}" else item.name
            if (item.pic.isNotBlank()) {
                Glide.with(applicationContext).load(item.pic).centerCrop()
                    .placeholder(R.drawable.ic_music_note).into(holder.cover)
            } else {
                holder.cover.setImageResource(R.drawable.ic_music_note)
            }
        }

        override fun getItemCount() = items.size

        inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val cover: ImageView = itemView.findViewById(R.id.ivCardArt)
            val name: TextView = itemView.findViewById(R.id.tvCardName)
        }
    }

    companion object {
        private const val TAG = "ListenTogetherActivity"
    }
}
