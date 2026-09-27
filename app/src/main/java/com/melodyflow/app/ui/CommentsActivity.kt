package com.melodyflow.app.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.melodyflow.app.R
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.model.Song
import com.melodyflow.app.util.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 歌曲精选评论展示页。
 * 从网易云 163api 拉取前 50 条热门评论，列表展示。
 */
class CommentsActivity : AppCompatActivity() {

    private lateinit var rvComments: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var adapter: CommentAdapter

    private val repo by lazy { MusicRepository.getInstance(application) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_comments)

        val song = if (android.os.Build.VERSION.SDK_INT >= 33)
            intent.getParcelableExtra("song", Song::class.java)
        else
            intent.getParcelableExtra("song")

        findViewById<View>(R.id.toolbarComments)?.setOnClickListener { finish() }

        rvComments = findViewById(R.id.rvComments)
        tvEmpty = findViewById(R.id.tvEmptyComments)
        adapter = CommentAdapter()
        rvComments.adapter = adapter
        rvComments.layoutManager = LinearLayoutManager(this)

        if (song == null) {
            tvEmpty.text = "未获取到歌曲信息"
            tvEmpty.visibility = View.VISIBLE
            return
        }

        loadComments(song)
    }

    private fun loadComments(song: Song) {
        tvEmpty.text = "加载中..."
        tvEmpty.visibility = View.VISIBLE

        lifecycleScope.launch {
            val rawJson = withContext(Dispatchers.IO) {
                repo.getHotComments(song.id)
            }
            if (rawJson == null) {
                // ponytail: A04——精选评论仅网易云有链路（163api+官方兜底），他源歌无评论接口。
                // 明确区分文案，避免笼统的「无法获取评论」让用户误以为功能坏了。
                tvEmpty.text = if (song.source.isNotBlank() && song.source != "netease")
                    "该音源暂不支持查看精选评论" else "暂无评论或无法获取评论"
                return@launch
            }
            val comments = parseComments(rawJson)
            if (comments.isEmpty()) {
                tvEmpty.text = "暂无精选评论"
                tvEmpty.visibility = View.VISIBLE
                rvComments.visibility = View.GONE
            } else {
                tvEmpty.visibility = View.GONE
                rvComments.visibility = View.VISIBLE
                adapter.submitList(comments)
            }
        }
    }

    /** 解析网易云 comment/music 返回值，优先取 hotComments，再取 comments。 */
    private fun parseComments(json: String): List<CommentItem> {
        return try {
            val obj = JSONObject(json)
            if (obj.optInt("code") != 200) return emptyList()
            val arr = obj.optJSONArray("hotComments") ?: obj.optJSONArray("comments") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val c = arr.optJSONObject(i) ?: return@mapNotNull null
                val user = c.optJSONObject("user") ?: return@mapNotNull null
                CommentItem(
                    nickname = user.optString("nickname", "匿名用户"),
                    avatarUrl = user.optString("avatarUrl", ""),
                    content = c.optString("content", ""),
                    likedCount = c.optInt("likedCount", 0),
                    time = c.optLong("time", 0L),
                    commentId = c.optLong("commentId", 0L)
                )
            }
        } catch (e: Exception) {
            Logger.e("CommentsActivity", "parse error: ${e.message}")
            emptyList()
        }
    }

    // ===== 数据类 =====

    data class CommentItem(
        val nickname: String,
        val avatarUrl: String,
        val content: String,
        val likedCount: Int,
        val time: Long,
        val commentId: Long
    )

    // ===== Adapter =====

    class CommentAdapter : RecyclerView.Adapter<CommentViewHolder>() {
        private var items: List<CommentItem> = emptyList()

        fun submitList(list: List<CommentItem>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CommentViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_comment, parent, false)
            return CommentViewHolder(view)
        }

        override fun onBindViewHolder(h: CommentViewHolder, i: Int) = h.bind(items[i])
        override fun getItemCount() = items.size
    }

    class CommentViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val avatar: ShapeableImageView = itemView.findViewById(R.id.ivCommentAvatar)
        private val nickname: TextView = itemView.findViewById(R.id.tvCommentNickname)
        private val content: TextView = itemView.findViewById(R.id.tvCommentContent)
        private val likes: TextView = itemView.findViewById(R.id.tvCommentLikes)
        private val time: TextView = itemView.findViewById(R.id.tvCommentTime)

        fun bind(item: CommentItem) {
            nickname.text = item.nickname
            content.text = item.content
            likes.text = item.likedCount.toString()
            time.text = formatTime(item.time)
            // ponytail: 代码设定圆形头像——36dp 转 px 作为半径
            val radius = avatar.resources.displayMetrics.density * 18f
            avatar.shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setAllCorners(CornerFamily.ROUNDED, radius)
                .build()
            if (item.avatarUrl.isNotBlank()) {
                Glide.with(avatar).load(item.avatarUrl).into(avatar)
            }
        }

        private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())

        private fun formatTime(ms: Long): String {
            if (ms <= 0) return ""
            return dateFmt.format(Date(ms))
        }
    }
}