package com.luanming.carmusic.util

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import com.luanming.carmusic.api.ApiClient
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 本地歌曲的封面与歌词解析工具。
 *
 * 扫描阶段：提取内嵌封面（MediaMetadataRetriever.getEmbeddedPicture）与内嵌歌词；
 * 并优先读取同目录同名 .lrc 歌词文件。
 *
 * 播放阶段兜底：若本地既无内嵌也无 .lrc，且用户已登录，则按「标题 + 歌手」在网易云
 * 搜索匹配歌曲，联网拉取封面与歌词并保存到本机文件（App 私有目录），回写 LocalStore
 * 缓存，下次离线也能直接用。
 */
object LocalMeta {

    private val mainHandler = Handler(Looper.getMainLooper())
    /** 已尝试联网拉取的本地路径集合，避免重复请求（每首歌只拉一次） */
    private val attempted = HashSet<String>()

    /** 由音频路径生成一个稳定且合法的文件名 hash（32 位 36 进制） */
    fun hash(path: String): String = path.hashCode().toString(36)

    /**
     * 封面目标文件（按设置决定落点）：
     * - 自定义目录模式：<自定义目录>/<hash>.jpg
     * - 默认（与歌曲同目录）：<歌曲所在目录>/<歌曲名>.jpg
     */
    fun artTarget(ctx: Context, audioPath: String): File {
        val af = File(audioPath)
        if (Settings.getMediaStoreMode(ctx) == Settings.MEDIA_STORE_CUSTOM) {
            val custom = Settings.getMediaDir(ctx).trim()
            if (custom.isNotEmpty()) {
                val dir = File(custom)
                if (!dir.exists()) dir.mkdirs()
                if (dir.isDirectory) return File(dir, "${hash(audioPath)}.jpg")
            }
        }
        return File(af.parent ?: ctx.filesDir.absolutePath, "${af.nameWithoutExtension}.jpg")
    }

    /**
     * 歌词目标文件（按设置决定落点）：
     * - 自定义目录模式：<自定义目录>/<hash>.lrc
     * - 默认（与歌曲同目录）：<歌曲所在目录>/<歌曲名>.lrc
     */
    fun lyricTarget(ctx: Context, audioPath: String): File {
        val af = File(audioPath)
        if (Settings.getMediaStoreMode(ctx) == Settings.MEDIA_STORE_CUSTOM) {
            val custom = Settings.getMediaDir(ctx).trim()
            if (custom.isNotEmpty()) {
                val dir = File(custom)
                if (!dir.exists()) dir.mkdirs()
                if (dir.isDirectory) return File(dir, "${hash(audioPath)}.lrc")
            }
        }
        return File(af.parent ?: ctx.filesDir.absolutePath, "${af.nameWithoutExtension}.lrc")
    }

    /**
     * 解析封面：优先同目录同名图片（.jpg/.jpeg/.png，用户常手动配）；其次内嵌封面图。
     * 命中内嵌封面则写入 artTarget 并返回路径；均无返回 null。
     * 必须在 retr 已 setDataSource 之后调用。
     */
    fun readArt(ctx: Context, audioPath: String, retr: MediaMetadataRetriever): String? {
        val af = File(audioPath)
        // 1) 同目录同名图片（最可靠，用户常手动配）
        for (ext in arrayOf("jpg", "jpeg", "png")) {
            val side = File(af.parent, af.nameWithoutExtension + "." + ext)
            if (side.exists() && side.length() > 0) return side.absolutePath
        }
        // 2) 内嵌封面
        return try {
            val pic = retr.embeddedPicture ?: return null
            val f = artTarget(ctx, audioPath)
            f.writeBytes(pic)
            f.absolutePath
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 解析歌词：优先同目录同名 .lrc 文件；其次内嵌 USLT/歌词（METADATA_KEY_LYRICS = 12）。
     * 命中内嵌歌词则写入 lyricTarget 并返回路径；均无返回 null。
     */
    fun readLyric(ctx: Context, audioPath: String, retr: MediaMetadataRetriever): String? {
        val af = File(audioPath)
        // 1) 同目录同名 .lrc（最可靠，用户常手动配）
        val sidecar = File(af.parent, af.nameWithoutExtension + ".lrc")
        if (sidecar.exists() && sidecar.length() > 0) return sidecar.absolutePath
        // 2) 内嵌歌词
        return try {
            val embedded = retr.extractMetadata(12)
            if (!embedded.isNullOrBlank()) {
                val f = lyricTarget(ctx, audioPath)
                f.writeText(embedded)
                f.absolutePath
            } else null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 联网兜底：按标题+歌手在网易云搜索，拉取封面与歌词并保存到本机。
     * 未登录 / 无匹配 / 失败均返回 null。
     */
    private fun fetchOnline(ctx: Context, localPath: String, title: String, artist: String): Pair<String?, String?>? {
        if (!Settings.isLoggedIn(ctx)) return null
        return try {
            val q = "$title $artist".trim()
            val songs = ApiClient.search(q, 5)
            // 优先选标题包含原曲名（取前 4 字）的命中，否则取第一首
            val hit = songs.firstOrNull { it.name.contains(title.take(4), ignoreCase = true) }
                ?: songs.firstOrNull() ?: return null
            var artPath: String? = null
            var lyricPath: String? = null
            if (hit.coverUrl.isNotBlank()) {
                val f = artTarget(ctx, localPath)
                if (downloadFile(hit.coverUrl, f)) artPath = f.absolutePath
            }
            val lrc = ApiClient.getLyric(hit.id)
            if (!lrc.isNullOrBlank()) {
                val f = lyricTarget(ctx, localPath)
                f.writeText(lrc)
                lyricPath = f.absolutePath
            }
            Pair(artPath, lyricPath)
        } catch (e: Exception) {
            CarLog.e("LocalMeta.fetchOnline fail title=$title", e)
            null
        }
    }

    /**
     * 确保本地歌曲的封面/歌词已就绪：若缺失且已登录，则联网拉取一次（每路径仅一次）。
     * 成功后回写 LocalStore 缓存并回调（主线程）告知新路径，供 UI 刷新。
     */
    fun ensureOnline(
        ctx: Context,
        localPath: String,
        title: String,
        artist: String,
        onDone: (art: String?, lyric: String?) -> Unit
    ) {
        val path = localPath
        // 已尝试过则不再重复（无论成功失败）
        if (!attempted.add(path)) return
        Thread {
            val res = fetchOnline(ctx, localPath, title, artist)
            mainHandler.post {
                if (res != null) {
                    LocalStore.updateMeta(ctx, path, res.first ?: "", res.second ?: "")
                    onDone(res.first, res.second)
                } else {
                    onDone(null, null)
                }
            }
        }.start()
    }

    /** 下载 URL 到本地文件（HTTPS 由 App 注册的 Conscrypt 提供 TLS） */
    private fun downloadFile(url: String, dest: File): Boolean {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.doInput = true
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.setRequestProperty("Referer", "https://music.163.com/")
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            conn.connect()
            conn.inputStream.use { `in` -> dest.outputStream().use { out -> `in`.copyTo(out) } }
            conn.disconnect()
            dest.exists() && dest.length() > 0
        } catch (e: Exception) {
            false
        }
    }
}
