package com.luanming.carmusic.util

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 同时输出到 logcat 与设备文件，便于车机无 adb 时把日志拷出定位问题。
 *
 * 日志文件：<外部文件目录>/carlogin.txt
 *   典型路径：/sdcard/Android/data/com.luanming.carmusic/files/carlogin.txt
 *   （Android 4.2 上该目录对文件管理器可读，无需额外权限）
 */
object CarLog {
    private const val TAG = "CARLOGIN"
    private var file: File? = null
    private var path: String = "(uninitialized)"
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private const val MAX_BYTES = 512_000L // 约 500KB 后滚动裁剪

    fun init(ctx: Context) {
        try {
            val dir = ctx.getExternalFilesDir(null)
            if (dir != null) {
                file = File(dir, "carlogin.txt")
                path = file!!.absolutePath
                d("CarLog initialized, file=$path")
            } else {
                Log.e(TAG, "getExternalFilesDir returned null")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "CarLog init failed", e)
        }
    }

    fun filePath(): String = path

    @Synchronized
    fun d(msg: String) {
        Log.d(TAG, msg)
        append(msg)
    }

    /** 带标签的调试日志，便于在 carlogin.txt 中按模块筛选（COOKIE / PLAY / PROXY） */
    @Synchronized
    fun d(tag: String, msg: String) {
        d("[$tag] $msg")
    }

    @Synchronized
    fun e(msg: String, t: Throwable? = null) {
        Log.e(TAG, msg, t)
        append(msg + (t?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: ""))
    }

    private fun append(msg: String) {
        try {
            val f = file ?: return
            if (!f.exists()) f.createNewFile()
            if (f.length() > MAX_BYTES) {
                // 滚动裁剪：仅保留末尾约 1500 行，避免无限增长拖慢 IO
                val lines = f.readLines()
                f.writeText("")
                lines.takeLast(1500).forEach { f.appendText(it + "\n") }
            }
            f.appendText("${fmt.format(Date())} $msg\n")
        } catch (e: Throwable) {
            // 日志写入失败绝不能影响主流程
        }
    }
}
