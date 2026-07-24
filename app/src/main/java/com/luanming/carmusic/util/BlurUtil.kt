package com.luanming.carmusic.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.RectF
import android.os.AsyncTask
import java.net.HttpURLConnection
import java.net.URL

/**
 * 4.2 兼容的封面背景模糊工具。
 *
 * 思路：把整张封面以 centerCrop 方式绘到一张【很小的】位图上（先重度降采样），
 * 再做多遍盒状模糊 —— 由于尺寸极小，模糊后就是「平滑的渐变色块」，
 * 最后对像素做轻微提亮。最终的 Bitmap 由播放界面的 ImageView 以 fitXY/centerCrop
 * 拉满整屏，得到铺满、柔和、且偏亮的渐变背景。
 * RenderScript 在 4.2 上不可用，故采用纯 Java 盒状模糊；小尺寸保证性能。
 */
object BlurUtil {
    // 注意：TARGET_MAX 太小时（如 72px）模糊后只剩纯色块、完全看不出封面轮廓，
    // 因此这里取一个折中值——比 v1.12 的「半屏原图」更小（更模糊），
    // 又比 v1.13 的 72px 更大，仍能保留封面的大块色彩/形状「影子」；
    // 同时 RADIUS/PASSES 适度，亮度只微微提升，避免糊成白板。
    private const val TARGET_MAX = 180     // 降采样到较长边 180px：更模糊但仍能看出封面
    private const val RADIUS = 12          // 半径适中，保留大尺度结构
    private const val PASSES = 2           // 两遍即可，避免过度均质化
    private const val BRIGHTEN = 1.14f     // 亮度仅微微提升（高一点点）

    /**
     * @param url   封面地址
     * @param outW  目标背景宽（仅用于决定降采样后的比例，实际输出为小图）
     * @param outH  目标背景高
     * @param cb    回调返回模糊后的 Bitmap（失败返回 null）
     */
    fun blur(url: String?, outW: Int, outH: Int, cb: (Bitmap?) -> Unit) {
        if (url.isNullOrEmpty()) {
            cb(null)
            return
        }
        val w = outW.coerceAtLeast(8)
        val h = outH.coerceAtLeast(8)
        Task(url, w, h, cb).execute()
    }

    /** 本地图片文件版本的模糊（用于本地歌曲内嵌封面做背景） */
    fun blurFile(path: String?, outW: Int, outH: Int, cb: (Bitmap?) -> Unit) {
        if (path.isNullOrEmpty()) {
            cb(null)
            return
        }
        val w = outW.coerceAtLeast(8)
        val h = outH.coerceAtLeast(8)
        FileTask(path, w, h, cb).execute()
    }

    private class Task(
        val url: String,
        val outW: Int,
        val outH: Int,
        val cb: (Bitmap?) -> Unit
    ) : AsyncTask<Void, Void, Bitmap?>() {
        override fun doInBackground(vararg p: Void?): Bitmap? {
            return try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.doInput = true
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.setRequestProperty("Referer", "https://music.163.com/")
                conn.setRequestProperty("User-Agent", "Mozilla/5.0")
                conn.connect()
                val src = BitmapFactory.decodeStream(conn.inputStream) ?: return null
                conn.disconnect()
                render(src, outW, outH)
            } catch (e: Exception) {
                null
            }
        }

        override fun onPostExecute(b: Bitmap?) {
            cb(b)
        }
    }

    private class FileTask(
        val path: String,
        val outW: Int,
        val outH: Int,
        val cb: (Bitmap?) -> Unit
    ) : AsyncTask<Void, Void, Bitmap?>() {
        override fun doInBackground(vararg p: Void?): Bitmap? {
            return try {
                val src = BitmapFactory.decodeFile(path) ?: return null
                render(src, outW, outH)
            } catch (e: Exception) {
                null
            }
        }

        override fun onPostExecute(b: Bitmap?) {
            cb(b)
        }
    }

    /** 把源 Bitmap 降采样 + 多遍盒状模糊 + 轻微提亮，输出铺满的小图 */
    private fun render(src: Bitmap, outW: Int, outH: Int): Bitmap {
        // 计算小图尺寸（保持原比例）
        val maxDim = outW.coerceAtLeast(outH)
        val ratio = (TARGET_MAX.toFloat() / maxDim).coerceAtMost(1f)
        val sw = (outW * ratio).toInt().coerceAtLeast(8)
        val sh = (outH * ratio).toInt().coerceAtLeast(8)

        val out = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawCenterCrop(canvas, src, sw, sh)
        src.recycle()

        repeat(PASSES) { boxBlur(out, RADIUS) }
        brighten(out, BRIGHTEN)
        return out
    }

    private fun drawCenterCrop(c: Canvas, src: Bitmap, w: Int, h: Int) {
        val sw = src.width.toFloat()
        val sh = src.height.toFloat()
        val scale = (w / sw).coerceAtLeast(h / sh)
        val dw = sw * scale
        val dh = sh * scale
        val left = (w - dw) / 2f
        val top = (h - dh) / 2f
        c.drawBitmap(src, null, RectF(left, top, left + dw, top + dh), null)
    }

    /** 对传入的 Bitmap 原地做盒状模糊（水平 + 垂直各一遍） */
    private fun boxBlur(bmp: Bitmap, r: Int) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        val window = r * 2 + 1
        // 水平模糊
        for (y in 0 until h) {
            for (x in 0 until w) {
                var rs = 0
                var gs = 0
                var bs = 0
                for (k in -r..r) {
                    val xx = (x + k).coerceIn(0, w - 1)
                    val c = px[y * w + xx]
                    rs += (c shr 16) and 0xFF
                    gs += (c shr 8) and 0xFF
                    bs += c and 0xFF
                }
                tmp[y * w + x] = (0xFF shl 24) or ((rs / window) shl 16) or ((gs / window) shl 8) or (bs / window)
            }
        }
        // 垂直模糊
        for (y in 0 until h) {
            for (x in 0 until w) {
                var rs = 0
                var gs = 0
                var bs = 0
                for (k in -r..r) {
                    val yy = (y + k).coerceIn(0, h - 1)
                    val c = tmp[yy * w + x]
                    rs += (c shr 16) and 0xFF
                    gs += (c shr 8) and 0xFF
                    bs += c and 0xFF
                }
                out[y * w + x] = (0xFF shl 24) or ((rs / window) shl 16) or ((gs / window) shl 8) or (bs / window)
            }
        }
        bmp.setPixels(out, 0, w, 0, 0, w, h)
    }

    /** 轻微提亮：每个通道乘以系数并钳制到 255 */
    private fun brighten(bmp: Bitmap, f: Float) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val a = (px[i] ushr 24) shl 24
            var rr = ((px[i] shr 16) and 0xFF) * f
            var gg = ((px[i] shr 8) and 0xFF) * f
            var bb = (px[i] and 0xFF) * f
            if (rr > 255f) rr = 255f
            if (gg > 255f) gg = 255f
            if (bb > 255f) bb = 255f
            px[i] = a or ((rr.toInt() shl 16) or (gg.toInt() shl 8) or bb.toInt())
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }
}
