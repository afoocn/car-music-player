package com.luanming.carmusic

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.luanming.carmusic.api.ApiClient
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * 本地 HTTP 服务：在车机/手机本机起一个轻量服务，把局域网地址生成二维码。
 * 用手机浏览器扫码后打开一个网页，在网页里粘贴网易云 Cookie 并点“确认登录”，
 * 服务收到后调用 ApiClient.loginByCookie 完成车机登录（这正是 TV/车机类 App 的“远程填 Cookie”方案）。
 *
 * 单例：登录期间常驻，成功后自动关闭端口；离开界面记得 stop()，避免端口占用。
 */
object CookieWebLogin {

    interface Listener {
        /** 网页端提交后的结果。成功时调用方应结束登录流程；失败仅提示，服务保持以便重填 */
        fun onLoginResult(success: Boolean, nickname: String, error: String)
    }

    private const val BASE_PORT = 8080
    private val mainHandler = Handler(Looper.getMainLooper())

    private var server: ServerSocket? = null
    private var thread: Thread? = null
    private var running = false
    private var appCtx: Context? = null
    private var listener: Listener? = null

    fun setListener(l: Listener?) {
        listener = l
    }

    fun isRunning(): Boolean = running

    /** 启动本地服务。成功返回可扫描的局域网地址，失败返回 null（并通过 listener 回调错误） */
    fun start(ctx: Context): String? {
        stop()
        appCtx = ctx.applicationContext
        val ip = getLanIp()
        if (ip == null) {
            mainHandler.post {
                listener?.onLoginResult(false, "", "无法获取本机局域网 IP，请确认车机已连接同一 Wi‑Fi/热点")
            }
            return null
        }
        // 在多个端口上尝试绑定（避免占用）
        var bound: ServerSocket? = null
        var usedPort = -1
        for (p in BASE_PORT..BASE_PORT + 5) {
            try {
                bound = ServerSocket(p) // 绑定通配地址，监听所有网卡
                usedPort = p
                break
            } catch (e: Exception) {
                // 端口占用，试下一个
            }
        }
        if (bound == null) {
            mainHandler.post { listener?.onLoginResult(false, "", "本地服务启动失败：端口被占用") }
            return null
        }
        server = bound
        running = true
        val url = "http://$ip:$usedPort/"

        thread = Thread {
            while (running) {
                try {
                    val sock = server?.accept() ?: break
                    handleClient(sock)
                } catch (e: Exception) {
                    if (running) { /* 正常退出时的 accept 异常，忽略 */ }
                }
            }
        }
        thread?.start()
        return url
    }

    fun stop() {
        running = false
        try { server?.close() } catch (e: Exception) { /* ignore */ }
        server = null
        thread = null
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 20000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val out = socket.getOutputStream()
            val requestLine = reader.readLine() ?: run { socket.close(); return }
            val tokens = requestLine.split(" ")
            val method = tokens.getOrNull(0) ?: "GET"
            val path = tokens.getOrNull(1) ?: "/"

            // 读取请求头，拿到 Content-Length
            var contentLength = 0
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                if (line!!.isEmpty()) break
                val low = line!!.lowercase()
                if (low.startsWith("content-length")) {
                    contentLength = line!!.substringAfter(":").trim().toIntOrNull() ?: 0
                }
            }

