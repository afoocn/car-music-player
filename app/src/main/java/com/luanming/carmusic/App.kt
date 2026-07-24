package com.luanming.carmusic

import android.app.Application
import android.os.Build
import android.util.Log
import com.luanming.carmusic.api.ApiClient
import java.io.File
import com.luanming.carmusic.player.MusicPlayer
import com.luanming.carmusic.player.ProxyServer
import com.luanming.carmusic.util.CarLog
import com.luanming.carmusic.util.CrashHandler
import com.luanming.carmusic.util.Settings
import org.conscrypt.Conscrypt
import java.security.Provider
import java.security.Security
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext

/**
 * 在 Android 4.2 上系统只支持 TLS 1.0，而网易云强制 TLS 1.2+。
 * 这里把 Conscrypt（自带 BoringSSL，支持到 API 14）注册为首位 JSSE 提供方，
 * 并设为 HttpsURLConnection 的默认 SSLSocketFactory，
 * 使搜索/音频/封面等所有 HTTPS 请求在 4.2 上也能用 TLS 1.2/1.3。
 */
class App : Application() {

    override fun onCreate() {
        super.onCreate()
        // 全局崩溃捕获：必须最先安装，连后续初始化崩溃也能抓住并写 crash.txt
        CrashHandler.install(this)
        // 登录诊断日志同时落盘到外部文件目录（车机无 adb 时可拷出）
        CarLog.init(this)
        // 初始化 Conscrypt（提供 TLS 1.2/1.3）。即使失败也不致命：本地播放仍可用。
        initConscrypt()
        // 本地代理：让 4.2 的 MediaPlayer 通过 http://127.0.0.1 播放 HTTPS 音频
        try { ProxyServer.start(this) } catch (e: Throwable) { CrashHandler.record(e, "ProxyServer.start") }
        // 扫码登录管理器需要 Application Context 发起请求
        try { QrLoginManager.appContext = this } catch (e: Throwable) { CrashHandler.record(e, "QrLoginManager") }
        // 恢复登录态（只恢复 MUSIC_U cookie 与用户 id，不恢复密码）
        try {
            val ck = Settings.getCookie(this)
            if (ck.isNotBlank()) ApiClient.cookie = ck
            ApiClient.uid = Settings.getUserId(this)
        } catch (e: Throwable) { CrashHandler.record(e, "restoreLogin") }
        // 恢复播放模式
        try { MusicPlayer.initMode(this) } catch (e: Throwable) { CrashHandler.record(e, "MusicPlayer.initMode") }
        // 恢复上次播放队列与曲目（不自动播放，等用户点继续）
        try { MusicPlayer.restoreState(this) } catch (e: Throwable) { CrashHandler.record(e, "MusicPlayer.restoreState") }
    }

    /**
     * 初始化 Conscrypt。关键点：必须先确保 native 库（libconscrypt_jni.so）被加载，
     * 再首次触发 Conscrypt 类初始化——否则 NativeCrypto.<clinit> 抛异常后该类会被 JVM
     * 标记为 erroneous，后续永远无法再初始化（即使库后来已 load）。
     *
     * 加载顺序：先试系统提取路径(System.loadLibrary)；失败则把 APK 内的 .so 复制到私有目录
     * 再用 System.load(绝对路径) 加载（绕过 4.2 某些定制 ROM 不提取 app-lib 的问题）。
     * 若全部失败，仅记录警告、不抛异常，App 继续启动（本地歌曲可播，仅在线 HTTPS 不可用）。
     */
    private fun initConscrypt() {
        ensureNativeLoaded()
        try {
            val provider: Provider = Conscrypt.newProvider()
            Security.insertProviderAt(provider, 1)
            val ctx = SSLContext.getInstance("TLS", provider)
            ctx.init(null, null, null)
            HttpsURLConnection.setDefaultSSLSocketFactory(ctx.socketFactory)
            Log.i("Carmusic", "Conscrypt enabled (TLS 1.2/1.3)")
        } catch (e: Throwable) {
            Log.e("Carmusic", "Conscrypt unavailable: ${e.message} —— 在线 HTTPS 可能不可用，本地播放不受影响")
        }
    }

    /** 先试系统库路径，失败则从 APK 内手动提取 .so 并加载。 */
    private fun ensureNativeLoaded() {
        try {
            System.loadLibrary("conscrypt_jni")
            return
        } catch (_: Throwable) {
            // 系统未提取，尝试从 APK 内复制并加载
        }
        try {
            if (loadConscryptFromApk(this)) return
        } catch (_: Throwable) {
            // 忽略，交给上层降级
        }
    }

    /** 从 APK 的 lib/<abi>/ 提取 libconscrypt_jni.so 到 filesDir/lib/ 并 System.load。 */
    private fun loadConscryptFromApk(ctx: App): Boolean {
        val abis = (listOf(Build.CPU_ABI, Build.CPU_ABI2).filter { it.isNotBlank() }
                + listOf("armeabi-v7a", "armeabi", "arm64-v8a", "x86"))
                .distinct()
        val outDir = File(ctx.filesDir, "lib")
        if (!outDir.exists()) outDir.mkdirs()
        val target = File(outDir, "libconscrypt_jni.so")
        // 已提取过则直接加载（避免每次启动重复解压）
        if (target.exists() && target.length() > 0) {
            try { System.load(target.absolutePath); return true } catch (_: Throwable) {}
        }
        val sourceDir = ctx.applicationInfo.sourceDir
        try {
            ZipFile(sourceDir).use { zip ->
                for (abi in abis) {
                    val entry = zip.getEntry("lib/$abi/libconscrypt_jni.so") ?: continue
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { out -> input.copyTo(out) }
                    }
                    break
                }
            }
        } catch (e: Throwable) {
            Log.w("Carmusic", "extract conscrypt_jni from APK failed: ${e.message}")
            return false
        }
        if (target.exists() && target.length() > 0) {
            try { System.load(target.absolutePath); return true } catch (e: Throwable) {
                Log.w("Carmusic", "System.load extracted conscrypt_jni failed: ${e.message}")
            }
        }
        return false
    }
}
