package com.luanming.carmusic

import android.graphics.Bitmap
import android.util.Log
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.luanming.carmusic.util.CarLog

class QrLoginActivity : BaseThemeActivity(), QrLoginManager.Listener {

    private lateinit var ivQr: ImageView
    private lateinit var tvStatus: TextView
    private lateinit var btnRefresh: Button
    private lateinit var btnToCookie: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_qr_login)
        ivQr = findViewById(R.id.iv_qr)
        tvStatus = findViewById(R.id.tv_qr_status)
        btnRefresh = findViewById(R.id.btn_qr_refresh)
        btnToCookie = findViewById(R.id.btn_to_cookie)
        btnRefresh.visibility = View.VISIBLE
        btnRefresh.setOnClickListener { QrLoginManager.start(this) }
        // 风控拦截后显示：一键跳到 Cookie 登录（网易云已对第三方客户端关闭扫码登录）
        btnToCookie.setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java).putExtra("auto_cookie", true))
            finish()
        }
        // 点击二维码本身也可刷新（生成新的 unikey / 二维码）
        ivQr.isClickable = true
        ivQr.setOnClickListener { QrLoginManager.start(this) }
        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }
        // 注入监听并启动（若单例里已有有效二维码，会复用并继续轮询）
        QrLoginManager.setListener(this)
        QrLoginManager.begin(this)
    }

    override fun onResume() {
        super.onResume()
        // 回到前台重新挂监听（应对系统回收/重建），并续上可能被打断的轮询
        QrLoginManager.setListener(this)
        QrLoginManager.resume()
    }

    override fun onQrReady(bitmap: Bitmap?, key: String?) {
        if (bitmap == null) {
            tvStatus.text = "二维码生成失败，请点击刷新"
            btnRefresh.visibility = View.VISIBLE
            return
        }
        ivQr.setImageBitmap(bitmap)
        tvStatus.text = "请用网易云 App 扫码登录（点击二维码或下方按钮可刷新）"
        btnRefresh.visibility = View.VISIBLE
    }

    override fun onStatus(code: Int, nickname: String) {
        when (code) {
            QrLoginManager.STATUS_SCANNED -> tvStatus.text = "已扫码，请在手机上点击确认"
            QrLoginManager.STATUS_EXPIRED -> {
                tvStatus.text = "二维码已过期，请点击刷新"
                btnRefresh.visibility = View.VISIBLE
            }
            else -> tvStatus.text = "请用网易云 App 扫码登录"
        }
    }

    override fun onSuccess(nickname: String) {
        CarLog.d("QrLoginActivity.onSuccess nick=$nickname")
        Toast.makeText(this, "登录成功：$nickname", Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    override fun onRiskBlocked(message: String) {
        // 网易云风控拦截：停止无意义轮询，明确告知用户并引导改用 Cookie 登录
        tvStatus.text = message
        btnToCookie.visibility = View.VISIBLE
        Toast.makeText(this, "扫码登录被网易云风控拦截，请改用 Cookie 登录", Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        // 仅移除监听，不停止轮询：保证切后台/截图扫码期间检测不中断
        QrLoginManager.setListener(null)
        super.onDestroy()
    }
}
