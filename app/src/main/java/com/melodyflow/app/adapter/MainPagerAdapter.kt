package com.melodyflow.app.adapter

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.melodyflow.app.ui.HomeFragmentV3
import com.melodyflow.app.ui.SearchFragment
import com.melodyflow.app.ui.LibraryFragment

class MainPagerAdapter(fragmentActivity: FragmentActivity) : FragmentStateAdapter(fragmentActivity) {

    // ponytail: AI 推荐 Tab 已合并到首页（HomeFragmentV3 三场景 SegmentedButton）
    override fun getItemCount(): Int = 3

    override fun createFragment(position: Int): Fragment {
        return when (position) {
            0 -> HomeFragmentV3()
            1 -> SearchFragment()
            2 -> LibraryFragment()
            else -> HomeFragmentV3()
        }
    }
}
