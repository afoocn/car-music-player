package com.luanming.carmusic.player

import android.content.Context
import android.util.Log
import com.luanming.carmusic.api.ApiClient
import com.luanming.carmusic.util.CarLog
import com.luanming.carmusic.util.Settings
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.Charset
import java.security.MessageDigest

/**
 * 本地 HTTP 代理（仅监听 127.0.0.1），专门解决 Android 4.2 播放网易云音频的两大死穴：
 *  1) MediaPlayer.setDataSource(MediaDataSource) 是 API 23 才加入的，4.2 上直接 NoSuchMethodError；
 *  2) 4.2 原生 MediaPlayer 不支持 HTTPS 直连（系统仅 TLS 1.0）。
 *
 * MediaPlayer 改为播放 http://127.0.0.1:PORT/proxy?u=<真实HTTPS地址>，由本代理用全局注册好的
 * Conscrypt 拉取 HTTPS 音频并原样回传。
 *
 * v1.39 回退为【整首下完再回传】模型（修复 v1.35~v1.38 流式管道在弱网下必现的 -1004/-38）：
 *  - 旧流式管道在车机弱网下，上游连接中途断开会让 MediaPlayer 拿到截断的流 → -1004/-38，永远播不了。
 *  - 现恢复 v1.34 验证可用的做法：代理先把整首音频下载到临时文件，再以「精确字节数」回传给
 *    MediaPlayer（拿到的是完整有限文件，播放途中不再依赖网络，彻底消除 -1004/-38）。
 *  - 下载期间实时更新 currentProgress，供 UI 显示「缓冲中 X%」与进度条主体色缓存进度。
 *  - 仅「完整 200 + 确为音频」的整文件才落盘为持久缓存；截断/错误响应一律不缓存。
 *  - 只缓存当前播放（不再预缓存下一首）；命中已缓存完整文件时以精确字节数秒回。
 */
object ProxyServer {
    const val PORT = 8192
    @Volatile
    private var server: ServerSocket? = null
    @Volatile
    private var running = false
    /** 应用 Context，用于取得 cacheDir 存放缓冲/缓存文件 */
    private var appCtx: Context? = null

    /** 当前正在播放的歌曲经代理下载（缓冲）的完成度 0~100；供进度条显示「正在缓存」 */
    @Volatile
    private var currentProgress = 0
    fun getCurrentDownloadProgress(): Int = currentProgress

    /** 当前正在播放歌曲的真实音频地址；仅该地址的下载进度才同步给 UI，
     *  避免「边下边播」时后台继续缓存旧歌误刷进度条（如切歌后旧歌仍在工作线程下载） */
    @Volatile
    private var currentUrl: String? = null
    fun setCurrentUrl(u: String?) { currentUrl = u }

    /** 仅在 realUrl 为当前播放歌曲时才刷新全局下载进度，避免后台缓存旧歌曲时干扰 UI */
    private fun reportProgress(realUrl: String, p: Int) {
        if (realUrl == currentUrl) currentProgress = p
    }

    /** 清除某地址的本地缓存文件：播放出错时调用，避免坏缓存导致永久失败（同时清掉未完成的临时下载） */
    fun dropCache(realUrl: String) {
        try { cacheFile(realUrl)?.delete() } catch (_: Throwable) {}
        try { cacheTmpFile(realUrl)?.delete() } catch (_: Throwable) {}
    }

    /** 当前缓存占用（字节），遵循设置里的自定义缓存目录 */
    fun getCacheSize(ctx: Context): Long = dirSize(cacheDirFor(ctx))

    /** 清除全部缓存，返回释放的字节数 */
    fun clearCache(ctx: Context): Long {
        val d = cacheDirFor(ctx) ?: return 0L
        var freed = 0L
        d.listFiles()?.forEach { f ->
            freed += f.length().coerceAtLeast(0L)
            try { f.delete() } catch (_: Throwable) {}
        }
        return freed
    }