            var cookie = ""
            if (method == "POST" && contentLength > 0) {
                val buf = CharArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = reader.read(buf, read, contentLength - read)
                    if (n <= 0) break
                    read += n
                }
                cookie = parseCookie(String(buf, 0, read))
            }

            if (method == "POST" && path == "/submit") {
                val ctx = appCtx
                if (ctx == null || cookie.isEmpty()) {
                    sendHtml(out, buildResultPage(false, "", "未收到 Cookie，请重新粘贴"))
                    mainHandler.post { listener?.onLoginResult(false, "", "网页未提交 Cookie") }
                } else {
                    val result = ApiClient.loginByCookie(ctx, cookie)
                    if (result.success) {
                        sendHtml(out, buildResultPage(true, result.nickname ?: "", ""))
                        mainHandler.post { listener?.onLoginResult(true, result.nickname ?: "", "") }
                        stop() // 登录成功，关闭服务释放端口
                    } else {
                        sendHtml(out, buildResultPage(false, "", result.error ?: "登录失败"))
                        mainHandler.post { listener?.onLoginResult(false, "", result.error ?: "登录失败") }
                        // 失败：保留服务，允许手机网页重新提交
                    }
                }
            } else {
                sendHtml(out, buildFormPage())
            }
            out.flush()
            socket.close()
        } catch (e: Exception) {
            try { socket.close() } catch (ignored: Exception) { /* ignore */ }
        }
    }

    private fun parseCookie(body: String): String {
        val decoded = runCatching { URLDecoder.decode(body, "UTF-8") }.getOrDefault(body)
        // form-urlencoded：真实 & = ; 已被编码，可安全按 & 切分
        for (part in decoded.split("&")) {
            if (part.startsWith("cookie=")) return part.substring(7)
        }
        return ""
    }

    private fun sendHtml(out: OutputStream, html: String) {
        val bytes = html.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.0 200 OK\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
    }

    /** 手机浏览器打开的表单页：粘贴 Cookie 并提交 */
    private fun buildFormPage(): String = """
        <!DOCTYPE html><html><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">
        <title>车机网易云 Cookie 登录</title>
        <style>
            body{font-family:system-ui,-apple-system,sans-serif;max-width:520px;margin:24px auto;padding:0 16px;color:#222}
            h2{margin-bottom:6px}
            p{color:#666;font-size:14px;line-height:1.6}
            textarea{width:100%;height:160px;font-size:15px;padding:10px;box-sizing:border-box;border:1px solid #ccc;border-radius:8px}
            button{width:100%;padding:14px;font-size:17px;background:#c20c0c;color:#fff;border:0;border-radius:8px;margin-top:14px}
        </style></head>
        <body>
        <h2>车机网易云 Cookie 登录</h2>
        <p>把手机/电脑浏览器里网易云的 Cookie（含 <b>MUSIC_U=...</b>）粘贴到下方，点击“确认登录”，车机会自动完成登录。</p>
        <form method="post" action="/submit">
            <textarea name="cookie" placeholder="在此粘贴完整 Cookie（含 MUSIC_U=...），无需引号" style="color:#c20c0c;font-weight:600"></textarea>
            <p style="color:#999;font-size:12px">从手机/电脑浏览器复制网易云完整 Cookie（形如 MUSIC_U=xxxx; __csrf=yyyy; …，等号后无引号），全选本框并粘贴即可。</p>
            <button type="submit">确认登录</button>
        </form>
        </body></html>
    """.trimIndent()

    /** 提交后的结果页 */
    private fun buildResultPage(success: Boolean, nickname: String, error: String): String {
        val body = if (success) {
            "<h2>✅ 登录成功</h2><p>车机已登录：$nickname</p><p>可关闭本页面，回到车机使用。</p>"
        } else {
            "<h2>❌ 登录失败</h2><p>${error.replace("<", "&lt;")}</p><p><a href=\"/\">← 返回重新填写</a></p>"
        }
        return """
            <!DOCTYPE html><html><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>车机网易云 Cookie 登录</title>
            <style>body{font-family:system-ui,sans-serif;max-width:520px;margin:24px auto;padding:0 16px;color:#222}</style>
            </head><body>$body</body></html>
        """.trimIndent()
    }

    /** 枚举本机 IPv4（优先私有网段），用于生成手机可访问的局域网地址 */
    private fun getLanIp(): String? {
        return runCatching {
            val candidates = ArrayList<String>()
            val nets = NetworkInterface.getNetworkInterfaces()
            while (nets.hasMoreElements()) {
                val nif = nets.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val name = nif.name?.lowercase() ?: ""
                if (name.startsWith("dummy") || name.startsWith("vbox") ||
                    name.startsWith("docker") || name.startsWith("tun") || name.startsWith("tap")) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { candidates.add(it) }
                    }
                }
            }
            candidates.firstOrNull { it.startsWith("192.168.") }
                ?: candidates.firstOrNull { it.startsWith("10.") }
                ?: candidates.firstOrNull { Regex("^172\\.(1[6-9]|2[0-9]|3[01])\\.").matches(it) }
                ?: candidates.firstOrNull()
        }.getOrNull()
    }
}
