package com.luanming.carmusic

import android.content.Context
import android.util.Log
import android.graphics.Bitmap
import android.os.AsyncTask
import android.os.Handler
import android.os.Looper
import com.luanming.carmusic.api.ApiClient
import com.luanming.carmusic.util.CarLog
import com.luanming.carmusic.util.QRUtils

/**
 * 扫码登录管理器（进程级单例）。
 *
 * 关键修复：unikey 与轮询存活于 Activity 生命周期之外。
 * 旧实现的坑——用户截图二维码后用另一 App 扫码，car music player 被切到后台，
 * QrLoginActivity 被系统销毁：onDestroy 里轮询被停止，返回时又重新生成了新 unikey。
 * 于是截图对应的是已失效的旧 key，网易云扫码确认的是旧 key，但 App 回来后轮询的是新 key，
 * 永远收不到 803，界面无变化（网易云那边当然显示成功）。
 *
 * 现在 unikey 与轮询都在本单例里：Activity 重建后复用同一张二维码、轮询不中断；
 * 即便登录在后台完成，返回时也能从监听回调（或持久化登录态）立即感知。
 */
object QrLoginManager {

    const val STATUS_EXPIRED = 800
    const val STATUS_WAITING = 801
    const val STATUS_SCANNED = 802
    const val STATUS_SUCCESS = 803
    /** 网易云风控拦截（8821 安全环境风险 / 8810 网络环境风险 等 88xx 段），
     *  第三方客户端扫码登录已被平台级风控拒绝，需改用 Cookie 登录 */
    const val STATUS_RISK = 8821

    interface Listener {
        /** 二维码就绪（key 为当前有效的 unikey） */
        fun onQrReady(bitmap: Bitmap?, key: String?)
        /** 轮询状态变化（801 等待 / 802 已扫码 / 800 过期） */
        fun onStatus(code: Int, nickname: String)
        /** 登录成功（已写入持久化登录态） */
        fun onSuccess(nickname: String)
        /** 被网易云风控拦截（8821 安全环境风险），扫码登录不可用，应改用 Cookie 登录 */
        fun onRiskBlocked(message: String)
    }

    /** 由 App.onCreate 注入，用于发起网络请求，避免持有 Activity 造成泄漏 */
    lateinit var appContext: Context

    private var unikey: String? = null
    private var qrBitmap: Bitmap? = null
    private var polling = false
    private var expired = false
    private var succeeded = false
    private var lastNickname = ""
    private val handler = Handler(Looper.getMainLooper())
    private var listener: Listener? = null

    fun setListener(l: Listener?) {
        listener = l
        if (l == null) return
        // 若登录已在后台完成，立即通知新来的监听者（如返回前台重建的 Activity）
        if (succeeded) {
            l.onSuccess(lastNickname)
        } else if (qrBitmap != null) {
            l.onQrReady(qrBitmap, unikey)
        }
    }

    /** Activity 回到前台时调用：重新挂上监听并续上轮询（应对系统回收/重建丢失回调） */
    fun resume() {
        if (succeeded || expired) return
        if (unikey != null && qrBitmap != null && !polling) startPolling()
    }

    /** 进入扫码页时调用：有有效二维码则复用并继续轮询，否则重新生成 */
    fun begin(ctx: Context) {
        if (succeeded) return
        if (unikey != null && qrBitmap != null && !expired) {
            if (!polling) startPolling()
            listener?.onQrReady(qrBitmap, unikey)
        } else {
            start(ctx)
        }
    }

    /** 重新生成二维码（刷新） */
    fun start(ctx: Context) {
        polling = false
        expired = false
        succeeded = false
        handler.removeCallbacksAndMessages(null)
        unikey = null
        qrBitmap = null
        GenTask().execute()
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        handler.postDelayed(pollRunnable, 1500)
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling || unikey == null) return
            PollTask().execute(unikey)
        }
    }

    private fun scheduleNext(delay: Long) {
        if (!polling) return
        handler.postDelayed(pollRunnable, delay)
    }

    private class GenTask : AsyncTask<Void, Void, String?>() {
        override fun doInBackground(vararg p: Void?): String? = ApiClient.getQrUnikey()

        override fun onPostExecute(key: String?) {
            if (key.isNullOrEmpty()) {
                expired = true
                listener?.onStatus(STATUS_EXPIRED, "")
                return
            }
            unikey = key
            val url = "https://music.163.com/login?codekey=$key"
            qrBitmap = QRUtils.encode(url, 460)
            startPolling()
            listener?.onQrReady(qrBitmap, unikey)
        }
    }

    private class PollTask : AsyncTask<String?, Void, ApiClient.QrCheckResult>() {
        override fun doInBackground(vararg p: String?): ApiClient.QrCheckResult =
            ApiClient.checkQrLogin(appContext, p[0] ?: "")

        override fun onPostExecute(r: ApiClient.QrCheckResult) {
            CarLog.d("poll result code=${r.code} success=${r.success}")
            // 网易云风控拦截：8821 安全环境风险 / 8810 网络环境风险 等 88xx 段。
            // 这是平台级风控（自 2025-07 起对所有第三方客户端生效），扫码登录被拒绝，
            // 继续轮询只会无限返回 8821，必须停止并引导改用 Cookie 登录。
            if (r.code in 8800..8899) {
                polling = false
                val msg = "网易云已开启风控，第三方客户端扫码登录被拦截（返回 $r.code 安全环境风险）。" +
                        "请改用 Cookie 登录：在手机/电脑网易云网页版登录后，复制 Cookie 填入。"
                CarLog.e("QR login risk-blocked code=${r.code}")
                listener?.onRiskBlocked(msg)
                return
            }
            when {
                r.code == 800 -> {
                    polling = false
                    expired = true
                    listener?.onStatus(STATUS_EXPIRED, "")
                    // 失效后自动换一张新二维码，避免停留在失效界面需手动刷新；
                    // 若此前扫码已在手机端确认成功但本端漏检，用户用新码重扫一次即可登录
                    if (!succeeded) {
                        handler.postDelayed({ if (!succeeded && !polling) start(appContext) }, 1000)
                    }
                }
                r.success -> {
                    polling = false
                    succeeded = true
                    lastNickname = r.nickname
                    listener?.onSuccess(r.nickname)
                }
                r.code == 802 -> {
                    listener?.onStatus(STATUS_SCANNED, r.nickname)
                    scheduleNext(2000)
                }
                r.code == 801 -> {
                    listener?.onStatus(STATUS_WAITING, "")
                    scheduleNext(2000)
                }
                else -> {
                    listener?.onStatus(STATUS_WAITING, "")
                    scheduleNext(2000)
                }
            }
        }
    }
}
