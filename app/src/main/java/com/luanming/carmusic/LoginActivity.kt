package com.luanming.carmusic

import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.AsyncTask
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import com.luanming.carmusic.CookieWebLogin
import com.luanming.carmusic.api.ApiClient
import com.luanming.carmusic.util.QRUtils

class LoginActivity : BaseThemeActivity() {

    /** Cookie 填写框占位提示：无需预填，用户直接粘贴完整 Cookie 即可 */
    private val COOKIE_DEFAULT = ""

    private lateinit var tvHint: TextView
    private var cookieDlg: AlertDialog? = null
    private var cookieTipView: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        tvHint = findViewById(R.id.tv_login_hint)
        tvHint.visibility = View.GONE

        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }

        // 扫码登录（网易云 App 扫码授权）
        findViewById<Button>(R.id.btn_qr_login).setOnClickListener {
            startActivityForResult(Intent(this, QrLoginActivity::class.java), REQ_QR)
        }

        // 粘贴 Cookie 登录（可扫码查看获取方法）
        findViewById<Button>(R.id.btn_cookie_login).setOnClickListener { showCookieDialog() }

        // 从扫码页（被风控拦截）跳转而来：直接进入 Cookie 登录流程
        if (intent.getBooleanExtra("auto_cookie", false)) {
            showCookieDialog()
        }
    }

    /**
     * Cookie 登录：在车机本机起一个本地 HTTP 服务，把局域网地址生成二维码。
     * 用手机浏览器扫码 → 打开网页 → 粘贴 Cookie → 点“确认登录”，车机会自动登录。
     * （这正是你说的方式：二维码本质是一个“远程填写 Cookie”的网址。）
     * 同时保留手动粘贴兜底（局域网不可达时使用）。
     */
    private fun showCookieDialog() {
        CookieWebLogin.setListener(object : CookieWebLogin.Listener {
            override fun onLoginResult(success: Boolean, nickname: String, error: String) {
                runOnUiThread {
                    if (success) {
                        cookieDlg?.dismiss()
                        Toast.makeText(this@LoginActivity, "登录成功：$nickname", Toast.LENGTH_SHORT).show()
                        setResult(RESULT_OK)
                        finish()
                    } else {
                        tvHint.visibility = View.VISIBLE
                        tvHint.text = error
                        cookieTipView?.text =
                            "网页提交失败：$error\n可在手机网页重新提交，或在下方手动粘贴 Cookie 后点“手动登录”。"
                    }
                }
            }
        })

        val url = CookieWebLogin.start(this)
        if (url == null) {
            // 无法起服务（无局域网 IP 等），退回纯手动粘贴
            Toast.makeText(this, "无法启动本地服务，请手动粘贴 Cookie", Toast.LENGTH_LONG).show()
            showManualOnlyDialog()
            return
        }
        showCookieWebDialog(url)
    }

    /** 本地服务不可用时的纯手动粘贴兜底 */
    private fun showManualOnlyDialog() {
        val ctx = this
        val input = EditText(ctx)
        input.hint = "粘贴 MUSIC_U=... 或完整 Cookie"
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        input.setSingleLine(false)
        input.minLines = 2
        input.maxLines = 4
        input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        input.setPadding(16, 12, 16, 12)
        input.hint = "在此粘贴完整 Cookie（含 MUSIC_U=...），无需引号"
        AlertDialog.Builder(ctx)
            .setTitle("Cookie 登录（手动）")
            .setView(input)
            .setPositiveButton("登录") { _, _ ->
                val raw = input.text.toString().trim()
                if (!raw.contains("MUSIC_U", ignoreCase = true)) {
                    Toast.makeText(ctx, "请先粘贴 Cookie", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                CookieTask().execute(raw)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 二维码 + 链接 + 手动兜底 三合一对话框 */
    private fun showCookieWebDialog(url: String) {
        val ctx = this

        val qr = ImageView(ctx)
        qr.setPadding(10, 10, 10, 10)
        qr.setBackgroundColor(0xFFFFFFFF.toInt())
        val bmp: Bitmap? = QRUtils.encode(url, 360)
        if (bmp != null) {
            qr.setImageBitmap(bmp)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.gravity = Gravity.CENTER_HORIZONTAL
            qr.layoutParams = lp
        }

        val tip = TextView(ctx)
        tip.text = "用手机浏览器扫码 → 打开网页 → 粘贴 Cookie → 点“确认登录”，车机自动登录。\n链接：$url"
        tip.textSize = 13f
        tip.gravity = Gravity.CENTER_HORIZONTAL
        tip.setPadding(8, 8, 8, 8)
        cookieTipView = tip

        val copyBtn = Button(ctx)
        copyBtn.text = "复制链接"
        copyBtn.setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            @Suppress("DEPRECATION")
            cm.text = url
            Toast.makeText(ctx, "链接已复制，可在手机浏览器手动打开", Toast.LENGTH_SHORT).show()
        }

        val input = EditText(ctx)
        input.hint = "（兜底）粘贴 MUSIC_U=... 或完整 Cookie"
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        input.setSingleLine(false)
        input.minLines = 2
        input.maxLines = 4
        input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        input.setPadding(16, 12, 16, 12)
        input.hint = "在此粘贴完整 Cookie（含 MUSIC_U=...），无需引号"

        val box = LinearLayout(ctx)
        box.orientation = LinearLayout.VERTICAL
        box.addView(qr)
        box.addView(tip)
        box.addView(copyBtn)
        box.addView(input)

        cookieDlg?.dismiss()
        val scroll = android.widget.ScrollView(ctx)
        scroll.addView(box)
        scroll.setPadding(24, 8, 24, 8)
        cookieDlg = AlertDialog.Builder(ctx)
            .setTitle("Cookie 登录（扫码远程填写）")
            .setView(scroll)
            .setPositiveButton("登录") { _, _ ->
                val raw = input.text.toString().trim()
                if (!raw.contains("MUSIC_U", ignoreCase = true)) {
                    Toast.makeText(ctx, "请先粘贴 Cookie", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                CookieTask().execute(raw)
            }
            .setNegativeButton("关闭") { _, _ -> CookieWebLogin.stop() }
            .setOnCancelListener { CookieWebLogin.stop() }
            .show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_QR && resultCode == RESULT_OK) {
            // 扫码登录成功，把结果透传给主菜单以刷新登录态
            setResult(RESULT_OK)
            finish()
        }
    }

    override fun onDestroy() {
        // 离开登录界面时关闭本地服务，释放端口
        CookieWebLogin.setListener(null)
        CookieWebLogin.stop()
        super.onDestroy()
    }

    private inner class CookieTask : AsyncTask<String, Void, ApiClient.LoginResult>() {
        private lateinit var dlg: ProgressDialog

        override fun onPreExecute() {
            dlg = ProgressDialog.show(this@LoginActivity, "", "校验 Cookie 中…")
        }

        override fun doInBackground(vararg params: String?): ApiClient.LoginResult {
            val raw = params[0] ?: ""
            return ApiClient.loginByCookie(this@LoginActivity, raw)
        }

        override fun onPostExecute(result: ApiClient.LoginResult) {
            dlg.dismiss()
            if (result.success) {
                Toast.makeText(this@LoginActivity, "登录成功：${result.nickname}", Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                finish()
            } else {
                val msg = result.error ?: "登录失败"
                tvHint.visibility = View.VISIBLE
                tvHint.text = msg
                Toast.makeText(this@LoginActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val REQ_QR = 2002
    }
}
