package com.melodyflow.app.adapter

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.viewpager2.adapter.FragmentStateAdapter
import com.melodyflow.app.ui.HomeFragmentV3
import com.melodyflow.app.ui.SearchFragment
import com.melodyflow.app.ui.QishuiFragment
import com.melodyflow.app.ui.LibraryFragment

class MainPagerAdapter(fragmentActivity: FragmentActivity) : FragmentStateAdapter(fragmentActivity) {

    override fun getItemCount(): Int = 4

    override fun createFragment(position: Int): Fragment {
        return when (position) {
            0 -> HomeFragmentV3()
            1 -> SearchFragment()
            2 -> QishuiFragment()
            3 -> LibraryFragment()
            else -> HomeFragmentV3()
        }
    }
}
