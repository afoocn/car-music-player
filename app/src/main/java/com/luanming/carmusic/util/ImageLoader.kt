package com.luanming.carmusic.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.AsyncTask
import android.widget.ImageView
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 加载网易云封面。封面是 HTTPS 地址，由 Conscrypt 提供 TLS，
 * 车机 4.2 直连即可，无需中转代理。
 *
 * 关键修正：用 ImageView 的 tag 记录「当前请求对应的封面地址」，
 * 异步回调回来时若 tag 已被更新（快速切歌），则丢弃旧结果，
 * 避免上一曲/下一曲的网络请求互相覆盖导致封面错乱。
 *
 * v1.30 修复：车机内存小，原 decodeStream 不降采样会 OutOfMemoryError。
 * 改为「先读尺寸算 inSampleSize，再按最大边长下采样 + RGB_565」解码，
 * 并对解码做 Throwable 兜底（OOM 是 Error，必须 catch Throwable）。
 * 缓存上限 60 张，超限整体清空，避免缓存无限增长继续吃内存。
 */
object ImageLoader {
    private val cache = ConcurrentHashMap<String, Bitmap>()
    private const val MAX_CACHE = 60
    private const val MAX_EDGE = 360 // 封面最大边长(px)，足够车机显示

    fun load(iv: ImageView, ctx: android.content.Context, rawUrl: String?) {
        if (rawUrl.isNullOrEmpty()) {
            iv.setImageBitmap(null)
            iv.tag = null
            return
        }
        // 标记本次请求，方便回调时校验是否被新歌曲覆盖
        iv.tag = rawUrl
        val cached = cache[rawUrl]
        if (cached != null) {
            iv.setImageBitmap(cached)
            return
        }
        ImageTask(iv, rawUrl).execute(rawUrl)
    }

    private fun sampleSize(w: Int, h: Int): Int {
        if (w <= 0 || h <= 0) return 1
        val largest = if (w > h) w else h
        var s = 1
        while (largest / (s * 2) >= MAX_EDGE) s *= 2
        return s
    }

    private class ImageTask(iv: ImageView, private val key: String) : AsyncTask<String, Void, Bitmap?>() {
        private val ref = WeakReference(iv)

        override fun doInBackground(vararg params: String?): Bitmap? {
            val url = params[0] ?: return null
            var conn: HttpURLConnection? = null
            return try {
                conn = URL(url).openConnection() as HttpURLConnection
                conn.doInput = true
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.setRequestProperty("Referer", "https://music.163.com/")
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                conn.connect()
                // 整段读入内存（封面通常几百 KB，远小于解码后的位图），
                // 便于对同一份字节做「读尺寸 → 下采样解码」两次解码。
                val bytes = conn.inputStream.readBytes()
                conn.disconnect()
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                opts.inSampleSize = sampleSize(opts.outWidth, opts.outHeight)
                opts.inJustDecodeBounds = false
                // RGB_565：封面无需透明通道，内存比 ARGB_8888 省一半
                opts.inPreferredConfig = Bitmap.Config.RGB_565
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                if (bmp != null) {
                    if (cache.size >= MAX_CACHE) cache.clear()
                    cache[key] = bmp
                }
                bmp
            } catch (e: Throwable) {
                // OutOfMemoryError 等 Error 也必须兜住，否则仍会崩溃
                try { conn?.disconnect() } catch (_: Throwable) {}
                null
            }
        }

        override fun onPostExecute(bmp: Bitmap?) {
            val iv = ref.get() ?: return
            // 已被更新的歌曲覆盖，丢弃本次结果（修复快速切歌封面错乱）
            if (iv.tag != key) return
            if (bmp != null) iv.setImageBitmap(bmp)
        }
    }
}