    @Synchronized
    fun start(ctx: Context) {
        if (running) return
        appCtx = ctx.applicationContext
        running = true
        Thread({
            try {
                server = ServerSocket(PORT, 0, InetAddress.getByName("127.0.0.1"))
                while (running) {
                    val client = server?.accept() ?: break
                    Thread { handle(client) }.start()
                }
            } catch (e: Throwable) {
                Log.e("Carmusic", "ProxyServer stopped: ${e.message}")
            } finally {
                running = false
            }
        }, "ProxyServer").apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stop() {
        running = false
        try { server?.close() } catch (_: Throwable) {}
        server = null
    }

    /** 缓存目录：默认 cacheDir/proxycache；若用户在设置里指定了缓存目录则使用指定目录 */
    private fun cacheDir(): File? = cacheDirFor(appCtx)

    fun cacheDirFor(ctx: Context?): File? {
        val custom = ctx?.let { Settings.getCacheDir(it) }?.trim() ?: ""
        if (custom.isNotEmpty()) {
            val d = File(custom)
            try {
                if (!d.exists()) d.mkdirs()
                if (d.isDirectory && d.canWrite()) return d
            } catch (_: Throwable) {}
        }
        val base = ctx?.cacheDir ?: ctx?.filesDir ?: return null
        val d = File(base, "proxycache")
        if (!d.exists()) d.mkdirs()
        return d
    }

    private fun dirSize(d: File?): Long {
        if (d == null || !d.exists()) return 0L
        var s = 0L
        d.listFiles()?.forEach { if (it.isDirectory) s += dirSize(it) else s += it.length() }
        return s
    }

    /** 真实地址 -> 缓存文件名（sha1），与内容一一对应 */
    private fun cacheFile(realUrl: String): File? {
        val d = cacheDir() ?: return null
        return File(d, sha1(realUrl) + ".mp3")
    }

    /** 真实地址 -> 缓存临时文件名（下载/流式过程中写入，完成后改名落盘） */
    private fun cacheTmpFile(realUrl: String): File? {
        val d = cacheDir() ?: return null
        return File(d, "tmp_" + sha1(realUrl) + ".part")
    }

    private fun sha1(s: String): String {
        val md = MessageDigest.getInstance("SHA-1")
        val b = md.digest(s.toByteArray(Charset.forName("UTF-8")))
        val sb = StringBuilder()
        for (x in b) sb.append(String.format("%02x", x.toInt() and 0xFF))
        return sb.toString()
    }

    /** 粗略判断文件是否像音频（MP3：ID3 标签或 MPEG 帧同步 0xFFEx），用于过滤被缓存的错误页/非音频 */
    private fun looksLikeAudio(f: File?): Boolean {
        if (f == null || !f.exists() || f.length() < 2) return false
        try {
            val head = ByteArray(4)
            RandomAccessFile(f, "r").use { raf ->
                if (raf.read(head) < 2) return false
            }
            // ID3v2 标签
            if (head[0] == ('I'.code).toByte() && head[1] == ('D'.code).toByte() && head[2] == ('3'.code).toByte()) return true
            // MPEG 音频帧同步：首字节 0xFF，次字节高 3 位为 11（0xE0）
            val b0 = head[0].toInt() and 0xFF
            val b1 = head[1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) return true
            return false
        } catch (_: Throwable) {
            return false
        }
    }

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 30000
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), "ISO-8859-1"))
            val requestLine = reader.readLine() ?: return
            val sp = requestLine.split(' ')
            if (sp.size < 2) return
            val realUrl = extractUrl(sp[1]) ?: return
            // 读取请求头，找出 Range（拖动进度时由 MediaPlayer 发出）
            var range: String? = null
            var line: String? = reader.readLine()
            while (line != null && line != "") {
                if (line.startsWith("Range:", ignoreCase = true)) {
                    range = line.substringAfter(':').trim()
                }
                line = reader.readLine()
            }
            pump(realUrl, range, client)
        } catch (_: Throwable) {
        } finally {
            try { client.close() } catch (_: Throwable) {}
        }
    }

    /** 从 /proxy?u=<encoded> 中取出真实地址 */
    private fun extractUrl(path: String): String? {
        val q = path.indexOf('?')
        if (q < 0) return null
        val query = path.substring(q + 1)
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0 && pair.substring(0, eq) == "u") {
                return URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
            }
        }
        return null
    }

    /**
     * 拉取上游音频并回传给 MediaPlayer。
     *
     * v2.18 起支持【边缓存边播（渐进流式）】：
     *  - 命中有效缓存：直接以精确字节数秒回（进度置满），见 serveFromFile。
     *  - 有 Range（拖动 / 暂停后续播）且未缓存整首：带 Range 向上游请求片段，流式回传 206，不落缓存。
     *  - 无 Range：先立即回写 HTTP 头（带上游 Content-Length），再从上游边读边写客户端
     *    （同时写 tmp 落缓存），MediaPlayer 缓冲到阈值即开播 = 边缓存边播；下载进度实时刷新。
     *  - 上游无 Content-Length：无法边播边缓存，回退「整文件下载完再回传」安全保底（v1.39 模型）。
     *  - 客户端中途断开：停止写给客户端，但后台继续把上游读完写入 tmp，
     *    完成后若有效则落盘为缓存，使下次（重播 / 切回）直接命中秒播。
     */
    private fun pump(realUrl: String, range: String?, client: Socket) {
        val cf = cacheFile(realUrl)
        // 命中且为有效音频：直接以精确字节数秒回（下载进度置满）
        if (cf != null && cf.exists() && cf.length() > 0 && looksLikeAudio(cf)) {
            CarLog.d("PROXY", "cache hit -> serve from disk (len=${cf.length()})")
            reportProgress(realUrl, 100)
            serveFromFile(cf, range, client)
            return
        }
        // 缓存无效（坏文件）：删除，避免被永久当成有效缓存反复失败
        if (cf != null && cf.exists()) {
            try { cf.delete() } catch (_: Throwable) {}
        }
        // 拖动 / 续播：仅当 Range 起点 > 0（真实 seek）才走片段流式；
        // bytes=0- 等同整首，降级为「边下边播」以保留缓存能力
        if (!range.isNullOrEmpty()) {
            val m = Regex("bytes=(\\d+)-").find(range)
            val start = m?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
            if (start > 0) {
                var rc: HttpURLConnection? = null
                try {
                    rc = openConn(realUrl, range)
                    val code = rc.responseCode
                    if (code !in 200..299) { respond502(client); return }
                    streamRange(realUrl, rc, client)
                } catch (e: Throwable) {
                    CarLog.e("PROXY range stream failed: ${e.message}", e)
                } finally {
                    try { rc?.disconnect() } catch (_: Throwable) {}
                }
                return
            }
        }
        // 无 Range：先探测上游长度，决定「边下边播」还是「整文件回退」
        var conn: HttpURLConnection? = null
        try {
            conn = openConn(realUrl, null)
            val code = conn.responseCode
            if (code !in 200..299) {
                CarLog.d("PROXY", "upstream code=$code -> 502")
                respond502(client)
                return
            }
            val cl = conn.contentLength.toLong()
            if (cl <= 0) {
                // 上游未给 Content-Length：无法边播边缓存，回退整文件下载后回传（安全保底）
                CarLog.d("PROXY", "no Content-Length -> fallback full download")
                fullDownloadThenServe(realUrl, conn, client)
                return
            }
            streamProgressive(realUrl, conn, cl, cacheTmpFile(realUrl), client)
        } catch (e: Throwable) {
            CarLog.e("PROXY upstream/pump failed: ${e.message}", e)
            reportProgress(realUrl, 0)
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    /**
     * 边下边播：先回 200 头（带上游 Content-Length），再边读上游边写客户端（并写 tmp 落缓存）。
     * 客户端中途断开则停止写给客户端，但后台继续读完上游写入 tmp，完成后落盘缓存。
     */
    private fun streamProgressive(realUrl: String, conn: HttpURLConnection, cl: Long, tmp: File?, client: Socket) {
        val `in`: InputStream = conn.inputStream
        val out: OutputStream = try { client.getOutputStream() } catch (e: Throwable) { null } ?: return
        val fileOs = try { if (tmp != null) FileOutputStream(tmp) else null } catch (e: Throwable) { null }
        // 先回响应头（200 + Content-Length），MediaPlayer 拿到有限长度后自行缓冲，边收边播
        val head = StringBuilder()
        head.append("HTTP/1.1 200 OK\r\n")
        head.append("Content-Type: audio/mpeg\r\n")
        head.append("Accept-Ranges: bytes\r\n")
        head.append("Content-Length: $cl\r\n")
        head.append("Connection: close\r\n")
        head.append("\r\n")
        out.write(head.toString().toByteArray(Charset.forName("UTF-8")))
        out.flush()
        reportProgress(realUrl, 0)
        val buf = ByteArray(32 * 1024)
        var sum = 0L
        var clientGone = false
        var n = `in`.read(buf)
        while (n > 0) {
            // 写给客户端（断则标记，不再写，避免反复抛错）
            if (!clientGone) {
                try { out.write(buf, 0, n); out.flush() }
                catch (e: Throwable) { clientGone = true }
            }
            // 始终写 tmp 落缓存（客户端已走也后台继续，保证下次命中秒播）
            try { fileOs?.write(buf, 0, n) } catch (e: Throwable) {}
            sum += n
            if (cl > 0) reportProgress(realUrl, ((sum * 100) / cl).toInt())
            n = `in`.read(buf)
        }
        try { fileOs?.close() } catch (_: Throwable) {}
        reportProgress(realUrl, 100)
        CarLog.d("PROXY", "streamed bytes=$sum audio=${looksLikeAudio(tmp)} complete=${cl <= 0 || sum == cl}")
        // 落盘缓存（仅完整且为音频），下次重播 / 切回直接命中秒播
        val cf = cacheFile(realUrl)
        if (tmp != null && tmp.exists() && sum > 0 && looksLikeAudio(tmp) && (cl <= 0 || sum == cl)) {
            try {
                if (cf != null) {
                    if (tmp.renameTo(cf)) CarLog.d("PROXY", "cached -> ${cf.name}")
                    else copyFile(tmp, cf)
                }
            } catch (e: Throwable) { CarLog.e("PROXY cache save failed: ${e.message}", e) }
        } else {
            try { tmp?.delete() } catch (_: Throwable) {}
        }
    }

    /**
     * 带 Range 的片段流式（拖动 / 暂停后续播）：向上游带 Range 请求，回 206 + 对应 Content-Range，
     * 边读边写给客户端，不落缓存（片段无法作为整首缓存）。
     */
    private fun streamRange(realUrl: String, conn: HttpURLConnection, client: Socket) {
        val `in`: InputStream = conn.inputStream
        val out: OutputStream = try { client.getOutputStream() } catch (e: Throwable) { return }
        val upRange = conn.getHeaderField("Content-Range") // 形如 bytes 0-12345/67890
        val sb = StringBuilder()
        sb.append("HTTP/1.1 206 Partial Content\r\n")
        sb.append("Content-Type: audio/mpeg\r\n")
        sb.append("Accept-Ranges: bytes\r\n")
        if (!upRange.isNullOrEmpty()) sb.append("Content-Range: $upRange\r\n")
        val cl = conn.contentLength.toLong()
        if (cl > 0) sb.append("Content-Length: $cl\r\n")
        sb.append("Connection: close\r\n")
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charset.forName("UTF-8")))
        out.flush()
        reportProgress(realUrl, 100)
        val buf = ByteArray(32 * 1024)
        var n = `in`.read(buf)
        while (n > 0) {
            try { out.write(buf, 0, n); out.flush() } catch (e: Throwable) { break }
            n = `in`.read(buf)
        }
    }

    /** 回退模型（上游无 Content-Length）：整文件下载到 tmp 后再以精确字节数回传（v1.39 安全保底） */
    private fun fullDownloadThenServe(realUrl: String, conn: HttpURLConnection, client: Socket) {
        val `in`: InputStream = conn.inputStream
        val tmp = cacheTmpFile(realUrl)
        val fileOs = try { if (tmp != null) FileOutputStream(tmp) else null } catch (e: Throwable) { null }
        if (fileOs == null) { respond502(client); return }
        val buf = ByteArray(32 * 1024)
        var sum = 0L
        var n = `in`.read(buf)
        while (n > 0) { fileOs.write(buf, 0, n); sum += n; n = `in`.read(buf) }
        fileOs.close()
        if (tmp != null) serveFromFile(tmp, null, client)
        val cf = cacheFile(realUrl)
        if (tmp != null && tmp.exists() && sum > 0 && looksLikeAudio(tmp)) {
            try { if (cf != null) { if (tmp.renameTo(cf)) {} else copyFile(tmp, cf) } } catch (_: Throwable) {}
        } else { try { tmp?.delete() } catch (_: Throwable) {} }
    }

    private fun respond502(client: Socket) {
        try {
            val out = client.getOutputStream()
            out.write("HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\n\r\n".toByteArray(Charset.forName("UTF-8")))
            out.flush()
        } catch (_: Throwable) {}
    }

    /** 从本地文件回传（支持 Range 的 200/206），以文件真实大小作为精确 Content-Length */
    private fun serveFromFile(file: File, range: String?, client: Socket) {
        try {
            val len = file.length()
            var start = 0L
            var end = len - 1
            if (!range.isNullOrEmpty()) {
                val m = Regex("bytes=(\\d+)-(\\d*)").find(range)
                if (m != null) {
                    start = m.groupValues[1].toLong()
                    val e = m.groupValues[2]
                    if (e.isNotEmpty()) end = e.toLong().coerceAtMost(len - 1)
                }
            }
            end = end.coerceAtMost(len - 1)
            val size = end - start + 1
            val out: OutputStream = client.getOutputStream()
            val sb = StringBuilder()
            if (start > 0 || (range != null && range.contains("-"))) {
                sb.append("HTTP/1.1 206 Partial Content\r\n")
                sb.append("Content-Range: bytes $start-$end/$len\r\n")
            } else {
                sb.append("HTTP/1.1 200 OK\r\n")
            }
            sb.append("Content-Type: audio/mpeg\r\n")
            sb.append("Accept-Ranges: bytes\r\n")
            sb.append("Content-Length: $size\r\n")
            sb.append("Connection: close\r\n")
            sb.append("\r\n")
            out.write(sb.toString().toByteArray(Charset.forName("UTF-8")))
            out.flush()
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(16 * 1024)
                var remaining = size
                while (remaining > 0) {
                    val r = raf.read(buf, 0, Math.min(buf.size, remaining.toInt()))
                    if (r < 0) break
                    out.write(buf, 0, r)
                    remaining -= r
                }
            }
            out.flush()
        } catch (e: Throwable) {
            CarLog.e("PROXY serveFromFile failed: ${e.message}", e)
        }
    }

    /** 建立到上游的 GET 连接（带 UA / Referer / Cookie / 可选 Range） */
    private fun openConn(realUrl: String, range: String?): HttpURLConnection {
        val conn = URL(realUrl).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 20000
        conn.readTimeout = 60000
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        conn.setRequestProperty("Referer", "https://music.163.com/")
        val cookie = ApiClient.cookie
        if (!cookie.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookie)
        if (!range.isNullOrEmpty()) conn.setRequestProperty("Range", range)
        conn.connect()
        return conn
    }

    private fun copyFile(src: File?, dst: File) {
        if (src == null) return
        FileInputStream(src).use { `in` ->
            FileOutputStream(dst).use { out ->
                val buf = ByteArray(16 * 1024)
                var n = `in`.read(buf)
                while (n > 0) {
                    out.write(buf, 0, n)
                    n = `in`.read(buf)
                }
            }
        }
    }
}
