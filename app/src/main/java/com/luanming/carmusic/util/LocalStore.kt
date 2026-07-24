package com.luanming.carmusic.util

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 本地歌曲扫描结果的持久化（存为应用私有文件 local_songs.json）。
 * 仅保存路径与基础元数据，不保存任何账号信息。
 */
object LocalStore {
    private const val FILE = "local_songs.json"

    data class LocalSong(
        val path: String,
        val title: String,
        val artist: String,
        val album: String,
        val duration: Long,
        /** 内嵌/联网拉取的封面图本地路径 */
        val artPath: String = "",
        /** 同目录 .lrc/内嵌/联网拉取的歌词文件本地路径 */
        val lyricPath: String = ""
    )

    fun file(ctx: Context): File = File(ctx.filesDir, FILE)

    fun save(ctx: Context, songs: List<LocalSong>) {
        try {
            val arr = JSONArray()
            songs.forEach {
                val o = JSONObject()
                o.put("path", it.path)
                o.put("title", it.title)
                o.put("artist", it.artist)
                o.put("album", it.album)
                o.put("duration", it.duration)
                o.put("artPath", it.artPath)
                o.put("lyricPath", it.lyricPath)
                arr.put(o)
            }
            file(ctx).writeText(arr.toString())
        } catch (e: Exception) {
            // 忽略写入失败
        }
    }

    fun load(ctx: Context): List<LocalSong> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            val list = ArrayList<LocalSong>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    LocalSong(
                        o.getString("path"),
                        o.optString("title", ""),
                        o.optString("artist", ""),
                        o.optString("album", ""),
                        o.optLong("duration", 0L),
                        o.optString("artPath", ""),
                        o.optString("lyricPath", "")
                    )
                )
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 更新某首歌的封面/歌词本地路径（用于联网拉取后回写缓存） */
    fun updateMeta(ctx: Context, path: String, artPath: String, lyricPath: String) {
        val all = load(ctx).toMutableList()
        val idx = all.indexOfFirst { it.path == path }
        if (idx < 0) return
        all[idx] = all[idx].copy(artPath = artPath, lyricPath = lyricPath)
        save(ctx, all)
    }

    fun count(ctx: Context): Int = load(ctx).size
}
