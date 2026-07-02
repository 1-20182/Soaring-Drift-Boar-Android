package com.melodyflow.app.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.melodyflow.app.R
import com.melodyflow.app.model.Song

/** 专辑聚合组：同名专辑的歌曲集合，用于专辑搜索 Tab 展示。 */
data class AlbumGroup(
    val name: String,
    val artist: String,
    val coverUrl: String,
    val songs: List<Song>
)

class AlbumAdapter(
    private val onItemClick: (AlbumGroup, Int) -> Unit
) : ListAdapter<AlbumGroup, AlbumAdapter.AlbumViewHolder>(AlbumDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlbumViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_album_card, parent, false)
        return AlbumViewHolder(view)
    }

    override fun onBindViewHolder(holder: AlbumViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class AlbumViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val ivCover: ImageView = view.findViewById(R.id.ivCover)
        private val tvTitle: TextView = view.findViewById(R.id.tvTitle)
        private val tvArtist: TextView = view.findViewById(R.id.tvArtist)

        fun bind(album: AlbumGroup) {
            tvTitle.text = album.name
            tvArtist.text = "${album.artist} · ${album.songs.size}首"
            if (album.coverUrl.isNotBlank()) {
                Glide.with(ivCover).load(album.coverUrl).centerCrop()
                    .placeholder(R.drawable.ic_music_note)
                    .error(R.drawable.ic_music_note)
                    .into(ivCover)
            } else {
                ivCover.setImageResource(R.drawable.ic_music_note)
            }
            itemView.setOnClickListener { onItemClick(album, bindingAdapterPosition) }
        }
    }
}

private class AlbumDiffCallback : DiffUtil.ItemCallback<AlbumGroup>() {
    override fun areItemsTheSame(oldItem: AlbumGroup, newItem: AlbumGroup) =
        oldItem.name == newItem.name && oldItem.artist == newItem.artist

    override fun areContentsTheSame(oldItem: AlbumGroup, newItem: AlbumGroup) =
        oldItem == newItem
}
