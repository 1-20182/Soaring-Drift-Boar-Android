package com.melodyflow.app.ui

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.melodyflow.app.R
import com.melodyflow.app.data.FollowArtistStore
import com.melodyflow.app.data.FollowedArtist

/**
 * 关注的艺人（设计稿屏③「资料库 · 更多 · 关注的艺人」）。
 * 本地存储关注的艺人，点击跳转搜索该艺人，可添加 / 取消关注。
 */
class FollowArtistActivity : AppCompatActivity() {

    private lateinit var tvCount: TextView
    private lateinit var rvArtists: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var btnAdd: Button
    private val adapter = ArtistAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_follow_artist)

        FollowArtistStore.init(applicationContext)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        tvCount = findViewById(R.id.tvCount)
        rvArtists = findViewById(R.id.rvArtists)
        tvEmpty = findViewById(R.id.tvEmpty)
        btnAdd = findViewById(R.id.btnAdd)

        rvArtists.layoutManager = LinearLayoutManager(this)
        rvArtists.adapter = adapter

        btnAdd.setOnClickListener { showAddDialog() }

        refresh()
    }

    private fun refresh() {
        val list = FollowArtistStore.getFollowed()
        adapter.submitList(list)
        tvCount.text = if (list.isEmpty()) "还没有关注的艺人" else "已关注 ${list.size} 位艺人"
        tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showAddDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "输入艺人名"
            setPadding(
                resources.getDimensionPixelSize(R.dimen.lga_sp_4),
                resources.getDimensionPixelSize(R.dimen.lga_sp_3),
                resources.getDimensionPixelSize(R.dimen.lga_sp_4),
                resources.getDimensionPixelSize(R.dimen.lga_sp_3)
            )
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("添加关注的艺人")
            .setView(input)
            .setPositiveButton("关注") { _, _ ->
                val name = input.text.toString().trim()
                if (FollowArtistStore.add(name)) {
                    refresh()
                    Toast.makeText(this, "已关注 $name", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "艺人名无效或已关注", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun onArtistClick(artist: FollowedArtist) {
        // 跳转主页搜索该艺人（MainActivity 读取 search_query 触发自动搜索）
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                putExtra("search_query", artist.name)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
        )
    }

    private class ArtistAdapter : ListAdapter<FollowedArtist, ArtistAdapter.VH>(DIFF) {

        companion object {
            private val DIFF = object : DiffUtil.ItemCallback<FollowedArtist>() {
                override fun areItemsTheSame(a: FollowedArtist, b: FollowedArtist) = a.name == b.name
                override fun areContentsTheSame(a: FollowedArtist, b: FollowedArtist) = a == b
            }

            private val COVERS = intArrayOf(
                R.drawable.lga_cover_1,
                R.drawable.lga_cover_2,
                R.drawable.lga_cover_3,
                R.drawable.lga_cover_4,
                R.drawable.lga_cover_5,
                R.drawable.lga_cover_6
            )
        }

        class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
            val avatar: TextView = itemView.findViewById(R.id.avatar)
            val tvName: TextView = itemView.findViewById(R.id.tvName)
            val btnRemove: ImageButton = itemView.findViewById(R.id.btnRemove)
        }

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): VH {
            val v = android.view.LayoutInflater.from(parent.context)
                .inflate(R.layout.item_follow_artist, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val a = getItem(position)
            holder.avatar.setBackgroundResource(COVERS[a.accent.coerceIn(0, 5)])
            holder.avatar.text = a.name.firstOrNull()?.uppercase() ?: "?"
            holder.tvName.text = a.name
            holder.itemView.setOnClickListener { (holder.itemView.context as? FollowArtistActivity)?.onArtistClick(a) }
            holder.btnRemove.setOnClickListener {
                FollowArtistStore.remove(a.name)
                (holder.itemView.context as? FollowArtistActivity)?.refresh()
            }
        }
    }
}
