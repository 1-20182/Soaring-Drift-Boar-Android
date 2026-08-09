package com.melodyflow.app.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.melodyflow.app.R

class LocalSongsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_local_songs)

        findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
            .setNavigationOnClickListener { finish() }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragmentContainer, LocalSongsFragment())
                .commit()
        }

        // ponytail: mini 播放器——Helper 内部自管生命周期（onResume 更新 / onDestroy 释放）
        com.melodyflow.app.util.MiniPlayerHelper.attach(this)
    }

    override fun onResume() {
        super.onResume()
        com.melodyflow.app.util.BackgroundManager.applyIfPending(this)
    }
}
