package com.luanming.carmusic.util

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全局未捕获异常捕获器。
 *
 * 车机无 adb，无法直接抓 logcat。这里在 Application.onCreate 第一行安装：
 * 任何线程（含主线程）的未捕获异常都会被写入
 *   /Android/data/com.luanming.carmusic/files/crash.txt
 * （与 carlogin.txt 同目录，可用文件管理器拷出），下次启动会弹出 CrashViewerActivity 展示。
 *
 * 同时提供 record() 供主动记录（不杀进程），用于把 Application 初始化中的异常也留存下来，
 * 避免单个初始化失败直接带走整个 App 启动。
 */
object CrashHandler {

    private const val FILE_NAME = "crash.txt"
    private var appContext: Context? = null
    private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        appContext = ctx.applicationContext
        val def = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            writeCrash(thread, throwable, fromUncaught = true)
            // 交还给系统默认处理器，让其完成进程终止（弹出"已停止"对话框）
            def?.uncaughtException(thread, throwable)
        }
    }

    /** 主动记录一个异常（不杀进程），用于 Application 初始化等不应中断启动的场景。 */
    fun record(t: Throwable, where: String = "") {
        writeCrash(Thread.currentThread(), t, fromUncaught = false, where = where)
    }

    private fun writeCrash(thread: Thread, t: Throwable, fromUncaught: Boolean, where: String = "") {
        try {
            val ctx = appContext ?: return
            val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
            val file = File(dir, FILE_NAME)

            val sw = StringWriter()
            val pw = PrintWriter(sw)
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            pw.println("================ Crash @ $ts ================")
            pw.println("type     : ${if (fromUncaught) "UNCAUGHT" else "RECORDED"}${if (where.isNotBlank()) " ($where)" else ""}")
            pw.println("thread   : ${thread.name} (id=${thread.id})")
            pw.println("package  : ${ctx.packageName}")
            pw.println("os       : Android ${Build.VERSION.RELEASE}  API ${Build.VERSION.SDK_INT}")
            pw.println("device   : ${Build.MANUFACTURER} / ${Build.BRAND} / ${Build.MODEL} / ${Build.DEVICE}")
            pw.println("abi      : ${Build.CPU_ABI}${if (Build.CPU_ABI2.isNotBlank()) " , ${Build.CPU_ABI2}" else ""}")
            val ver = try {
                val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                "${pi.versionName} (${pi.versionCode})"
            } catch (_: Throwable) { "unknown" }
            pw.println("ver      : $ver")
            pw.println("-------- stack trace --------")
            t.printStackTrace(pw)

            var cause = t.cause
            var depth = 0
            while (cause != null && depth < 6) {
                pw.println("-------- Caused by --------")
                cause.printStackTrace(pw)
                cause = cause.cause
                depth++
            }
            pw.println()
            pw.flush()
            pw.close()

            // 追加写入，保留历史崩溃
            file.appendText(sw.toString())
        } catch (_: Throwable) {
            // 绝对不能再抛，否则会触发二次崩溃
        }
    }

    fun crashFile(ctx: Context): File {
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(dir, FILE_NAME)
    }

    fun hasCrash(ctx: Context): Boolean {
        val f = crashFile(ctx)
        return f.exists() && f.length() > 0L
    }

    fun readCrash(ctx: Context): String {
        return try {
            crashFile(ctx).readText()
        } catch (_: Throwable) {
            ""
        }
    }

    fun clearCrash(ctx: Context) {
        try {
            crashFile(ctx).delete()
        } catch (_: Throwable) {
        }
    }
}
