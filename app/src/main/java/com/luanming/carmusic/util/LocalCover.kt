package com.luanming.carmusic.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.AsyncTask
import android.widget.ImageView
import java.lang.ref.WeakReference

/**
 * 加载本地图片文件（如本地歌曲内嵌封面），并做 tag 防错乱：
 * 异步回调回来时若 ImageView 已被其它歌曲占用，则丢弃旧结果。
 *
 * v1.30 修复：本地内嵌封面可能很大，原 decodeFile 不降采样会 OutOfMemoryError。
 * 改为先读尺寸算 inSampleSize 再下采样解码，并用 Throwable 兜底（OOM 是 Error）。
 */
object LocalCover {

    private const val MAX_EDGE = 360

    fun load(iv: ImageView, path: String?) {
        if (path.isNullOrEmpty()) {
            iv.setImageBitmap(null)
            iv.tag = null
            return
        }
        iv.tag = path
        ImageTask(iv, path).execute(path)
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
            val p = params[0] ?: return null
            return try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(p, opts)
                opts.inSampleSize = sampleSize(opts.outWidth, opts.outHeight)
                opts.inJustDecodeBounds = false
                opts.inPreferredConfig = Bitmap.Config.RGB_565
                BitmapFactory.decodeFile(p, opts)
            } catch (e: Throwable) {
                null
            }
        }

        override fun onPostExecute(bmp: Bitmap?) {
            val iv = ref.get() ?: return
            if (iv.tag != key) return
            if (bmp != null) iv.setImageBitmap(bmp)
        }
    }
}
