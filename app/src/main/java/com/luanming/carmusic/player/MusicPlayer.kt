package com.luanming.carmusic.player

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.AsyncTask
import android.os.Handler
import android.os.Looper
import com.luanming.carmusic.api.ApiClient
import com.luanming.carmusic.model.Song
import com.luanming.carmusic.player.ProxyServer
import com.luanming.carmusic.util.CarLog
import com.luanming.carmusic.util.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.Random

/**
 * 全局单例播放器。音频地址来自网易云（HTTPS），
 * 通过本地代理 ProxyServer（http://127.0.0.1:PORT/proxy?u=...）在 4.2 上流式播放，
 * 既绕开 MediaDataSource（API 23 才有），又让原生 MediaPlayer 无需直连 HTTPS。
 */
object MusicPlayer {
    /** 播放模式 */
    const val MODE_ORDER = 0
    const val MODE_LOOP_ALL = 1
    const val MODE_LOOP_ONE = 2
    const val MODE_SHUFFLE = 3

    private var mp: MediaPlayer? = null
    private var queue: List<Song> = emptyList()
    private var index = 0
    private var appCtx: Context? = null
    var current: Song? = null
        private set
    var listener: Listener? = null
    private val extraListeners = ArrayList<Listener>()
    /** 前台保活服务等需要常驻监听播放状态，又不与 UI 的 listener 冲突 */
    fun addListener(l: Listener) { if (!extraListeners.contains(l)) extraListeners.add(l) }
    fun removeListener(l: Listener) { extraListeners.remove(l) }
    private inline fun fire(action: (Listener) -> Unit) {
        listener?.let(action)
        for (l in extraListeners) action(l)
    }
    var playMode = MODE_LOOP_ALL
        private set

    /** 启动时从持久化恢复的位置，恢复后一次清零 */
    private var resumeFromMs = 0

