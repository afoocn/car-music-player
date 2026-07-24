package com.luanming.carmusic.util

import android.content.Context
import com.luanming.carmusic.model.Song
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本地红心收藏（仅本地点击）。
 *
 * 设计原则（v1.44 起）：
 * - 只保存「用户在播放页点 ♥ 收藏」的歌曲，**不包含网易云官方的红心**。
 *   （早期版本曾把云端「我喜欢的音乐」合并进本列表，但网易对第三方客户端写接口风控 -460，
 *    且官方红心与本地红心混在一起会让「本地红心」失真，故 v1.44 起彻底改为纯本地。）
 * - 数据持久化于独立 SharedPreferences，App 重开后仍保留。
 * - 提供「一键清除」(clearAll) 与「单个取消」(setLiked(ctx, song, false))。
 *
 * 升级迁移：v1.44 首次运行清空旧版本可能残留的「云端合并」数据，
 * 使本地红心列表从干净状态开始（旧数据无法区分本地/云端，直接重置最稳妥）。
 */
object LikedSongs {

    private const val PREF = "liked_songs"
    private const val KEY_NETEASE = "netease_ids"
    private const val KEY_LOCAL = "local_paths"
    private const val KEY_SONGS = "songs"
    private const val KEY_MIGRATED = "migrated_local_only_v144"

    @Volatile
    private var migrated = false

    /** 升级迁移：清空旧版可能残留的云端合并数据，保证本地红心纯净 */
    private fun migrate(ctx: Context) {
        if (migrated) return
        synchronized(this) {
            if (migrated) return
            val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            if (!sp.getBoolean(KEY_MIGRATED, false)) {
                sp.edit()
                    .remove(KEY_NETEASE)
                    .remove(KEY_LOCAL)
                    .remove(KEY_SONGS)
                    .putBoolean(KEY_MIGRATED, true)
                    .apply()
                CarLog.d("LikedSongs migrate: cleared legacy merged data (local-only v144)")
            }
            migrated = true
        }
    }

    private fun neteaseSet(ctx: Context): MutableSet<Long> {
        migrate(ctx)
        val arr = JSONArray(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_NETEASE, "[]") ?: "[]")
        val s = LinkedHashSet<Long>()
        for (i in 0 until arr.length()) s.add(arr.optLong(i))
        return s
    }

    private fun saveNetease(ctx: Context, set: Set<Long>) {
        val arr = JSONArray()
        set.forEach { arr.put(it) }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_NETEASE, arr.toString()).apply()
    }

    private fun localSet(ctx: Context): MutableSet<String> {
        migrate(ctx)
        val arr = JSONArray(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_LOCAL, "[]") ?: "[]")
        val s = LinkedHashSet<String>()
        for (i in 0 until arr.length()) s.add(arr.optString(i))
        return s
    }

    private fun saveLocal(ctx: Context, set: Set<String>) {
        val arr = JSONArray()
        set.forEach { arr.put(it) }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_LOCAL, arr.toString()).apply()
    }

    private fun songsList(ctx: Context): MutableList<Song> {
        migrate(ctx)
        val arr = JSONArray(ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_SONGS, "[]") ?: "[]")
        val list = ArrayList<Song>()
        for (i in 0 until arr.length()) {
            try { list.add(fromJson(arr.getJSONObject(i))) } catch (e: Exception) { /* skip bad */ }
        }
        return list
    }

    private fun saveSongs(ctx: Context, list: List<Song>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_SONGS, arr.toString()).apply()
    }

    /** 当前歌曲是否已红心（仅依据本地点击收藏判定） */
    fun isLiked(ctx: Context, song: Song): Boolean {
        return if (song.localPath != null) {
            localSet(ctx).contains(song.localPath)
        } else {
            neteaseSet(ctx).contains(song.id)
        }
    }

    /** 「本地红心」完整歌单（仅本地点击，不含云端官方红心），供列表展示与播放 */
    fun getLikedSongs(ctx: Context): List<Song> = songsList(ctx)

    /** 红心歌曲数量 */
    fun count(ctx: Context): Int = songsList(ctx).size

    /** 写入/移除某首歌的红心标记（仅更新本地，不触发网络）。like=true 收藏，false 取消。 */
    fun setLiked(ctx: Context, song: Song, liked: Boolean) {
        if (song.localPath != null) {
            val s = localSet(ctx)
            if (liked) s.add(song.localPath) else s.remove(song.localPath)
            saveLocal(ctx, s)
        } else {
            val s = neteaseSet(ctx)
            if (liked) s.add(song.id) else s.remove(song.id)
            saveNetease(ctx, s)
        }
        // 同步维护完整 Song 列表（供「本地红心」歌单）
        val list = songsList(ctx)
        val idx = list.indexOfFirst { same(it, song) }
        if (liked) {
            if (idx < 0) list.add(song)
        } else {
            if (idx >= 0) list.removeAt(idx)
        }
        saveSongs(ctx, list)
    }

    /** 取消单首红心（等价于 setLiked(ctx, song, false)） */
    fun removeLiked(ctx: Context, song: Song) = setLiked(ctx, song, false)

    /** 一键清除：清空所有本地红心 */
    fun clearAll(ctx: Context) {
        migrate(ctx)
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .remove(KEY_NETEASE)
            .remove(KEY_LOCAL)
            .remove(KEY_SONGS)
            .apply()
        CarLog.d("LikedSongs clearAll: removed all local likes")
    }

    private fun same(a: Song, b: Song): Boolean =
        if (a.localPath != null || b.localPath != null) a.localPath == b.localPath
        else a.id == b.id

    private fun toJson(s: Song): JSONObject = JSONObject().apply {
        put("id", s.id)
        put("name", s.name)
        put("artist", s.artist)
        put("album", s.album)
        put("coverUrl", s.coverUrl ?: "")
        put("localPath", s.localPath ?: "")
        put("coverLocal", s.coverLocal ?: "")
        put("lyricLocal", s.lyricLocal ?: "")
    }

    private fun fromJson(o: JSONObject): Song = Song(
        id = o.optLong("id"),
        name = o.optString("name"),
        artist = o.optString("artist"),
        album = o.optString("album"),
        coverUrl = o.optString("coverUrl"),
        localPath = o.optString("localPath").ifEmpty { null },
        coverLocal = o.optString("coverLocal").ifEmpty { null },
        lyricLocal = o.optString("lyricLocal").ifEmpty { null },
    )
}
