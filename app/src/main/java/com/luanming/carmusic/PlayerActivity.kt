package com.luanming.carmusic

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.AsyncTask
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.widget.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import com.luanming.carmusic.api.ApiClient
import com.luanming.carmusic.model.Song
import com.luanming.carmusic.player.MusicPlayer
import com.luanming.carmusic.util.BlurUtil
import com.luanming.carmusic.util.CarLog
import com.luanming.carmusic.util.ImageLoader
import com.luanming.carmusic.util.LikedSongs
import com.luanming.carmusic.util.LocalCover
import com.luanming.carmusic.util.LocalMeta
import com.luanming.carmusic.util.LrcParser
import com.luanming.carmusic.util.Settings
import com.luanming.carmusic.util.Theme
import com.luanming.carmusic.view.SwipeFrameLayout
import java.io.File

class PlayerActivity : BaseThemeActivity(), MusicPlayer.Listener {

    private lateinit var bg: ImageView
    private lateinit var cover: ImageView
    private lateinit var lyricPreview: TextView
    private lateinit var nameView: TextView
    private lateinit var artistView: TextView
    private lateinit var seek: SeekBar
    private lateinit var btnPlay: ImageButton
    private lateinit var btnMode: ImageButton
    private lateinit var timeCur: TextView
    private lateinit var timeDur: TextView
    private lateinit var controlArea: LinearLayout
    private lateinit var lyricPanel: LinearLayout
    private lateinit var lyricStatus: TextView
    private lateinit var llLyric: LinearLayout
    private lateinit var svLyric: ScrollView
    private lateinit var coverArea: SwipeFrameLayout
    private lateinit var rightArea: SwipeFrameLayout
    private lateinit var likeBtn: ImageButton

