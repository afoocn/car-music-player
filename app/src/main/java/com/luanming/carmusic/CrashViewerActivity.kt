package com.luanming.carmusic

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.luanming.carmusic.util.CrashHandler

/**
 * 崩溃查看器：启动检测到上次崩溃时自动弹出，展示 crash.txt 内容。
 * 车机无 adb 也能直接看到堆栈；可「复制」后发给开发者，或「清除并关闭」删除日志。
 */
class CrashViewerActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1a1a1a"))
        }

        val info = TextView(this).apply {
            text = "检测到上次运行崩溃，日志已保存至：\n" +
                    CrashHandler.crashFile(this@CrashViewerActivity).absolutePath +
                    "\n也可在文件管理器拷出。可截图或点「复制」发给开发者分析。"
            setTextColor(Color.parseColor("#ffcc00"))
            textSize = 14f
            setPadding(24, 24, 24, 16)
        }

        val log = TextView(this).apply {
            text = CrashHandler.readCrash(this@CrashViewerActivity)
            setTextColor(Color.parseColor("#e0e0e0"))
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            movementMethod = ScrollingMovementMethod()
        }

        val scroll = ScrollView(this).apply {
            addView(log)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0
            )
            lp.weight = 1f
            layoutParams = lp
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(16, 12, 16, 16)
        }

        val copyBtn = Button(this).apply {
            text = "复制"
            setOnClickListener { copyLog(log.text.toString()) }
        }
        val clearBtn = Button(this).apply {
            text = "清除并关闭"
            setOnClickListener {
                CrashHandler.clearCrash(this@CrashViewerActivity)
                Toast.makeText(this@CrashViewerActivity, "已清除崩溃日志", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
        val spacer = TextView(this).apply {
            text = "    "
        }

        btnRow.addView(copyBtn)
        btnRow.addView(spacer)
        btnRow.addView(clearBtn)

        root.addView(info)
        root.addView(scroll)
        root.addView(btnRow)

        setContentView(root)
    }

    private fun copyLog(text: String) {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("crash", text))
            Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
        } catch (e: Throwable) {
            Toast.makeText(this, "复制失败：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
