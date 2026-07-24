package com.luanming.carmusic.model

data class Song(
    val id: Long,
    val name: String,
    val artist: String,
    val album: String,
    val coverUrl: String,
    /** 本地歌曲的本地文件路径（直连 MediaPlayer 播放，不走代理）。在线歌曲为 null */
    val localPath: String? = null,
    /** 本地歌曲：内嵌/同目录 .lrc/联网拉取的封面图本地路径（优先级高于 coverUrl） */
    val coverLocal: String? = null,
    /** 本地歌曲：解析出的 .lrc 歌词文件本地路径（含联网拉取的缓存） */
    val lyricLocal: String? = null
)