    private val handler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            mp?.let {
                if (it.isPlaying) {
                    val pos = it.currentPosition
                    val dur = it.duration
                    fire { l -> l.onProgress(pos, dur) }
                    saveProgress(it.currentPosition)
                }
            }
            // 把「当前歌经代理缓冲/下载的完成度」同步给 UI 的缓存进度条（强调色）
            fire { l -> l.onCacheProgress(ProxyServer.getCurrentDownloadProgress()) }
            handler.postDelayed(this, 1000)
        }
    }

    /** 是否已 prepare 完成（用于区分「缓冲中」与「播放中」） */
    @Volatile
    private var prepared = false
    /** 缓冲期间周期性把下载进度推给 UI（每 500ms），播放开始即停止 */
    private val bufferRunnable = object : Runnable {
        override fun run() {
            if (prepared) return
            fire { l -> l.onBufferingProgress(ProxyServer.getCurrentDownloadProgress()) }
            handler.postDelayed(this, 500)
        }
    }

    fun initMode(ctx: Context) {
        playMode = Settings.getPlayMode(ctx)
    }

    fun setPlayMode(ctx: Context, mode: Int) {
        playMode = mode
        Settings.setPlayMode(ctx, mode)
        fire { it.onPlayModeChanged(mode) }
    }

    fun playQueue(ctx: Context, songs: List<Song>, start: Int) {
        if (songs.isEmpty()) return
        appCtx = ctx.applicationContext
        queue = songs
        index = start.coerceIn(0, songs.size - 1)
        resumeFromMs = 0
        saveState()
        playCurrent()
    }

    /** 从持久化恢复上一次的队列与曲目（不自动播放，等待用户点继续） */
    fun restoreState(ctx: Context) {
        appCtx = ctx.applicationContext
        if (queue.isNotEmpty()) return // 已经加载队列，不覆盖
        val json = Settings.getLastQueue(ctx)
        if (json.isBlank()) return
        try {
            val arr = JSONArray(json)
            val restored = ArrayList<Song>(arr.length())
            for (i in 0 until arr.length()) {
                restored.add(songFromJson(arr.getJSONObject(i)))
            }
            queue = restored
            index = Settings.getLastIndex(ctx).coerceIn(0, (queue.size - 1).coerceAtLeast(0))
            resumeFromMs = Settings.getLastPosition(ctx)
            current = queue.getOrNull(index)
            current?.let { song -> fire { it.onSongChanged(song) } }
        } catch (e: Exception) {
            queue = emptyList()
            index = 0
            current = null
            resumeFromMs = 0
        }
    }

    private fun playCurrent() {
        if (index < 0 || index >= queue.size) return
        val song = queue[index]
        current = song
        startKeepAlive()
        releaseMp()
        fire { it.onSongChanged(song) }
        if (!song.localPath.isNullOrEmpty()) {
            playLocal(song.localPath!!)
        } else {
            // 用并行线程池取播放地址：避免 AsyncTask 默认串行执行器在弱网下把
            // 连续「播放/下一首/上一首」的请求排队堵住，导致界面像「老年模式」没反应
            FetchUrlTask(song.id).executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR)
        }
    }

    /** 本地音频文件：直接交给原生 MediaPlayer（文件路径），不走代理 */
    private fun playLocal(path: String) {
        val m = MediaPlayer()
        mp = m
        ProxyServer.setCurrentUrl(null) // 本地文件不走代理，清空进度追踪
        try {
            m.setDataSource(path)
        } catch (e: IOException) {
            CarLog.e("PLAY", e)
            fire { it.onError("本地文件无法播放：${e.message}") }
            return
        }
        m.setOnPreparedListener {
            seekAndStart(it)
            val s = current ?: return@setOnPreparedListener
            fire { it.onPlay(s) }
            handler.post(progressRunnable)
        }
        m.setOnCompletionListener { next() }
        m.setOnErrorListener { _, what, extra ->
            CarLog.d("PLAY", "local error what=$what extra=$extra")
            fire { it.onError("本地文件解码失败") }; true
        }
        try {
            m.prepareAsync()
        } catch (e: IllegalStateException) {
            fire { it.onError("本地文件准备失败") }
        }
    }

    private class FetchUrlTask(private val songId: Long) :
        AsyncTask<Void, Void, String?>() {
        override fun doInBackground(vararg params: Void?): String? {
            val ctx = appCtx ?: return null
            val quality = Settings.getQuality(ctx)
            return ApiClient.getSongUrl(songId, quality)
        }

        override fun onPostExecute(url: String?) {
            if (songId != current?.id) return // 播放队列已切换
            if (url.isNullOrEmpty()) {
                // 取不到播放地址：多为无版权 / 会员鉴权未通过接口未返回地址
                CarLog.d("PLAY", "no url for song $songId -> 提示无版权/未返回地址")
                fire { it.onError("无版权，或接口未返回播放地址（会员鉴权可能未生效）") }
                return
            }
            // 用真实音频地址起播（内部含自动重试）
            playUrl(songId, url, 0)
        }
    }

    /**
     * 用真实音频地址创建 MediaPlayer 并通过本地代理播放。
     * 关键：MediaPlayer 报瞬时错误（如 what=38 extra=0，多为首次拉取上游 CDN/TLS 未就绪）
     * 时，不再仅弹错让用户手动重按，而是自动用同一地址重试（最多 3 次，间隔 2 秒），
     * 往往稍候即可成功——直接对应「报错后等十来秒再按又能播」的现象。
     * 播放地址准备期间通过 onBuffering / onBufferingProgress 通知 UI 显示「缓冲中 X%」。
     */
    private fun playUrl(songId: Long, url: String, retry: Int) {
        if (songId != current?.id) return // 播放队列已切换，放弃
        ProxyServer.setCurrentUrl(url) // 标记当前播放歌曲，仅它的下载进度同步给 UI
        prepared = false
        handler.removeCallbacks(bufferRunnable)
        handler.post(bufferRunnable)
        fire { it.onBuffering(true) }
        val m = MediaPlayer()
        mp = m
        try {
            // 把真实 HTTPS 地址交给本地代理，MediaPlayer 走 http 即可播放
            val proxy = "http://127.0.0.1:${ProxyServer.PORT}/proxy?u=" +
                    URLEncoder.encode(url, "UTF-8")
            m.setDataSource(proxy)
        } catch (e: IOException) {
            // 代理失败兜底：部分 4.2 内核可直接播 HTTPS，先试直连
            CarLog.e("PLAY", e)
            try {
                m.setDataSource(url)
            } catch (e2: IOException) {
                CarLog.e("PLAY", e2)
                prepared = true
                handler.removeCallbacks(bufferRunnable)
                fire { it.onBuffering(false) }
                fire { it.onError("网络/代理异常，无法播放（检查车机联网与本地代理）") }
                return
            }
        }
        m.setOnPreparedListener {
            prepared = true
            handler.removeCallbacks(bufferRunnable)
            fire { it.onBuffering(false) }
            seekAndStart(it)
            val s = current ?: return@setOnPreparedListener
            fire { it.onPlay(s) }
            handler.post(progressRunnable)
        }
        m.setOnCompletionListener { next() }
        m.setOnErrorListener { _, what, extra ->
            CarLog.d("PLAY", "media error what=$what extra=$extra url=${url.take(48)} retry=$retry")
            // 播放失败多半是命中了损坏/无效的缓存文件：先清掉该地址缓存，重试时强制重新下载
            ProxyServer.dropCache(url)
            prepared = true
            handler.removeCallbacks(bufferRunnable)
            fire { it.onBuffering(false) }
            if (retry < 3) {
                // 瞬时错误自动重试：释放坏掉的 MediaPlayer，2 秒后用同一地址重新起播
                CarLog.d("PLAY", "auto retry ${retry + 1}/3 after 2s (cache dropped, re-download)")
                releaseMp()
                handler.postDelayed({ playUrl(songId, url, retry + 1) }, 2000)
                true
            } else {
                fire { it.onError("解码/播放错误（what=$what extra=$extra）") }
                true
            }
        }
        try {
            m.prepareAsync()
        } catch (e: IllegalStateException) {
            prepared = true
            handler.removeCallbacks(bufferRunnable)
            fire { it.onBuffering(false) }
            fire { it.onError("播放器准备失败") }
        }
    }

    /** 准备完成后：若存在恢复位置则 seek，然后播放 */
    private fun seekAndStart(mp: MediaPlayer) {
        try {
            if (resumeFromMs > 0) {
                mp.seekTo(resumeFromMs)
                resumeFromMs = 0
            }
            mp.start()
        } catch (e: IllegalStateException) {
        }
    }

    fun toggle() {
        val m = mp
        if (m != null) {
            try {
                if (m.isPlaying) {
                    m.pause()
                    saveProgress(m.currentPosition)
            } else {
                m.start()
                startKeepAlive()
            }
            fire { it.onToggle(m.isPlaying) }
            } catch (e: IllegalStateException) {
            }
            return
        }
        // 没有 MediaPlayer：可能是启动恢复状态，用户点击继续播放
        val c = current
        if (c != null && queue.isNotEmpty()) {
            playCurrent()
        }
    }

    fun next() {
        if (queue.isEmpty()) return
        when (playMode) {
            MODE_LOOP_ONE -> playCurrent()
            MODE_SHUFFLE -> {
                if (queue.size <= 1) { playCurrent(); return }
                var n = index
                while (n == index) n = Random().nextInt(queue.size)
                index = n
                resumeFromMs = 0
                playCurrent()
            }
            MODE_LOOP_ALL -> {
                index = (index + 1) % queue.size
                resumeFromMs = 0
                playCurrent()
            }
            else -> { // 顺序播放
                if (index < queue.size - 1) {
                    index++
                    resumeFromMs = 0
                    playCurrent()
                } else {
                    stopKeepAlive()
                    fire { it.onPlaylistEnd() }
                }
            }
        }
        saveIndex()
    }

    fun prev() {
        if ((mp?.currentPosition ?: 0) > 3000) {
            mp?.seekTo(0)
            saveProgress(0)
            return
        }
        if (queue.isEmpty()) return
        when (playMode) {
            MODE_LOOP_ONE -> playCurrent()
            MODE_SHUFFLE -> {
                if (queue.size <= 1) { playCurrent(); return }
                var n = index
                while (n == index) n = Random().nextInt(queue.size)
                index = n
                resumeFromMs = 0
                playCurrent()
            }
            MODE_LOOP_ALL -> {
                index = (index - 1 + queue.size) % queue.size
                resumeFromMs = 0
                playCurrent()
            }
            else -> {
                if (index > 0) {
                    index--
                    resumeFromMs = 0
                    playCurrent()
                }
            }
        }
        saveIndex()
    }

    /** 跳播到队列中指定位置 */
    fun playAt(pos: Int) {
        if (pos < 0 || pos >= queue.size) return
        index = pos
        resumeFromMs = 0
        playCurrent()
        saveIndex()
    }

    fun currentIndex(): Int = index
    fun queue(): List<Song> = queue

    /** 启动前台保活服务（通知 + 唤醒锁），保证切后台后仍能连续播放 */
    private fun startKeepAlive() {
        val ctx = appCtx ?: return
        try {
            ctx.startService(Intent(ctx, PlaybackService::class.java))
        } catch (e: Exception) {
        }
    }

    /** 停止保活服务并释放唤醒锁 */
    private fun stopKeepAlive() {
        val ctx = appCtx ?: return
        try {
            ctx.stopService(Intent(ctx, PlaybackService::class.java))
        } catch (e: Exception) {
        }
    }

    /** 追加一首歌到当前队列末尾 */
    fun appendToQueue(ctx: Context, song: Song) {
        appCtx = ctx.applicationContext
        val list = ArrayList(queue)
        list.add(song)
        queue = list
        saveState()
    }

    /** 清空当前播放队列 */
    fun clearQueue(ctx: Context) {
        appCtx = ctx.applicationContext
        stop()
        queue = emptyList()
        index = 0
        current = null
        saveState()
    }

    /** 把一首歌插到当前歌曲的下一首位置 */
    fun playNext(ctx: Context, song: Song) {
        appCtx = ctx.applicationContext
        val list = ArrayList(queue)
        val insertAt = (index + 1).coerceIn(0, list.size)
        list.add(insertAt, song)
        queue = list
        saveState()
    }
    fun currentPosition(): Int = try { mp?.currentPosition ?: 0 } catch (e: IllegalStateException) { 0 }

    fun seek(ms: Int) {
        try {
            mp?.seekTo(ms)
            saveProgress(ms)
        } catch (e: IllegalStateException) {}
    }

    fun isPlaying(): Boolean = try { mp?.isPlaying ?: false } catch (e: IllegalStateException) { false }

    fun stop() {
        stopKeepAlive()
        saveProgress(currentPosition())
        releaseMp()
        ProxyServer.setCurrentUrl(null)
        current = null
        fire { it.onStopped() }
    }

    private fun releaseMp() {
        handler.removeCallbacks(progressRunnable)
        mp?.setOnPreparedListener(null)
        mp?.setOnCompletionListener(null)
        mp?.setOnErrorListener(null)
        try { mp?.release() } catch (e: IllegalStateException) {}
        mp = null
    }

    // ---- 状态持久化 ----
    private var lastSaveTs = 0L

    private fun saveState() {
        val ctx = appCtx ?: return
        index = currentIndex().coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        Settings.setLastIndex(ctx, index)
        Settings.setLastQueue(ctx, queueToJson(queue))
        Settings.setLastSavedAt(ctx, System.currentTimeMillis())
    }

    /** 仅持久化当前位置索引（切歌 / 上下首时调用），避免每次都序列化整条队列进 SharedPreferences。
     *  队列内容变化（playQueue / 追加 / 插播 / 清空）仍走 saveState() 全量保存。 */
    private fun saveIndex() {
        val ctx = appCtx ?: return
        index = currentIndex().coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        Settings.setLastIndex(ctx, index)
    }

    private fun saveProgress(pos: Int) {
        val ctx = appCtx ?: return
        val now = System.currentTimeMillis()
        if (now - lastSaveTs < 500) return
        lastSaveTs = now
        Settings.setLastPosition(ctx, pos.coerceAtLeast(0))
    }

    private fun queueToJson(songs: List<Song>): String {
        val arr = JSONArray()
        for (s in songs) {
            arr.put(songToJson(s))
        }
        return arr.toString()
    }

    private fun songToJson(s: Song): JSONObject {
        return JSONObject().apply {
            put("id", s.id)
            put("name", s.name)
            put("artist", s.artist)
            put("album", s.album)
            put("coverUrl", s.coverUrl)
            put("localPath", s.localPath ?: "")
            put("coverLocal", s.coverLocal ?: "")
            put("lyricLocal", s.lyricLocal ?: "")
        }
    }

    private fun songFromJson(o: JSONObject): Song {
        return Song(
            id = o.optLong("id", 0L),
            name = o.optString("name", "未知歌曲"),
            artist = o.optString("artist", "未知歌手"),
            album = o.optString("album", ""),
            coverUrl = o.optString("coverUrl", ""),
            localPath = o.optString("localPath", "").takeIf { it.isNotBlank() },
            coverLocal = o.optString("coverLocal", "").takeIf { it.isNotBlank() },
            lyricLocal = o.optString("lyricLocal", "").takeIf { it.isNotBlank() }
        )
    }

    /**
     * 联网拉取本地歌曲封面/歌词后，回写当前播放曲目的本地路径并刷新 UI。
     * 队列中对应位置的 Song 同步替换，确保切歌回看时仍生效。
     */
    fun patchLocalMeta(coverLocal: String?, lyricLocal: String?) {
        val cur = current ?: return
        val updated = cur.copy(
            coverLocal = coverLocal ?: cur.coverLocal,
            lyricLocal = lyricLocal ?: cur.lyricLocal
        )
        current = updated
        if (index in queue.indices) {
            val list = ArrayList(queue)
            list[index] = updated
            queue = list
            saveState()
        }
        fire { it.onSongChanged(updated) }
    }

    interface Listener {
        fun onSongChanged(song: Song) {}
        fun onPlay(song: Song) {}
        fun onToggle(playing: Boolean) {}
        fun onProgress(cur: Int, dur: Int) {}
        /** 缓冲开始 / 结束（true=正在缓冲，false=已开始播放），用于显示/隐藏「缓冲中」 */
        fun onBuffering(active: Boolean) {}
        /** 缓冲进度（0~100）：当前歌曲经代理下载/缓存的完成度，用于进度条 secondaryProgress 与「缓冲中 X%」 */
        fun onBufferingProgress(percent: Int) {}
        /** 缓存进度（0~100）：重播/切回命中本地缓存时用于进度条 secondaryProgress */
        fun onCacheProgress(percent: Int) {}
        fun onError(reason: String = "") {}
        fun onPlaylistEnd() {}
        fun onStopped() {}
        fun onPlayModeChanged(mode: Int) {}
    }
}
