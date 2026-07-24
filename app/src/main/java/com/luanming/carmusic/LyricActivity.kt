package com.luanming.carmusic

import android.content.Intent
import android.graphics.Typeface
import android.os.AsyncTask
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.widget.*
import com.luanming.carmusic.api.ApiClient
import com.luanming.carmusic.player.MusicPlayer
import com.luanming.carmusic.util.LrcParser
import com.luanming.carmusic.util.Settings
import com.luanming.carmusic.util.Theme

class LyricActivity : BaseThemeActivity() {

    private lateinit var sv: ScrollView
    private lateinit var ll: LinearLayout
    private lateinit var tvStatus: TextView
    private lateinit var titleView: TextView

    private var lines: List<Pair<Int, String>> = emptyList()
    private var lineViews: List<TextView> = emptyList()
    private var curIdx = -1
    private var lyricSize = 18
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            if (lines.isNotEmpty()) updateHighlight(MusicPlayer.currentPosition())
            handler.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_lyric)

        sv = findViewById(R.id.sv_lyric)
        ll = findViewById(R.id.ll_lyric)
        tvStatus = findViewById(R.id.tv_lyric_status)
        titleView = findViewById(R.id.lyric_title)

        val songName = intent.getStringExtra("name") ?: ""
        titleView.text = songName
        lyricSize = Settings.getLyricSize(this)

        findViewById<Button>(R.id.lyric_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.lyric_smaller).setOnClickListener { changeSize(-2) }
        findViewById<Button>(R.id.lyric_bigger).setOnClickListener { changeSize(2) }

        val id = intent.getLongExtra("id", 0L)
        LoadLyricTask().execute(id)
    }

    private fun changeSize(delta: Int) {
        lyricSize = Settings.getLyricSize(this) + delta
        Settings.setLyricSize(this, lyricSize)
        lyricSize = Settings.getLyricSize(this)
        applySizes()
    }

    private fun spToPx(sp: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp.toFloat(), resources.displayMetrics).toInt()

    private fun applySizes() {
        val px = spToPx(lyricSize)
        lineViews.forEach { it.textSize = lyricSize.toFloat() }
        if (lines.isNotEmpty()) {
            val lineH = (px * 1.4f).toInt() + 8
            ll.setPadding(0, lineH * 2, 0, lineH * 2)
            sv.layoutParams.height = lineH * 5
            sv.requestLayout()
        }
    }

    private inner class LoadLyricTask : AsyncTask<Long, Void, String?>() {
        override fun doInBackground(vararg params: Long?): String? {
            val id = params[0] ?: 0L
            return ApiClient.getLyric(id)
        }

        override fun onPostExecute(raw: String?) {
            lines = LrcParser.parse(raw)
            if (lines.isEmpty()) {
                tvStatus.visibility = View.VISIBLE
                tvStatus.text = getString(R.string.lyric_empty)
                return
            }
            tvStatus.visibility = View.GONE
            buildViews()
            applySizes()
            curIdx = -1
            updateHighlight(MusicPlayer.currentPosition())
            handler.post(tick)
        }
    }

    private fun buildViews() {
        ll.removeAllViews()
        val views = ArrayList<TextView>()
        for ((_, text) in lines) {
            val tv = TextView(this)
            tv.text = text
            tv.gravity = android.view.Gravity.CENTER_HORIZONTAL
            tv.setLineSpacing(4f, 1.0f)
            tv.setTextColor(resources.getColor(android.R.color.darker_gray))
            tv.setTypeface(null, Typeface.NORMAL)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 4, 0, 4)
            tv.layoutParams = lp
            ll.addView(tv)
            views.add(tv)
        }
        lineViews = views
    }

    private fun updateHighlight(pos: Int) {
        val idx = LrcParser.indexAt(lines, pos)
        if (idx == curIdx) return
        curIdx = idx
        lineViews.forEachIndexed { i, tv ->
            if (i == idx) {
                tv.setTextColor(Theme.accent(this))
                tv.setTypeface(null, Typeface.BOLD)
            } else {
                tv.setTextColor(resources.getColor(android.R.color.darker_gray))
                tv.setTypeface(null, Typeface.NORMAL)
            }
        }
        // 滚动使当前行居中
        if (idx in lineViews.indices) {
            val child = lineViews[idx]
            val target = child.top - (sv.height / 2) + (child.height / 2)
            sv.scrollTo(0, target.coerceAtLeast(0))
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tick)
    }
}
