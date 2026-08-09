package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CircleCrop
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.ChartAdapter
import com.melodyflow.app.adapter.SongAdapter
import com.melodyflow.app.data.LocalScanService
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.model.Song
import com.melodyflow.app.util.Logger
import com.melodyflow.app.viewmodel.LibraryViewModel
import kotlinx.coroutines.launch

class LibraryFragment : Fragment() {

    private val viewModel: LibraryViewModel by viewModels()
    private val repository by lazy { (requireActivity().application as MelodyFlowApp).repository }
    private val scanService by lazy { LocalScanService.getInstance(requireContext()) }

    private lateinit var ivAvatar: com.google.android.material.imageview.ShapeableImageView
    private lateinit var tvNickname: com.google.android.material.textview.MaterialTextView
    private lateinit var btnLogin: com.google.android.material.button.MaterialButton
    private lateinit var btnQqLogin: com.google.android.material.button.MaterialButton
    private lateinit var tvFavCount: com.google.android.material.textview.MaterialTextView
    private lateinit var tvHistoryCount: com.google.android.material.textview.MaterialTextView
    private lateinit var tvLocalCount: com.google.android.material.textview.MaterialTextView
    private lateinit var chipNeteaseSync: com.google.android.material.chip.Chip
    private lateinit var layoutNeteasePlaylists: View
    private lateinit var rvNeteasePlaylists: androidx.recyclerview.widget.RecyclerView
    private lateinit var tvNeteasePlaylistsEmpty: com.google.android.material.textview.MaterialTextView
    private lateinit var layoutQqPlaylists: View
    private lateinit var rvQqPlaylists: androidx.recyclerview.widget.RecyclerView
    private lateinit var tvQqPlaylistsEmpty: com.google.android.material.textview.MaterialTextView
    private lateinit var rvFavorites: androidx.recyclerview.widget.RecyclerView
    private lateinit var tvFavoritesEmpty: com.google.android.material.textview.MaterialTextView
    private lateinit var rvHistory: androidx.recyclerview.widget.RecyclerView
    private lateinit var tvHistoryEmpty: com.google.android.material.textview.MaterialTextView
    private lateinit var tvLocalSongInfo: com.google.android.material.textview.MaterialTextView

    private lateinit var playlistAdapter: ChartAdapter
    private lateinit var qqPlaylistAdapter: ChartAdapter
    private lateinit var favoritesAdapter: SongAdapter
    private lateinit var historyAdapter: SongAdapter

