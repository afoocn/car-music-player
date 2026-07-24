package com.luanming.carmusic.model

data class Playlist(
    val id: Long,
    val name: String,
    val coverUrl: String,
    val songs: List<Song>
)

data class PlaylistBrief(
    val id: Long,
    val name: String,
    val coverUrl: String
)
