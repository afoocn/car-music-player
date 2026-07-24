package com.luanming.carmusic.util

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 把文本（这里是网易云登录二维码 URL）编码成二维码 Bitmap。
 * 仅用 zxing core，无摄像头/额外权限。
 */
object QRUtils {

    fun encode(content: String, sizePx: Int): Bitmap? {
        return try {
            val hints = mapOf<EncodeHintType, Any>(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H,
                EncodeHintType.MARGIN to 1
            )
            val matrix: BitMatrix = MultiFormatWriter().encode(
                content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints
            )
            val w = matrix.width
            val h = matrix.height
            val pixels = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    pixels[y * w + x] = if (matrix.get(x, y)) {
                        0xFF000000.toInt() // 黑
                    } else {
                        0xFFFFFFFF.toInt() // 白
                    }
                }
            }
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.setPixels(pixels, 0, w, 0, 0, w, h)
            bmp
        } catch (e: Throwable) {
            // NoClassDefFoundError(StandardCharsets) 等是 Error 而非 Exception，
            // 旧版 catch(Exception) 兜不住会导致生成二维码时整个 App 崩溃。
            null
        }
    }
}