    private val neteaseLoginLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            viewModel.refreshNeteaseState()
            viewLifecycleOwner.lifecycleScope.launch {
                try {
                    viewModel.syncNetease()
                } catch (e: Exception) {
                    Logger.e(TAG, "auto sync failed", e)
                }
            }
        }
    }

    private val qqLoginLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            viewModel.refreshQqState()
        }
    }

    private val authListener: (Boolean) -> Unit = { _ ->
        if (_bindingValid) {
            updateProfile()
            updateQqButton()
        }
    }

    private val _bindingValid: Boolean
        get() = view != null && isAdded

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? = inflater.inflate(R.layout.fragment_library, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bindViews(view)
        setupProfile(view)
        setupQqProfile(view)
        setupQuickActions(view)
        setupNeteasePlaylists()
        setupQqPlaylists()
        setupFavoritesPreview()
        setupHistoryPreview()
        setupLocalSongs(view)
        observeViewModel()
        observeSyncResult()
        NeteaseAuthManager.addListener(authListener)
        QqAuthManager.addListener(authListener)
        // ponytail: 版本更新后首次打开个人页，弹框提示反向同步
        checkAndShowSyncPrompt()
    }

    override fun onResume() {
        super.onResume()
        (view as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
    }

    override fun onPause() {
        super.onPause()
        // ponytail: Fragment 不可见时禁用子 View 的触摸事件，防止触摸穿透到 ViewPager2 的其他页面
        // （否则 LibraryFragment 的歌单 item 会拦截 HomeFragment 电台封面的点击）
        (view as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    override fun onDestroyView() {
        super.onDestroyView()
        NeteaseAuthManager.removeListener(authListener)
        QqAuthManager.removeListener(authListener)
    }

    private fun bindViews(view: View) {
        ivAvatar = view.findViewById(R.id.ivAvatar)
        tvNickname = view.findViewById(R.id.tvNickname)
        btnLogin = view.findViewById(R.id.btnLogin)
        btnQqLogin = view.findViewById(R.id.btnQqLogin)
        tvFavCount = view.findViewById(R.id.tvFavCount)
        tvHistoryCount = view.findViewById(R.id.tvHistoryCount)
        tvLocalCount = view.findViewById(R.id.tvLocalCount)
        chipNeteaseSync = view.findViewById(R.id.chipNeteaseSync)
        layoutNeteasePlaylists = view.findViewById(R.id.layoutNeteasePlaylists)
        rvNeteasePlaylists = view.findViewById(R.id.rvNeteasePlaylists)
        tvNeteasePlaylistsEmpty = view.findViewById(R.id.tvNeteasePlaylistsEmpty)
        layoutQqPlaylists = view.findViewById(R.id.layoutQqPlaylists)
        rvQqPlaylists = view.findViewById(R.id.rvQqPlaylists)
        tvQqPlaylistsEmpty = view.findViewById(R.id.tvQqPlaylistsEmpty)
        rvFavorites = view.findViewById(R.id.rvFavorites)
        tvFavoritesEmpty = view.findViewById(R.id.tvFavoritesEmpty)
        rvHistory = view.findViewById(R.id.rvHistory)
        tvHistoryEmpty = view.findViewById(R.id.tvHistoryEmpty)
        tvLocalSongInfo = view.findViewById(R.id.tvLocalSongInfo)
    }

    // ============ Profile ============

    private fun setupProfile(view: View) {
        updateProfile()
        btnLogin.setOnClickListener {
            if (NeteaseAuthManager.isLoggedIn()) {
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle(NeteaseAuthManager.getNickname())
                    .setItems(arrayOf("退出登录", "取消")) { _, which ->
                        if (which == 0) {
                            viewLifecycleOwner.lifecycleScope.launch {
                                try { repository.logout() } catch (_: Exception) {}
                                NeteaseAuthManager.clearLogin()
                                viewModel.refreshNeteaseState()
                            }
                        }
                    }
                    .show()
            } else {
                val intent = Intent(requireContext(), NeteaseLoginActivity::class.java)
                neteaseLoginLauncher.launch(intent)
            }
        }
        view.findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(requireContext(), SettingsActivity::class.java))
        }
    }

    private fun updateProfile() {
        if (!_bindingValid) return
        if (NeteaseAuthManager.isLoggedIn()) {
            val name = NeteaseAuthManager.getNickname()
            tvNickname.text = if (name.isNotBlank()) name else "已登录"
            btnLogin.text = "退出登录"
            val avatar = NeteaseAuthManager.getAvatar()
            if (avatar.isNotBlank()) {
                Glide.with(this)
                    .load(avatar)
                    .placeholder(R.drawable.ic_music_note)
                    .error(R.drawable.ic_music_note)
                    .transform(CircleCrop())
                    .into(ivAvatar)
            } else {
                ivAvatar.setImageResource(R.drawable.ic_music_note)
            }
        } else if (QqAuthManager.isLoggedIn()) {
            val name = QqAuthManager.getNickname()
            tvNickname.text = if (name.isNotBlank() && name != "QQ音乐用户") name else "QQ音乐·已登录"
            btnLogin.text = "登录网易云"
            val avatar = QqAuthManager.getAvatar()
            if (avatar.isNotBlank()) {
                Glide.with(this)
                    .load(avatar)
                    .placeholder(R.drawable.ic_music_note)
                    .error(R.drawable.ic_music_note)
                    .transform(CircleCrop())
                    .into(ivAvatar)
            } else {
                ivAvatar.setImageResource(R.drawable.ic_music_note)
            }
        } else {
            tvNickname.text = "未登录"
            btnLogin.text = "登录网易云"
            ivAvatar.setImageResource(R.drawable.ic_music_note)
        }
    }

    // ============ QQ Profile ============

    private fun setupQqProfile(view: View) {
        updateQqButton()
        btnQqLogin.setOnClickListener {
            if (QqAuthManager.isLoggedIn()) {
                androidx.appcompat.app.AlertDialog.Builder(requireContext())
                    .setTitle(QqAuthManager.getNickname().ifBlank { "QQ音乐用户" })
                    .setItems(arrayOf("退出登录", "取消")) { _, which ->
                        if (which == 0) {
                            QqAuthManager.clearLogin()
                            viewModel.refreshQqState()
                        }
                    }
                    .show()
            } else {
                val intent = Intent(requireContext(), QqLoginActivity::class.java)
                qqLoginLauncher.launch(intent)
            }
        }
    }

    private fun updateQqButton() {
        if (!_bindingValid) return
        btnQqLogin.text = if (QqAuthManager.isLoggedIn()) "QQ音乐·已登录" else "登录QQ音乐"
    }

    // ============ Quick Actions ============

    private fun setupQuickActions(view: View) {
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipFavorites).setOnClickListener {
            startActivity(Intent(requireContext(), FavoritesActivity::class.java))
        }
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipHistory).setOnClickListener {
            startActivity(Intent(requireContext(), HistoryActivity::class.java))
        }
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipLocal).setOnClickListener {
            startActivity(Intent(requireContext(), LocalSongsActivity::class.java))
        }
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipDownload).setOnClickListener {
            startActivity(Intent(requireContext(), SettingsActivity::class.java))
        }
        chipNeteaseSync.setOnClickListener {
            viewModel.syncNetease()
            Toast.makeText(requireContext(), "正在同步...", Toast.LENGTH_SHORT).show()
        }
        view.findViewById<com.google.android.material.chip.Chip>(R.id.chipImportPlaylist).setOnClickListener {
            startActivity(Intent(requireContext(), PlaylistImportActivity::class.java))
        }
    }

    // ============ NetEase Playlists ============

    private fun setupNeteasePlaylists() {
        playlistAdapter = ChartAdapter { chart ->
            val intent = Intent(requireContext(), SongListActivity::class.java).apply {
                putExtra("chart_id", chart.id)
                putExtra("chart_name", chart.name)
                putExtra("chart_server", chart.server)
                putExtra("is_playlist", true)
            }
            startActivity(intent)
        }
        rvNeteasePlaylists.adapter = playlistAdapter
        rvNeteasePlaylists.layoutManager = GridLayoutManager(requireContext(), 2)
    }

    // ============ QQ Playlists ============

    private fun setupQqPlaylists() {
        qqPlaylistAdapter = ChartAdapter { chart ->
            val intent = Intent(requireContext(), SongListActivity::class.java).apply {
                putExtra("chart_id", chart.id)
                putExtra("chart_name", chart.name)
                putExtra("chart_server", chart.server)
                putExtra("is_playlist", true)
            }
            startActivity(intent)
        }
        rvQqPlaylists.adapter = qqPlaylistAdapter
        rvQqPlaylists.layoutManager = GridLayoutManager(requireContext(), 2)
    }

    // ============ Favorites Preview ============

    private fun setupFavoritesPreview() {
        favoritesAdapter = SongAdapter(
            onItemClick = { song, position -> playSong(song, position, viewModel.state.value.favorites.take(6)) },
            onFavoriteClick = null,
            onCacheClick = null
        )
        rvFavorites.adapter = favoritesAdapter
        rvFavorites.layoutManager = LinearLayoutManager(requireContext())
        // V22: stagger 入场动画
        rvFavorites.itemAnimator = com.melodyflow.app.ui.anim.StaggerItemAnimator()

        view?.findViewById<View>(R.id.btnFavoritesAll)?.setOnClickListener {
            startActivity(Intent(requireContext(), FavoritesActivity::class.java))
        }
    }

    // ============ History Preview ============

    private fun setupHistoryPreview() {
        historyAdapter = SongAdapter(
            onItemClick = { song, position -> playSong(song, position, viewModel.state.value.recentHistory.take(6)) },
            onFavoriteClick = null,
            onCacheClick = null
        )
        rvHistory.adapter = historyAdapter
        rvHistory.layoutManager = LinearLayoutManager(requireContext())
        // V22: stagger 入场动画
        rvHistory.itemAnimator = com.melodyflow.app.ui.anim.StaggerItemAnimator()

        view?.findViewById<View>(R.id.btnHistoryAll)?.setOnClickListener {
            startActivity(Intent(requireContext(), HistoryActivity::class.java))
        }
    }

    // ============ Local Songs ============

    private fun setupLocalSongs(view: View) {
        view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnScanLocal).setOnClickListener {
            lifecycleScope.launch {
                try {
                    Toast.makeText(requireContext(), "正在扫描本地音乐...", Toast.LENGTH_SHORT).show()
                    val count = scanService.fullScan()
                    if (count > 0) {
                        Toast.makeText(requireContext(), "发现 $count 首新歌曲", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(requireContext(), "未发现新的本地歌曲", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    Toast.makeText(requireContext(), "扫描失败: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ============ Observe ViewModel ============

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    // Stats
                    tvFavCount.text = state.favorites.size.toString()
                    tvHistoryCount.text = state.recentHistory.size.toString()
                    tvLocalCount.text = state.localSongCount.toString()

                    // NetEase section visibility
                    val loggedIn = state.isLoggedIn
                    chipNeteaseSync.visibility = if (loggedIn) View.VISIBLE else View.GONE
                    if (loggedIn && state.neteasePlaylists.isNotEmpty()) {
                        layoutNeteasePlaylists.visibility = View.VISIBLE
                        playlistAdapter.submitList(state.neteasePlaylists)
                        rvNeteasePlaylists.visibility = View.VISIBLE
                        tvNeteasePlaylistsEmpty.visibility = View.GONE
                    } else if (loggedIn) {
                        layoutNeteasePlaylists.visibility = View.VISIBLE
                        playlistAdapter.submitList(emptyList())
                        rvNeteasePlaylists.visibility = View.GONE
                        tvNeteasePlaylistsEmpty.visibility = View.VISIBLE
                    } else {
                        layoutNeteasePlaylists.visibility = View.GONE
                    }

                    // QQ section visibility
                    if (state.isQqLoggedIn && state.qqPlaylists.isNotEmpty()) {
                        layoutQqPlaylists.visibility = View.VISIBLE
                        qqPlaylistAdapter.submitList(state.qqPlaylists)
                        rvQqPlaylists.visibility = View.VISIBLE
                        tvQqPlaylistsEmpty.visibility = View.GONE
                    } else if (state.isQqLoggedIn) {
                        layoutQqPlaylists.visibility = View.VISIBLE
                        qqPlaylistAdapter.submitList(emptyList())
                        rvQqPlaylists.visibility = View.GONE
                        tvQqPlaylistsEmpty.visibility = View.VISIBLE
                    } else {
                        layoutQqPlaylists.visibility = View.GONE
                    }

                    // Update login buttons
                    updateQqButton()

                    // Favorites preview (max 6)
                    val favPeek = state.favorites.take(6)
                    if (favPeek.isNotEmpty()) {
                        favoritesAdapter.submitList(favPeek)
                        rvFavorites.visibility = View.VISIBLE
                        tvFavoritesEmpty.visibility = View.GONE
                    } else {
                        favoritesAdapter.submitList(emptyList())
                        rvFavorites.visibility = View.GONE
                        tvFavoritesEmpty.visibility = View.VISIBLE
                    }

                    // History preview (max 6)
                    val histPeek = state.recentHistory.take(6)
                    if (histPeek.isNotEmpty()) {
                        historyAdapter.submitList(histPeek)
                        rvHistory.visibility = View.VISIBLE
                        tvHistoryEmpty.visibility = View.GONE
                    } else {
                        historyAdapter.submitList(emptyList())
                        rvHistory.visibility = View.GONE
                        tvHistoryEmpty.visibility = View.VISIBLE
                    }

                    // Local songs info
                    tvLocalSongInfo.text = "${state.localSongCount} 首歌曲"
                }
            }
        }
    }

    private fun observeSyncResult() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.syncResult.collect { (favCount, histCount) ->
                    if (favCount > 0 || histCount > 0) {
                        Toast.makeText(requireContext(), "已同步：$favCount 首收藏，$histCount 条记录", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(requireContext(), "同步完成，无新数据", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun playSong(song: Song, position: Int, playlist: List<Song>) {
        repository.setPendingPlaylist(playlist)
        startActivity(Intent(requireContext(), PlayerActivity::class.java).apply {
            putExtra("song", song)
            putExtra("clickIndex", position)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
    }

    // ponytail: 版本更新后首次打开个人页弹框 — 提示用户是否要将本地收藏同步至网易云/QQ音乐
    private fun checkAndShowSyncPrompt() {
        val versionCode = com.melodyflow.app.BuildConfig.VERSION_CODE
        if (!com.melodyflow.app.util.FavoriteSyncManager.shouldShowSyncPrompt(versionCode)) return

        // 只在有收藏歌曲时弹框
        viewLifecycleOwner.lifecycleScope.launch {
            val favorites = repository.getAllFavoritesDirect()
            if (favorites.isEmpty()) {
                com.melodyflow.app.util.FavoriteSyncManager.markSyncPromptShown(versionCode)
                return@launch
            }

            val hasNetease = favorites.any { it.source == "netease" }
            val hasQq = favorites.any { it.source == "tencent" }

            val items = mutableListOf<String>()
            if (hasNetease) items.add("同步至网易云音乐")
            if (hasQq) items.add("同步至QQ音乐")
            if (items.isEmpty()) {
                com.melodyflow.app.util.FavoriteSyncManager.markSyncPromptShown(versionCode)
                return@launch
            }

            androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle("收藏反向同步")
                .setMessage("检测到您有 ${favorites.size} 首收藏歌曲。\n是否要将这些歌曲同步至网易云/QQ音乐的我喜欢歌单？\n\n您也可以在设置中随时开启/关闭此功能。")
                .setPositiveButton("选择同步") { _, _ ->
                    // 弹出多选框让用户选择同步方向
                    val checkedItems = BooleanArray(items.size) { true }
                    androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle("选择同步方向")
                        .setMultiChoiceItems(items.toTypedArray(), checkedItems) { _, which, isChecked ->
                            checkedItems[which] = isChecked
                        }
                        .setPositiveButton("开始同步") { _, _ ->
                            if (hasNetease && checkedItems[0]) {
                                com.melodyflow.app.util.FavoriteSyncManager.neteaseSyncEnabled = true
                            }
                            val qqIndex = if (hasNetease) 1 else 0
                            if (hasQq && checkedItems[qqIndex]) {
                                com.melodyflow.app.util.FavoriteSyncManager.qqSyncEnabled = true
                            }
                            viewLifecycleOwner.lifecycleScope.launch {
                                val result = com.melodyflow.app.util.FavoriteSyncManager.syncFavorites(favorites, repository)
                                Toast.makeText(requireContext(),
                                    "同步完成：网易云${result.neteaseSynced}首，QQ音乐${result.qqSynced}首",
                                    Toast.LENGTH_SHORT).show()
                            }
                        }
                        .setNegativeButton("取消", null)
                        .show()
                }
                .setNegativeButton("暂不同步") { _, _ ->
                    // 不开启同步，但标记已提示
                }
                .setNeutralButton("以后再说") { _, _ -> }
                .setOnDismissListener {
                    com.melodyflow.app.util.FavoriteSyncManager.markSyncPromptShown(versionCode)
                }
                .show()
        }
    }

    companion object {
        private const val TAG = "LibraryFragment"
    }
}