    // 歌词
    private var lines: List<Pair<Int, String>> = emptyList()
    /** 封面下方小歌词的独立数据源：与右侧大歌词解耦，切歌即正确、播放时实时滚动 */
    private var previewLines: List<Pair<Int, String>> = emptyList()
    private var lineViews: List<TextView> = emptyList()
    private var curIdx = -1
    private var lyricSize = 18
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val pos = MusicPlayer.currentPosition()
            if (lines.isNotEmpty()) updateHighlight(pos)
            if (previewLines.isNotEmpty()) updatePreview(pos)
            handler.postDelayed(this, 400)
        }
    }

    // 手势：右侧控制/歌词区下滑返回主界面
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var gestureStartT = 0L
    private var gestureZone = ZONE_NONE

    companion object {
        private const val ZONE_NONE = 0
        private const val ZONE_RIGHT = 2
        /** 控制区↔大歌词 切换动画时长（ms） */
        private const val TRANS_DUR = 200L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        bg = findViewById(R.id.player_bg)
        cover = findViewById(R.id.player_cover)
        lyricPreview = findViewById(R.id.player_lyric_preview)
        nameView = findViewById(R.id.player_name)
        artistView = findViewById(R.id.player_artist)
        seek = findViewById(R.id.player_seek)
        applySeekTint()
        btnPlay = findViewById(R.id.player_play)
        btnMode = findViewById(R.id.player_mode)
        timeCur = findViewById(R.id.player_time_cur)
        timeDur = findViewById(R.id.player_time_dur)
        controlArea = findViewById(R.id.control_area)
        lyricPanel = findViewById(R.id.lyric_panel)
        // 封面下的小歌词：点击切换大歌词展开/收起（已展开则收起回到控制界面）。
        // 小歌词位于左侧 cover_area，showLyric/hideLyric 只切换右侧 control_area/lyric_panel，
        // 故两种状态下它都可见可点；SwipeFrameLayout 仅在水平滑动>60px 才拦截，纯点击会落到此 onClick。
        lyricPreview.setOnClickListener {
            if (lyricPanel.visibility == View.VISIBLE) hideLyric() else showLyric()
        }
        lyricStatus = findViewById(R.id.lyric_status)
        llLyric = findViewById(R.id.ll_lyric)
        svLyric = findViewById(R.id.sv_lyric)
        coverArea = findViewById(R.id.cover_area)
        rightArea = findViewById(R.id.right_area)
        likeBtn = findViewById(R.id.player_like)
        likeBtn.setOnClickListener { toggleLike() }
        // 长按红心：打开「我的红心」歌单（可看/可播，长按列表项取消收藏）
        likeBtn.setOnLongClickListener {
            Toast.makeText(this@PlayerActivity, R.string.liked_hint, Toast.LENGTH_SHORT).show()
            startActivity(Intent(this@PlayerActivity, LikedActivity::class.java))
            true
        }

        lyricSize = Settings.getLyricSize(this)
        MusicPlayer.listener = this

        findViewById<ImageButton>(R.id.player_prev).setOnClickListener { MusicPlayer.prev() }
        findViewById<ImageButton>(R.id.player_next).setOnClickListener { MusicPlayer.next() }
        btnPlay.setOnClickListener { MusicPlayer.toggle() }
        btnMode.setOnClickListener { cycleMode() }
        findViewById<ImageButton>(R.id.player_timer).setOnClickListener {
            Toast.makeText(this, "定时功能即将上线", Toast.LENGTH_SHORT).show()
        }
        findViewById<ImageButton>(R.id.player_visualizer).setOnClickListener {
            Toast.makeText(this, "可视化功能即将上线", Toast.LENGTH_SHORT).show()
        }
        findViewById<ImageButton>(R.id.player_queue).setOnClickListener { showQueue() }
        findViewById<ImageButton>(R.id.player_more).setOnClickListener {
            Toast.makeText(this, "更多功能即将上线", Toast.LENGTH_SHORT).show()
        }

        // 歌词字号调节
        findViewById<TextView>(R.id.lyric_smaller).setOnClickListener { changeLyricSize(-2) }
        findViewById<TextView>(R.id.lyric_bigger).setOnClickListener { changeLyricSize(2) }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) MusicPlayer.seek(p)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })

        // 手势：封面左右滑切歌
        coverArea.onSwipeLeft = { MusicPlayer.next() }
        coverArea.onSwipeRight = { MusicPlayer.prev() }

        // 手势：控制区左滑→歌词，歌词区右滑→返回控制
        rightArea.onSwipeLeft = { showLyric() }
        rightArea.onSwipeRight = { hideLyric() }

        updateModeIcon()
        val cur = MusicPlayer.current
        if (cur != null) bindSong(cur)
        applyWideScreenLayout()
    }

    /**
     * 手势分发：在右侧控制/歌词区（right_area）内向下滑 >200px 且纵向占优 → 返回主界面。
     * 左侧封面区（cover_area）不响应，保留其左右滑切歌。
     * 注意：仅「控制区」可见时才允许下滑返回；歌词区（lyric_panel）里下滑用于上下拖动
     * 歌词，绝不能触发返回，否则会与歌词滚动冲突。
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                gestureStartX = ev.rawX
                gestureStartY = ev.rawY
                gestureStartT = System.currentTimeMillis()
                gestureZone = if (isInView(rightArea, gestureStartX, gestureStartY)) ZONE_RIGHT else ZONE_NONE
            }
            MotionEvent.ACTION_UP -> {
                val dy = ev.rawY - gestureStartY
                val dx = ev.rawX - gestureStartX
                val dt = (System.currentTimeMillis() - gestureStartT).coerceAtLeast(1)
                val vel = dy.toFloat() / dt // px/ms，快速下滑的瞬时速度
                // 灵敏度提升：纵向下滑 >90px 且明显纵向占优即可返回；或下滑 >60px 且是快速下滑（甩动）
                if (gestureZone == ZONE_RIGHT && controlArea.visibility == View.VISIBLE
                    && ((dy > 90 && dy > Math.abs(dx) * 1.2)
                        || (dy > 60 && dy > Math.abs(dx) && vel > 0.4f))) {
                    finish()
                    return true
                }
                gestureZone = ZONE_NONE
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun isInView(v: View, x: Float, y: Float): Boolean {
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
    }

    /** 大歌词是否已展开：用于切换动画/状态判定，避免动画途中重复触发或反向动画被打断 */
    private var lyricShown = false

    /**
     * 展开大歌词：控制区向左滑出 + 淡出，歌词区从右侧滑入 + 淡入（交叉过渡，避免生硬硬切）。
     * 两面板在 right_area(FrameLayout) 内重叠，歌词区声明在后故盖在上层，滑入更自然。
     */
    private fun showLyric() {
        if (lyricShown) return
        lyricShown = true
        val w = rightArea.width.toFloat() * 0.12f
        // 控制区：向左滑出并淡出
        controlArea.animate().cancel()
        controlArea.animate().alpha(0f).translationX(-w)
            .setDuration(TRANS_DUR)
            .withEndAction {
                controlArea.visibility = View.GONE
                controlArea.alpha = 1f
                controlArea.translationX = 0f
            }.start()
        // 歌词区：从右侧滑入并淡入
        lyricPanel.alpha = 0f
        lyricPanel.translationX = w
        lyricPanel.visibility = View.VISIBLE
        lyricPanel.animate().cancel()
        lyricPanel.animate().alpha(1f).translationX(0f).setDuration(TRANS_DUR).start()
        alignLyricTop()
        if (MusicPlayer.current != null) loadLyric(MusicPlayer.current!!)
    }

    /**
     * 让歌词区内容顶部与左侧封面图顶部平齐。
     * 封面区在 player_content 里是垂直居中的（coverArea.top 大于 rightArea.top），
     * 歌词区（lyric_panel）则铺满右侧整高，故把 lyric_panel 的 paddingTop 设为两者之差，
     * 使歌词文字起始高度与封面图顶边一致。
     */
    private fun alignLyricTop() {
        coverArea.post {
            val padTop = (coverArea.top - rightArea.top).coerceAtLeast(0)
            if (padTop > 0) {
                lyricPanel.setPadding(
                    lyricPanel.paddingLeft,
                    padTop,
                    lyricPanel.paddingRight,
                    lyricPanel.paddingBottom
                )
            }
        }
    }

    /**
     * 收起大歌词回到控制界面：歌词区向右滑出 + 淡出，控制区从左侧滑入 + 淡入（与展开反向，方向一致）。
     */
    private fun hideLyric() {
        if (!lyricShown) return
        lyricShown = false
        val w = rightArea.width.toFloat() * 0.12f
        // 歌词区：向右滑出并淡出
        lyricPanel.animate().cancel()
        lyricPanel.animate().alpha(0f).translationX(w)
            .setDuration(TRANS_DUR)
            .withEndAction {
                lyricPanel.visibility = View.GONE
                lyricPanel.alpha = 1f
                lyricPanel.translationX = 0f
                // 大歌词收起后清空其数据源，避免残留歌词行在 tick 里误高亮/误刷小预览
                lines = emptyList()
            }.start()
        // 控制区：从左侧滑入并淡入
        controlArea.alpha = 0f
        controlArea.translationX = -w
        controlArea.visibility = View.VISIBLE
        controlArea.animate().cancel()
        controlArea.animate().alpha(1f).translationX(0f).setDuration(TRANS_DUR).start()
    }

    private fun cycleMode() {
        val next = when (MusicPlayer.playMode) {
            MusicPlayer.MODE_ORDER -> MusicPlayer.MODE_LOOP_ALL
            MusicPlayer.MODE_LOOP_ALL -> MusicPlayer.MODE_LOOP_ONE
            MusicPlayer.MODE_LOOP_ONE -> MusicPlayer.MODE_SHUFFLE
            else -> MusicPlayer.MODE_ORDER
        }
        MusicPlayer.setPlayMode(this, next)
    }

    private fun updateModeIcon() {
        val icon = when (MusicPlayer.playMode) {
            MusicPlayer.MODE_ORDER -> R.drawable.ic_order
            MusicPlayer.MODE_LOOP_ALL -> R.drawable.ic_loop
            MusicPlayer.MODE_LOOP_ONE -> R.drawable.ic_loop_one
            else -> R.drawable.ic_shuffle
        }
        btnMode.setImageResource(icon)
    }

    /**
     * 超宽屏（宽高比 > 2:1，如 1920×720 车机）适配：
     * 仅给播放界面左右固定留 80dp 边距，封面不再贴左边缘、控制区右侧也留白；
     * 不改变内部 weight / 宽度（保持铺满布局），普通屏（手机 / 16:9）保持原样全屏。
     */
    private fun applyWideScreenLayout() {
        val dm = resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val ratio = w.toFloat() / h.toFloat()
        if (ratio <= 2.0f) return
        val content = findViewById<LinearLayout>(R.id.player_content) ?: return
        val pad = (80 * dm.density).toInt()   // 左右各留 80dp
        content.setPadding(pad, content.paddingTop, pad, content.paddingBottom)
        CarLog.d("LAYOUT", "wide screen ratio=$ratio -> left/right padding 80dp ($pad px)")
    }

    /**
     * 动态构建进度条的三层 drawable（API17 下不能用 ?attr 主题色，只能在代码里用运行时强调色）：
     *  - background（轨道）：半透明白，始终可见；
     *  - secondaryProgress（缓存进度）：强调色半透明 —— 即「正在缓存的进度用主体色」；
     *  - progress（已播放）：强调色实色。
     * 切主题色后 onCreate 重建即可自动套用新色。
     */
    private fun applySeekTint() {
        val accent = Theme.accent(this)
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(0x33FFFFFF)
            cornerRadius = 4f
        }
        val sec = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            // 强调色 + 0x66 透明：缓存进度（secondary）用主体色显示
            setColor((accent and 0x00FFFFFF) or (0x66 shl 24))
            cornerRadius = 4f
        }
        val pri = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(accent)
            cornerRadius = 4f
        }
        val ld = LayerDrawable(arrayOf(bg, sec, pri))
        ld.setId(0, android.R.id.background)
        ld.setId(1, android.R.id.secondaryProgress)
        ld.setId(2, android.R.id.progress)
        seek.progressDrawable = ld
    }

    private fun bindSong(s: Song) {
        nameView.text = s.name
        artistView.text = s.artist
        btnPlay.setImageResource(if (MusicPlayer.isPlaying()) R.drawable.ic_pause else R.drawable.ic_play)
        // 模糊背景：用整张封面铺满整屏
        val dm = resources.displayMetrics
        val bw = (dm.widthPixels / 2).coerceAtLeast(8)
        val bh = (dm.heightPixels / 2).coerceAtLeast(8)
        val sid = s.id
        // 本地内嵌/联网封面优先；否则退回在线封面
        if (!s.coverLocal.isNullOrEmpty()) {
            LocalCover.load(cover, s.coverLocal)
            BlurUtil.blurFile(s.coverLocal, bw, bh) { bmp ->
                if (bmp != null && MusicPlayer.current?.id == sid) bg.setImageBitmap(bmp)
            }
        } else if (s.coverUrl.isNullOrEmpty()) {
            cover.setImageBitmap(null)
            bg.setImageBitmap(null)
        } else {
            ImageLoader.load(cover, this, s.coverUrl)
            BlurUtil.blur(s.coverUrl, bw, bh) { bmp ->
                if (bmp != null && MusicPlayer.current?.id == sid) bg.setImageBitmap(bmp)
            }
        }
        // 预加载歌词用于封面下方预览
        loadLyricPreview(s)
        // 保证小歌词随播放实时刷新（即使右侧大歌词未展开，tick 也需运行）
        handler.removeCallbacks(tick)
        handler.post(tick)
        // 本地歌曲仍缺封面/歌词且已登录 → 联网拉取一次
        maybeFetchLocalMeta(s)
        // 红心收藏状态
        refreshLikeState(s)
    }

    /** 刷新红心按钮状态：仅依据本地红心收藏判定（v1.44 起不再合并云端官方红心） */
    private fun refreshLikeState(s: Song) {
        updateLikeIcon(LikedSongs.isLiked(this, s))
    }

    private fun updateLikeIcon(liked: Boolean) {
        likeBtn.setImageResource(if (liked) R.drawable.ic_heart_filled else R.drawable.ic_heart)
    }

    /** 点击红心：收藏 / 取消收藏。采用乐观更新——本地立即生效并变红，后台再同步云端。 */
    private fun toggleLike() {
        val s = MusicPlayer.current ?: return
        val cur = LikedSongs.isLiked(this, s)
        val target = !cur
        // 本地歌曲：仅作本机收藏（无云端 id），立即生效
        if (!s.localPath.isNullOrEmpty()) {
            LikedSongs.setLiked(this, s, target)
            updateLikeIcon(target)
            Toast.makeText(this,
                if (target) R.string.like_local_ok else R.string.like_local_cancel,
                Toast.LENGTH_SHORT).show()
            return
        }
        if (!Settings.isLoggedIn(this)) {
            Toast.makeText(this, R.string.like_need_login, Toast.LENGTH_SHORT).show()
            return
        }
        // 乐观更新：先本地收藏/取消并变红（跨重启保留），再后台同步网易云。
        // 即使云端因第三方客户端风控暂时失败，红心在本地也始终可用；云端结果明确提示并落日志。
        LikedSongs.setLiked(this, s, target)
        updateLikeIcon(target)
        likeBtn.isEnabled = false
        object : AsyncTask<Boolean, Void, Boolean>() {
            override fun doInBackground(vararg p: Boolean?): Boolean = ApiClient.likeSong(s.id, target)
            override fun onPostExecute(ok: Boolean) {
                likeBtn.isEnabled = true
                val msg = if (ok) {
                    if (target) R.string.like_ok else R.string.like_cancel
                } else {
                    R.string.like_cloud_fail
                }
                Toast.makeText(this@PlayerActivity, msg, Toast.LENGTH_SHORT).show()
                if (!ok) CarLog.d("LIKE cloud sync failed trackId=${s.id} target=$target (kept local)")
            }
        }.execute(target)
    }

    /** 本地歌曲缺封面/歌词时，联网按标题+歌手匹配拉取并缓存（每首仅一次） */
    private fun maybeFetchLocalMeta(s: Song) {
        if (s.localPath.isNullOrEmpty()) return
        val needArt = s.coverLocal.isNullOrEmpty()
        val needLyric = s.lyricLocal.isNullOrEmpty()
        if (!needArt && !needLyric) return
        if (!Settings.isLoggedIn(this)) return
        LocalMeta.ensureOnline(this, s.localPath!!, s.name, s.artist) { art, lyric ->
            val cur = MusicPlayer.current ?: return@ensureOnline
            if (cur.localPath != s.localPath) return@ensureOnline
            MusicPlayer.patchLocalMeta(art ?: cur.coverLocal, lyric ?: cur.lyricLocal)
        }
    }

    // ---- 歌词预览（封面下方一行） ----
    private fun loadLyricPreview(s: Song) {
        lyricPreview.text = ""
        previewLines = emptyList()
        // 本地歌词文件优先
        if (!s.localPath.isNullOrEmpty() && !s.lyricLocal.isNullOrEmpty()) {
            applyPreview(LrcParser.parse(readLyricFile(s.lyricLocal)))
            return
        }
        // 在线歌词（仅当是真实网易云 id 时）
        val id = if (s.localPath.isNullOrEmpty()) s.id else 0L
        if (id <= 0L) return
        object : AsyncTask<Long, Void, String?>() {
            override fun doInBackground(vararg p: Long?): String? = ApiClient.getLyric(p[0] ?: 0L)
            override fun onPostExecute(raw: String?) {
                val parsed = LrcParser.parse(raw)
                if (parsed.isEmpty()) return
                // 仅当仍是当前歌曲才应用，防快速切歌错乱
                if (MusicPlayer.current?.id == s.id) applyPreview(parsed)
            }
        }.execute(id)
    }

    /** 把解析后的歌词喂给封面下的小预览：先显示首句，再按当前播放进度定位到当前句 */
    private fun applyPreview(parsed: List<Pair<Int, String>>) {
        previewLines = parsed
        lyricPreview.text = parsed.firstOrNull { it.second.isNotBlank() }?.second ?: ""
        updatePreview(MusicPlayer.currentPosition())
    }

    /** 封面下小歌词随播放进度实时滚动到当前句（数据源独立于右侧大歌词，切歌即正确） */
    private fun updatePreview(pos: Int) {
        if (previewLines.isEmpty()) return
        val idx = LrcParser.indexAt(previewLines, pos)
        lyricPreview.text = previewLines.getOrNull(idx)?.second ?: ""
    }

    // ---- 歌词 ----
    private fun loadLyric(s: Song) {
        lines = emptyList()
        lineViews = emptyList()
        curIdx = -1
        lyricStatus.visibility = View.VISIBLE
        lyricStatus.text = getString(R.string.lyric_loading)
        handler.removeCallbacks(tick)
        // 本地歌词文件优先
        if (!s.localPath.isNullOrEmpty() && !s.lyricLocal.isNullOrEmpty()) {
            bindLyricResult(LrcParser.parse(readLyricFile(s.lyricLocal)))
            return
        }
        // 在线歌词（仅当是真实网易云 id 时）
        val id = if (s.localPath.isNullOrEmpty()) s.id else 0L
        if (id <= 0L) {
            bindLyricResult(emptyList())
            return
        }
        object : AsyncTask<Long, Void, String?>() {
            override fun doInBackground(vararg p: Long?): String? = ApiClient.getLyric(p[0] ?: 0L)
            override fun onPostExecute(raw: String?) {
                bindLyricResult(LrcParser.parse(raw))
            }
        }.execute(id)
    }

    private fun bindLyricResult(parsed: List<Pair<Int, String>>) {
        lines = parsed
        if (lines.isEmpty()) {
            lyricStatus.visibility = View.VISIBLE
            lyricStatus.text = getString(R.string.lyric_empty)
            return
        }
        lyricStatus.visibility = View.GONE
        buildLyricViews()
        curIdx = -1
        updateHighlight(MusicPlayer.currentPosition())
        handler.post(tick)
    }

    private fun readLyricFile(path: String): String? {
        return try { File(path).readText() } catch (e: Exception) { null }
    }

    private fun changeLyricSize(delta: Int) {
        lyricSize = (Settings.getLyricSize(this) + delta).coerceIn(12, 32)
        Settings.setLyricSize(this, lyricSize)
        buildLyricViews()
        updateHighlight(MusicPlayer.currentPosition())
    }

    private fun buildLyricViews() {
        llLyric.removeAllViews()
        val views = ArrayList<TextView>()
        for ((_, text) in lines) {
            val tv = TextView(this)
            tv.text = text
            tv.gravity = android.view.Gravity.CENTER_HORIZONTAL
            tv.setLineSpacing(4f, 1.0f)
            tv.textSize = lyricSize.toFloat()
            tv.setTextColor(resources.getColor(android.R.color.darker_gray))
            tv.setTypeface(null, Typeface.NORMAL)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 6, 0, 6)
            tv.layoutParams = lp
            llLyric.addView(tv)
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
        if (idx in lineViews.indices) {
            val child = lineViews[idx]
            val target = child.top - (svLyric.height / 2) + (child.height / 2)
            // 自动随歌曲滚动时隐藏滚动条，使用平滑滚动
            svLyric.isVerticalScrollBarEnabled = false
            svLyric.smoothScrollTo(0, target.coerceAtLeast(0))
        }
    }

    // ---- 播放队列（恢复为弹窗，点击队列按钮调出） ----
    private fun showQueue() {
        val q = MusicPlayer.queue()
        if (q.isEmpty()) {
            Toast.makeText(this, R.string.queue_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val curIdx = MusicPlayer.currentIndex()
        val items = q.map { it.name }.toTypedArray()
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.queue_title)
            .setNegativeButton(R.string.btn_back) { d, _ -> d.dismiss() }
            .setAdapter(object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, items) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val v = super.getView(position, convertView, parent) as TextView
                    // 当前播放歌曲用主题强调色高亮，其余用前景色
                    v.setTextColor(
                        if (position == curIdx) Theme.accent(this@PlayerActivity)
                        else Theme.fg(this@PlayerActivity)
                    )
                    return v
                }
            }) { _, which ->
                MusicPlayer.playAt(which)
            }
            .create()
        dlg.show()
        // 调出列表后自动滚动定位到当前播放的歌曲
        if (curIdx in q.indices) {
            dlg.listView.setSelection(curIdx)
        }
    }

    override fun onBackPressed() {
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        alignLyricTop()
    }

    // ---- 播放回调 ----
    override fun onSongChanged(song: Song) {
        bindSong(song)
        // 切歌后缓存进度归零，等待新一首的预缓存进度刷新
        seek.secondaryProgress = 0
        if (lyricPanel.visibility == View.VISIBLE) loadLyric(song)
    }
    override fun onPlay(song: Song) { btnPlay.setImageResource(R.drawable.ic_pause) }
    override fun onToggle(playing: Boolean) {
        btnPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }
    override fun onPlayModeChanged(mode: Int) {
        updateModeIcon()
    }
    override fun onProgress(cur: Int, dur: Int) {
        seek.max = if (dur > 0) dur else 100
        seek.progress = cur
        timeCur.text = fmt(cur)
        timeDur.text = fmt(dur)
    }
    /** 缓冲开始/结束：开始缓冲时显示「缓冲中…」，结束后复位为 0:00（onProgress 会立即刷新） */
    override fun onBuffering(active: Boolean) {
        if (active) timeCur.text = "缓冲中…" else timeCur.text = "0:00"
    }
    /** 缓冲进度（0~100）：映射到进度条 secondaryProgress（主体色），并显示「缓冲中 X%」 */
    override fun onBufferingProgress(percent: Int) {
        val max = seek.max
        seek.secondaryProgress = if (max > 0) percent * max / 100 else 0
        timeCur.text = "缓冲中 $percent%"
    }
    /** 缓存进度（重播命中本地缓存时 0~100）：映射到进度条 secondaryProgress，用主体色显示 */
    override fun onCacheProgress(percent: Int) {
        val max = seek.max
        seek.secondaryProgress = if (max > 0) percent * max / 100 else 0
    }
    override fun onError(reason: String) {
        val msg = if (reason.isBlank()) getString(R.string.play_error) else reason
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
    override fun onPlaylistEnd() { btnPlay.setImageResource(R.drawable.ic_play) }
    override fun onStopped() { btnPlay.setImageResource(R.drawable.ic_play) }

    private fun fmt(ms: Int): String {
        val s = ms / 1000
        val m = s / 60
        val sec = s % 60
        return "%d:%02d".format(m, sec)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(tick)
        if (MusicPlayer.listener == this) MusicPlayer.listener = null
    }
}
