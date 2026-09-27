package com.melodyflow.app.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.melodyflow.app.R
import com.melodyflow.app.databinding.ItemPlaylistCardBinding
import com.melodyflow.app.db.PlaylistEntity

class PlaylistCardAdapter(
    private val onItemClick: (PlaylistEntity) -> Unit,
    private val onMoreClick: (PlaylistEntity) -> Unit
) : ListAdapter<PlaylistEntity, PlaylistCardAdapter.PlaylistViewHolder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlaylistViewHolder {
        val binding = ItemPlaylistCardBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return PlaylistViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PlaylistViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class PlaylistViewHolder(private val binding: ItemPlaylistCardBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(playlist: PlaylistEntity) {
            binding.tvName.text = playlist.name
            binding.tvSongCount.text = "${playlist.songCount} 首"
            val cover = playlist.coverUrl
            if (cover.isNotBlank()) {
                Glide.with(binding.root.context)
                    .load(cover)
                    .placeholder(R.drawable.ic_music_note)
                    .error(R.drawable.ic_music_note)
                    .centerCrop()
                    .into(binding.ivCover)
            } else {
                binding.ivCover.setImageResource(R.drawable.ic_music_note)
            }
            binding.root.setOnClickListener { onItemClick(playlist) }
            binding.btnMore.setOnClickListener { onMoreClick(playlist) }
        }
    }

    companion object {
        private val Diff = object : DiffUtil.ItemCallback<PlaylistEntity>() {
            override fun areItemsTheSame(oldItem: PlaylistEntity, newItem: PlaylistEntity): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: PlaylistEntity, newItem: PlaylistEntity): Boolean =
                oldItem == newItem
        }
    }
}
