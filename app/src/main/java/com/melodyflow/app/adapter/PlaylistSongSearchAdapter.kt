package com.melodyflow.app.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.melodyflow.app.R
import com.melodyflow.app.databinding.ItemPlaylistSongSearchBinding
import com.melodyflow.app.model.Song

class PlaylistSongSearchAdapter(
    private val onAddClick: (Song) -> Unit
) : ListAdapter<Song, PlaylistSongSearchAdapter.VH>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        return VH(ItemPlaylistSongSearchBinding.inflate(LayoutInflater.from(parent.context), parent, false))
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VH(private val binding: ItemPlaylistSongSearchBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(song: Song) {
            binding.tvTitle.text = song.name
            binding.tvArtist.text = song.artist
            val cover = song.getCoverUrl()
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
            binding.btnAdd.setOnClickListener { onAddClick(song) }
        }
    }

    companion object {
        private val Diff = object : DiffUtil.ItemCallback<Song>() {
            override fun areItemsTheSame(oldItem: Song, newItem: Song): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: Song, newItem: Song): Boolean =
                oldItem == newItem
        }
    }
}