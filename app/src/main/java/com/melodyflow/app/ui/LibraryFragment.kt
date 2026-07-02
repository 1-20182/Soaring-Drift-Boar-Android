package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.google.android.material.tabs.TabLayoutMediator
import com.melodyflow.app.R
import com.melodyflow.app.util.Logger
import com.melodyflow.app.viewmodel.LibraryViewModel
import kotlinx.coroutines.launch

/**
 * MelodyFlow 3.0 我的库屏。
 *
 * 结构：
 * - 顶部标题「我的」+ 设置按钮
 * - TabLayout（在线收藏 / 本地歌曲）+ ViewPager2
 * - ViewPager2 装载 FavoritesTabFragment / LocalSongsFragment
 *
 * 类名保留 `LibraryFragment`，由 MainPagerAdapter 直接引用。
 */
class LibraryFragment : Fragment() {

    private val viewModel: LibraryViewModel by viewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_library, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        Logger.d(TAG, "onViewCreated")

        setupViewPager(view)
        setupSettings(view)
        observeViewModel()
    }

    private fun setupViewPager(view: View) {
        val viewPager = view.findViewById<androidx.viewpager2.widget.ViewPager2>(R.id.viewPager)
        val tabLayout = view.findViewById<com.google.android.material.tabs.TabLayout>(R.id.tabLayout)

        viewPager.adapter = LibraryPagerAdapter(this)

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = when (position) {
                0 -> "在线收藏"
                1 -> "本地歌曲"
                else -> ""
            }
        }.attach()
    }

    private fun setupSettings(view: View) {
        view.findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(requireContext(), SettingsActivity::class.java))
        }
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    // 库数据由子 Fragment（FavoritesTabFragment / LocalSongsFragment）
                    // 通过 activityViewModels 自行观察，此处仅保留 hook 供未来扩展。
                }
            }
        }
    }

    /** ViewPager2 适配器：在线收藏 / 本地歌曲。 */
    private inner class LibraryPagerAdapter(fragment: Fragment) : FragmentStateAdapter(fragment) {
        override fun getItemCount(): Int = 2

        override fun createFragment(position: Int): Fragment = when (position) {
            0 -> FavoritesTabFragment()
            1 -> LocalSongsFragment()
            else -> FavoritesTabFragment()
        }
    }

    companion object {
        private const val TAG = "LibraryFragment"
    }
}
