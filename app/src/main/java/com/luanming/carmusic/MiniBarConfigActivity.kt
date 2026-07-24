package com.luanming.carmusic

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.*
import com.luanming.carmusic.util.Settings
import com.luanming.carmusic.util.Theme

/**
 * 主页迷你播放条配置：
 *  - 歌词字号（SeekBar，12–32 sp）
 *  - 歌词颜色（预设色板，含「自动」= 跟随主题次色）
 * 两个设置均实时预览，并通过 [Settings] 持久化，主页迷你条在 onResume 时自动套用。
 */
class MiniBarConfigActivity : BaseThemeActivity() {

    private lateinit var previewLyric: TextView
    private lateinit var tvSize: TextView
    private lateinit var tvColorLabel: TextView
    private lateinit var sbSize: SeekBar
    private lateinit var llColors: LinearLayout

    /** 预设颜色：第一位 -1 表示「自动」（跟随主题次色 appSub） */
    private val swatches = listOf(
        -1 to "自动",
        0xFFFFFFFF.toInt() to "白",
        0xFFFFEB3B.toInt() to "黄",
        0xFF4DD0E1.toInt() to "青",
        0xFF66BB6A.toInt() to "绿",
        0xFFEF5350.toInt() to "红",
        0xFFFFA726.toInt() to "橙",
        0xFFEC407A.toInt() to "粉"
    )
    private val swatchViews = ArrayList<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mini_config)

        findViewById<Button>(R.id.btn_back).setOnClickListener { finish() }

        previewLyric = findViewById(R.id.preview_lyric)
        tvSize = findViewById(R.id.tv_size)
        tvColorLabel = findViewById(R.id.tv_color_label)
        sbSize = findViewById(R.id.sb_size)
        llColors = findViewById(R.id.ll_colors)

        // 字号
        val size = Settings.getMiniLyricSize(this)
        sbSize.progress = size - 12
        tvSize.text = getString(R.string.mini_lyric_size_val).format(size)
        sbSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val sp = p + 12
                tvSize.text = getString(R.string.mini_lyric_size_val).format(sp)
                applyPreview(sp, Settings.getMiniLyricColor(this@MiniBarConfigActivity))
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {
                Settings.setMiniLyricSize(this@MiniBarConfigActivity, (s?.progress ?: 0) + 12)
            }
        })

        buildSwatches()
        applyPreview(size, Settings.getMiniLyricColor(this))
    }

    /** 预览：把当前字号 / 颜色应用到示例歌词上 */
    private fun applyPreview(sp: Int, color: Int) {
        previewLyric.textSize = sp.toFloat()
        previewLyric.setTextColor(if (color == -1) Theme.sub(this) else color)
    }

    /** 构建颜色色板，选中项加白色描边 */
    private fun buildSwatches() {
        llColors.removeAllViews()
        swatchViews.clear()
        val cur = Settings.getMiniLyricColor(this)
        val d = resources.displayMetrics.density
        val dp = (46 * d).toInt()
        val gap = (12 * d).toInt()
        val selW = (4 * d).toInt()
        for ((color, name) in swatches) {
            val v = View(this)
            val gd = GradientDrawable()
            gd.shape = GradientDrawable.OVAL
            gd.setColor(if (color == -1) Theme.sub(this) else color)
            gd.setStroke(if (color == cur) selW else 0, Color.WHITE)
            v.background = gd
            val lp = LinearLayout.LayoutParams(dp, dp)
            lp.marginEnd = gap
            v.layoutParams = lp
            v.contentDescription = name
            v.setOnClickListener {
                Settings.setMiniLyricColor(this, color)
                swatchViews.forEachIndexed { i, view ->
                    val g = view.background as? GradientDrawable
                    g?.setStroke(if (swatches[i].first == color) selW else 0, Color.WHITE)
                }
                tvColorLabel.text = name
                applyPreview(Settings.getMiniLyricSize(this), color)
            }
            swatchViews.add(v)
            llColors.addView(v)
        }
        // 当前选中颜色名
        tvColorLabel.text = swatches.firstOrNull { it.first == cur }?.second ?: "自动"
    }
}
