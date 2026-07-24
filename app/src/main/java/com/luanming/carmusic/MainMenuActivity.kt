package com.luanming.carmusic

import android.app.AlertDialog
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.net.NetworkInfo
import android.net.wifi.WifiManager
import android.os.AsyncTask
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.luanming.carmusic.api.ApiClient
import com.luanming.carmusic.model.PlaylistBrief
import com.luanming.carmusic.model.Song
import com.luanming.carmusic.player.MusicPlayer
import com.luanming.carmusic.util.ImageLoader
import com.luanming.carmusic.util.LocalCover
import com.luanming.carmusic.util.LocalStore
import com.luanming.carmusic.util.CrashHandler
import com.luanming.carmusic.util.LrcParser
import com.luanming.carmusic.util.Settings
import com.luanming.carmusic.util.Theme
import com.luanming.carmusic.util.LikedSongs
import java.io.File

class MainMenuActivity : BaseThemeActivity(), MusicPlayer.Listener {

    companion object {
        private const val MODE_CURRENT = 0
        private const val MODE_MINE = 1
        private const val MODE_RECOMMEND = 2
        private const val MODE_LOCAL = 3
        private const val MODE_LIKED = 4
        private const val MODE_SEARCH = 5
        private const val REQ_LOGIN = 1001
    }

    private var mode = MODE_CURRENT

    // 导航项容器
    private lateinit var navCurrent: View
    private lateinit var navMine: View
    private lateinit var navRecommend: View
    private lateinit var navLocal: View
    private lateinit var navLiked: View
    private lateinit var navLogin: View
    private lateinit var navLoginText: TextView
    private lateinit var navLoginIcon: ImageView
    private lateinit var navItems: List<View>

    // 右侧内容
    private lateinit var rightTitle: TextView
    private lateinit var queueInfo: View
    private lateinit var queueCount: TextView
    private lateinit var searchBar: LinearLayout
    private lateinit var etSearch: EditText
    private lateinit var rightList: ListView
    private lateinit var rightProgress: ProgressBar
    private lateinit var rightEmpty: TextView
    private lateinit var likedBar: View
    private lateinit var likedCount: TextView
    private lateinit var btnLikedClear: Button
    private lateinit var btnMainSearch: ImageButton
    private lateinit var btnExit: ImageButton
    private lateinit var tvAccount: TextView
    private lateinit var imgWifi: ImageButton
    private lateinit var navSettings: View
    /** WIFI 状态变化广播：中途连接/断开时实时刷新图标 */
    private var wifiReceiver: BroadcastReceiver? = null

    // 迷你播放器
    private lateinit var miniCover: ImageView
    private lateinit var miniName: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniLyric: TextView
    private lateinit var miniPlay: ImageButton
    private lateinit var miniQueue: ImageButton

    // 迷你播放器滑动手势
    private var miniSwipeStartX = 0f
    private var miniSwipeStartY = 0f

    // 数据
    private var songList: List<Song> = emptyList()
    private var briefList: List<PlaylistBrief> = emptyList()
    private var localList: List<LocalStore.LocalSong> = emptyList()
    private var recList: List<RecItem> = emptyList()
    private var likedList: List<Song> = emptyList()
    private var highlightId: Long = 0L
    /** mini 播放条单行滚动歌词：当前歌曲解析后的歌词行（time, text） */
    private var miniLines: List<Pair<Int, String>> = emptyList()
    /** 当前迷你歌词正在显示（或正在淡入）的目标文字，用于避免重复触发淡入动画 */
    private var miniLyricTarget: String = ""

    /** 迷你歌词专用高频刷新定时器：每 200ms 按播放进度刷新当前行，
     *  解决全局 onProgress 仅 1Hz 回调导致的「慢半拍」（歌词行切换最多延迟 ~1s 才被检测到） */
    private val miniLyricHandler = Handler(Looper.getMainLooper())
    private val miniLyricTicker = object : Runnable {
        override fun run() {
            if (MusicPlayer.isPlaying()) updateMiniLyric(MusicPlayer.currentPosition())
            miniLyricHandler.postDelayed(this, 200)
        }
    }

    private lateinit var songAdapter: SongAdapter
    private lateinit var briefAdapter: BriefAdapter
    private lateinit var localAdapter: LocalAdapter
    private lateinit var recAdapter: RecAdapter
    private lateinit var likedAdapter: LikedAdapter

    /** 列表滚动状态：快速滑动（fling）时跳过封面加载，停止后再统一加载可见行，避免大列表卡顿 */
    private var listScrolling = false
    /** 列表项 ViewHolder：缓存子 View 引用，避免每次 getView 都 findViewById（1502 首大列表必备） */
    private class SongViewHolder(
        val name: TextView,
        val artist: TextView,
        val cover: ImageView,
        val add: ImageButton
    )

    /** 推荐页条目：分区标题 / 个性化入口 / 推荐歌单 */
    private sealed class RecItem {
        class Header(val title: String) : RecItem()
        class Action(val key: String, val title: String, val coverUrl: String, val songs: List<Song>) : RecItem()
        class Pl(val b: PlaylistBrief) : RecItem()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 若上次运行崩溃，先弹出崩溃查看器再退出，避免本页初始化再次崩溃导致无限闪退
        if (CrashHandler.hasCrash(this)) {
            startActivity(Intent(this, CrashViewerActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main_menu)

        // 顶部：退出按钮 + 账号（登录昵称/未登录可点）+ 本机 WIFI 状态
        btnExit = findViewById(R.id.btn_exit)
        btnExit.setOnClickListener { confirmExit() }
        tvAccount = findViewById(R.id.tv_account)
        tvAccount.setOnClickListener {
            // 未登录时点击「登录」字样进入登录页；已登录不动作
            if (!Settings.isLoggedIn(this)) {
                startActivityForResult(Intent(this, LoginActivity::class.java), REQ_LOGIN)
            }
        }
        imgWifi = findViewById(R.id.img_wifi)
        imgWifi.setOnClickListener { openWifiSettings() }

        // 导航
        navCurrent = findViewById(R.id.nav_current)
        navMine = findViewById(R.id.nav_mine)
        navRecommend = findViewById(R.id.nav_recommend)
        navLocal = findViewById(R.id.nav_local)
        navLiked = findViewById(R.id.nav_liked)
        navLogin = findViewById(R.id.nav_login)
        navLoginText = findViewById(R.id.nav_login_text)
        navLoginIcon = findViewById(R.id.nav_login_icon)
        navSettings = findViewById(R.id.nav_settings)
        navSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        navItems = listOf(navCurrent, navMine, navRecommend, navLocal, navLiked)

        navCurrent.setOnClickListener { selectMode(MODE_CURRENT) }
        navMine.setOnClickListener { selectMode(MODE_MINE) }
        navRecommend.setOnClickListener { selectMode(MODE_RECOMMEND) }
        navLocal.setOnClickListener { selectMode(MODE_LOCAL) }
        navLiked.setOnClickListener { selectMode(MODE_LIKED) }
        navLogin.setOnClickListener { onLoginClick() }

        // 右侧
        rightTitle = findViewById(R.id.right_title)
        queueInfo = findViewById(R.id.queue_info)
        queueCount = findViewById(R.id.queue_count)
        searchBar = findViewById(R.id.search_bar)
        etSearch = findViewById(R.id.et_main_search)
        rightList = findViewById(R.id.right_list)
        rightProgress = findViewById(R.id.right_progress)
        rightEmpty = findViewById(R.id.right_empty)
        btnMainSearch = findViewById(R.id.btn_main_search)
        likedBar = findViewById(R.id.liked_bar)
        likedCount = findViewById(R.id.liked_count)
        btnLikedClear = findViewById(R.id.btn_liked_clear)

        songAdapter = SongAdapter()
        briefAdapter = BriefAdapter()
        localAdapter = LocalAdapter()
        recAdapter = RecAdapter()
        likedAdapter = LikedAdapter()
        rightList.adapter = songAdapter
        // 滚动状态监听：fling 时跳过封面解码，idle 后刷新可见行，显著降低千首列表卡顿
        rightList.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) {
                listScrolling = (state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE)
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_IDLE) {
                    // 滚动停止后，重新加载当前可见行的封面（之前跳过的）
                    (rightList.adapter as? BaseAdapter)?.notifyDataSetChanged()
                }
            }
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {}
        })

        btnLikedClear.setOnClickListener { confirmClearLiked() }

        findViewById<ImageButton>(R.id.btn_main_search_go).setOnClickListener {
            doSearch(etSearch.text.toString())
        }
        btnMainSearch.setOnClickListener { selectMode(MODE_SEARCH) }

        // 迷你播放器
        miniCover = findViewById(R.id.mini_cover)
        miniName = findViewById(R.id.mini_name)
        miniArtist = findViewById(R.id.mini_artist)
        miniLyric = findViewById(R.id.mini_lyric)
        miniPlay = findViewById(R.id.mini_play)
        miniQueue = findViewById(R.id.mini_queue)

        val openPlayer = View.OnClickListener {
            if (MusicPlayer.current != null) startActivity(Intent(this, PlayerActivity::class.java))
            else Toast.makeText(this, "当前没有播放的歌曲", Toast.LENGTH_SHORT).show()
        }
        miniCover.setOnClickListener(openPlayer)
        findViewById<View>(R.id.mini_info).setOnClickListener(openPlayer)
        miniPlay.setOnClickListener {
            if (MusicPlayer.current != null) MusicPlayer.toggle()
            else Toast.makeText(this, "当前没有播放的歌曲", Toast.LENGTH_SHORT).show()
        }
        miniQueue.setOnClickListener { showQueue() }

        // 迷你播放条：整条左右滑切歌，点击进播放界面。
        // 关键点：同一 OnTouchListener 同时负责「滑动」与「放行点击」。
        //   - 仅在确认是横向滑动时才消费事件（返回 true），从而阻止点击触发；
        //   - 普通点击（无滑动）返回 false，事件交由 onClick → 进播放界面。
        // 绑定到整条（封面 / 信息区 / 播放 / 队列），让「整条迷你播放条」都生效；
        // 播放、队列按钮自身的 onClick 仍保留（点击它们各自动作，滑动则切歌）。
        var miniSwiping = false
        val miniSwipe = View.OnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    miniSwipeStartX = ev.x
                    miniSwipeStartY = ev.y
                    miniSwiping = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - miniSwipeStartX
                    val dy = ev.y - miniSwipeStartY
                    if (!miniSwiping && Math.abs(dx) > 60 && Math.abs(dx) > Math.abs(dy) * 1.8f) {
                        miniSwiping = true
                        if (dx > 0) MusicPlayer.prev() else MusicPlayer.next()
                    }
                    miniSwiping // 一旦进入滑动就消费，取消可能的点击
                }
                MotionEvent.ACTION_UP -> {
                    val consumed = miniSwiping
                    miniSwiping = false
                    consumed // 滑动则消费（不进播放界面）；否则放行点击
                }
                MotionEvent.ACTION_CANCEL -> {
                    miniSwiping = false
                    false
                }
                else -> false
            }
        }
        val miniInfoView = findViewById<View>(R.id.mini_info)
        miniCover.setOnTouchListener(miniSwipe)
        miniInfoView.setOnTouchListener(miniSwipe)
        miniPlay.setOnTouchListener(miniSwipe)
        miniQueue.setOnTouchListener(miniSwipe)

        selectMode(MODE_CURRENT)
        applyIconTints()
        applyAccentButtonColors()
        applyNavTints()
        updateWifi()
    }

    /**
     * 4.2 不支持布局里的 android:tint 属性（会被忽略），故用代码给图标上色。
     * 按当前主题前景色着色：深色模式下为白色（可见），浅色模式下为深色（可见）。
     * 覆盖迷你播放器的播放/列表按钮以及顶部三个图标按钮（它们的矢量图本身为深色或白色，
     * 浅色模式下需要反色才能在浅色面板上看清）。
     */
    private fun applyIconTints() {
        val c = Theme.fg(this)
        for (b in arrayOf(btnExit, btnMainSearch, miniPlay, miniQueue)) {
            b.drawable?.setColorFilter(c, PorterDuff.Mode.SRC_IN)
        }
    }

    /**
     * 导航项图标（ic_music_note 等）本身是白色矢量图，依赖彩色圆形背景衬托。
     * 浅色模式下若彩色圆形背景未能渲染，白图标会落在浅色背景上看不清
     * （深色背景下却能看见，正是「浅色模式看不见、深色看得见」的原因）。
     *
     * 用代码强制生成「彩色圆形 + 白色图标」，绕开 XML shape 在 API 17 上的任何不确定性，
     * 确保浅色 / 深色模式下抽屉图标都清晰可见。
     */
    private fun applyNavTints() {
        val navMap = listOf(
            navCurrent to R.color.nav_song,
            navMine to R.color.nav_album,
            navRecommend to R.color.nav_artist,
            navLocal to R.color.nav_folder,
            navLiked to R.color.nav_heart,
            navLogin to R.color.nav_gray,
            navSettings to R.color.nav_gray
        )
        for ((nav, colorRes) in navMap) {
            val frame = (nav as? ViewGroup)?.getChildAt(0) as? FrameLayout ?: continue
            // 强制画一个彩色圆形（API 17 原生支持 GradientDrawable.OVAL）
            val circle = GradientDrawable()
            circle.shape = GradientDrawable.OVAL
            circle.setColor(resources.getColor(colorRes))
            frame.background = circle
            // 图标强制染白，落在彩色圆上对比清晰
            (frame.getChildAt(0) as? ImageView)?.drawable
                ?.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        }
    }

    /**
     * 强调色背景的按钮（一键清除红心、搜索确定）文字/图标色随主题深浅切换：
     * 浅色模式用深色文字（落在亮橙/亮绿等强调色上清晰），深色模式用浅色文字。
     * 直接采用主题前景色 [Theme.fg]，与「浅色深、深色浅」的诉求一致，且不依赖强调色亮度。
     */
    private fun applyAccentButtonColors() {
        val c = Theme.fg(this)
        btnLikedClear.setTextColor(c)
        findViewById<ImageButton>(R.id.btn_main_search_go)?.drawable
            ?.setColorFilter(c, PorterDuff.Mode.SRC_IN)
    }

    private fun confirmExit() {
        AlertDialog.Builder(this)
            .setTitle(R.string.exit_title)
            .setMessage(R.string.exit_msg)
            .setPositiveButton(R.string.exit_ok) { _, _ ->
                finishAffinity()
                android.os.Process.killProcess(android.os.Process.myPid())
            }
            .setNegativeButton(R.string.exit_cancel) { d, _ -> d.dismiss() }
            .show()
    }

    private fun selectMode(m: Int) {
        mode = m
        // 选中高亮：文字使用主题强调色
        navItems.forEachIndexed { i, v ->
            val label = (v as ViewGroup).getChildAt(1) as TextView
            label.setTextColor(if (i == m) Theme.accent(this) else Theme.fg(this))
        }
        // 搜索栏仅在搜索模式显示
        searchBar.visibility = if (m == MODE_SEARCH) View.VISIBLE else View.GONE
        // 统计信息仅在当前播放列表显示
        queueInfo.visibility = if (m == MODE_CURRENT) View.VISIBLE else View.GONE
        // 本地红心工具条仅在红心模式显示
        likedBar.visibility = if (m == MODE_LIKED) View.VISIBLE else View.GONE

        highlightId = MusicPlayer.current?.id ?: 0L
        when (m) {
            MODE_CURRENT -> {
                rightTitle.text = getString(R.string.title_current)
                songList = MusicPlayer.queue()
                queueCount.text = songList.size.toString()
                rightList.adapter = songAdapter
                songAdapter.notifyDataSetChanged()
                showEmptyIf(songList.isEmpty(), getString(R.string.empty))
            }
            MODE_MINE -> {
                rightTitle.text = getString(R.string.title_mine)
                if (!Settings.isLoggedIn(this)) {
                    rightList.adapter = briefAdapter
                    briefList = emptyList()
                    briefAdapter.notifyDataSetChanged()
                    showEmptyIf(true, getString(R.string.hint_not_login_mine))
                    return
                }
                loadBriefs { ApiClient.getMyPlaylists() }
            }
            MODE_RECOMMEND -> {
                rightTitle.text = getString(R.string.title_recommend)
                loadRecommend()
            }
            MODE_LOCAL -> {
                rightTitle.text = getString(R.string.title_local)
                rightList.adapter = localAdapter
                localList = LocalStore.load(this)
                localAdapter.notifyDataSetChanged()
                showEmptyIf(localList.isEmpty(), getString(R.string.local_empty))
            }
            MODE_LIKED -> {
                rightTitle.text = getString(R.string.title_liked)
                loadLiked()
            }
            MODE_SEARCH -> {
                rightTitle.text = getString(R.string.title_search)
                rightList.adapter = songAdapter
                songList = emptyList()
                songAdapter.notifyDataSetChanged()
                showEmptyIf(true, getString(R.string.search_hint))
            }
        }
    }

    /** 本地红心歌单：从本地收藏读取（仅本地点击，不含云端官方红心） */
    private fun loadLiked() {
        rightList.adapter = likedAdapter
        likedList = LikedSongs.getLikedSongs(this)
        likedCount.text = getString(R.string.liked_count).format(likedList.size)
        likedAdapter.notifyDataSetChanged()
        showEmptyIf(likedList.isEmpty(), getString(R.string.liked_empty))
    }

    /** 一键清除本地红心：二次确认后清空全部 */
    private fun confirmClearLiked() {
        if (likedList.isEmpty()) {
            Toast.makeText(this, R.string.liked_empty_short, Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.liked_clear)
            .setMessage(getString(R.string.liked_clear_confirm).format(likedList.size))
            .setPositiveButton(R.string.liked_clear_ok) { _, _ ->
                LikedSongs.clearAll(this)
                loadLiked()
                Toast.makeText(this, R.string.liked_cleared, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.exit_cancel) { d, _ -> d.dismiss() }
            .show()
    }

    /**
     * 推荐页：登录后展示「每日推荐歌曲 / 私人FM / 推荐新歌」等个性化入口，
     * 以及「推荐歌单」；未登录时回退到热门歌单。分区用统一的 RecItem 列表渲染。
     */
    private fun loadRecommend() {
        rightList.adapter = recAdapter
        rightProgress.visibility = View.VISIBLE
        rightEmpty.visibility = View.GONE
        object : AsyncTask<Void, Void, List<RecItem>>() {
            override fun doInBackground(vararg p: Void?): List<RecItem> {
                val items = ArrayList<RecItem>()
                val loggedIn = Settings.isLoggedIn(this@MainMenuActivity)
                if (loggedIn) {
                    items.add(RecItem.Header("个性化推荐"))
                    val daily = ApiClient.getDailyRecommendSongs()
                    items.add(RecItem.Action("daily", "每日歌曲推荐", daily.firstOrNull()?.coverUrl ?: "", daily))
                    val fm = ApiClient.getPersonalFm()
                    items.add(RecItem.Action("fm", "私人FM", fm.firstOrNull()?.coverUrl ?: "", fm))
                    // 专属宝藏歌单：替换原「私人雷达」（网易已对私人雷达接口做风控），
                    // 抓取「为你推荐的歌单」(/weapi/v1/discovery/recommend/resource)
                    val treasure = ApiClient.getTreasurePlaylists()
                    if (treasure.isNotEmpty()) {
                        items.add(RecItem.Header("专属宝藏歌单"))
                        treasure.forEach { items.add(RecItem.Pl(it)) }
                    }
                }
                val playlists = ApiClient.getRecommendedPlaylists()
                items.add(RecItem.Header(if (loggedIn) "推荐歌单" else "推荐歌单 · 热门"))
                playlists.forEach { items.add(RecItem.Pl(it)) }
                return items
            }

            override fun onPostExecute(r: List<RecItem>) {
                rightProgress.visibility = View.GONE
                recList = r
                recAdapter.notifyDataSetChanged()
                val hasContent = r.any { it is RecItem.Pl || (it is RecItem.Action && it.songs.isNotEmpty()) }
                showEmptyIf(!hasContent, getString(R.string.empty))
            }
        }.execute()
    }

    private fun loadBriefs(loader: () -> List<PlaylistBrief>) {        rightList.adapter = briefAdapter
        rightProgress.visibility = View.VISIBLE
        rightEmpty.visibility = View.GONE
        object : AsyncTask<Void, Void, List<PlaylistBrief>>() {
            override fun doInBackground(vararg p: Void?): List<PlaylistBrief> = loader()
            override fun onPostExecute(r: List<PlaylistBrief>) {
                rightProgress.visibility = View.GONE
                briefList = r
                briefAdapter.notifyDataSetChanged()
                showEmptyIf(r.isEmpty(), getString(R.string.empty))
            }
        }.execute()
    }

    private fun doSearch(kw: String) {
        if (kw.isBlank()) return
        rightProgress.visibility = View.VISIBLE
        rightEmpty.visibility = View.GONE
        object : AsyncTask<String, Void, List<Song>>() {
            override fun doInBackground(vararg p: String): List<Song> = ApiClient.search(p[0])
            override fun onPostExecute(r: List<Song>) {
                rightProgress.visibility = View.GONE
                songList = r
                songAdapter.notifyDataSetChanged()
                showEmptyIf(r.isEmpty(), getString(R.string.empty))
            }
        }.execute(kw)
    }

    private fun onLoginClick() {
        if (Settings.isLoggedIn(this)) confirmLogout() else startActivityForResult(
            Intent(this, LoginActivity::class.java), REQ_LOGIN
        )
    }

    private fun confirmLogout() {
        AlertDialog.Builder(this)
            .setTitle(R.string.login_state_prefix)
            .setMessage("确定退出当前网易云账号？")
            .setPositiveButton(R.string.login_state_prefix) { _, _ ->
                Settings.logout(this)
                refreshLoginState()
            }
            .setNegativeButton(R.string.btn_back) { d, _ -> d.dismiss() }
            .show()
    }

    private fun refreshLoginState() {
        if (Settings.isLoggedIn(this)) {
            navLoginText.text = "${getString(R.string.login_state_prefix)}（${Settings.getNickname(this)}）"
            navLoginIcon.setImageResource(R.drawable.ic_logout)
            tvAccount.text = Settings.getNickname(this)
        } else {
            navLoginText.text = getString(R.string.nav_login)
            navLoginIcon.setImageResource(R.drawable.ic_login)
            // 未登录：点击该字样进入登录页
            tvAccount.text = getString(R.string.nav_login)
        }
    }

    /** 右侧「+」菜单：下一首播放 / 加入播放列表 */
    private fun showAddMenu(anchor: View, song: Song) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 1, 0, R.string.menu_play_next)
        menu.menu.add(0, 2, 0, R.string.menu_add_queue)
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> {
                    MusicPlayer.playNext(this, song)
                    Toast.makeText(this, R.string.toast_added_next, Toast.LENGTH_SHORT).show()
                }
                2 -> {
                    MusicPlayer.appendToQueue(this, song)
                    Toast.makeText(this, R.string.toast_added_queue, Toast.LENGTH_SHORT).show()
                }
            }
            true
        }
        menu.show()
    }

    private fun showEmptyIf(empty: Boolean, msg: String) {
        rightEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        rightEmpty.text = msg
    }

    /** 调起播放列表（跳播） */
    private fun showQueue() {
        val q = MusicPlayer.queue()
        if (q.isEmpty()) {
            Toast.makeText(this, R.string.empty, Toast.LENGTH_SHORT).show()
            return
        }
        val curIdx = MusicPlayer.currentIndex()
        val items = q.map { it.name }.toTypedArray()
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.btn_queue)
            .setNegativeButton(R.string.btn_back) { d, _ -> d.dismiss() }
            .setAdapter(object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, items) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val v = super.getView(position, convertView, parent) as TextView
                    // 当前播放歌曲用主题强调色高亮，其余用前景色
                    v.setTextColor(
                        if (position == curIdx) Theme.accent(this@MainMenuActivity)
                        else Theme.fg(this@MainMenuActivity)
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

    // ---- 适配器 ----
    private inner class SongAdapter : BaseAdapter() {
        override fun getCount() = songList.size
        override fun getItem(p: Int) = songList[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val v: View
            val h: SongViewHolder
            if (cv != null) {
                v = cv
                h = v.tag as SongViewHolder
            } else {
                v = layoutInflater.inflate(R.layout.list_item_song, parent, false)
                h = SongViewHolder(
                    v.findViewById(R.id.item_name),
                    v.findViewById(R.id.item_artist),
                    v.findViewById(R.id.item_cover),
                    v.findViewById(R.id.item_add)
                )
                v.tag = h
            }
            val s = songList[p]
            h.name.text = s.name
            h.artist.text = s.artist
            h.name.setTextColor(
                if (s.id == highlightId) Theme.accent(this@MainMenuActivity)
                else Theme.fg(this@MainMenuActivity)
            )
            // 快速滑动时跳过封面解码，停止后由 OnScrollListener 统一刷新，避免大列表卡顿
            if (!listScrolling) {
                if (!s.coverLocal.isNullOrEmpty()) LocalCover.load(h.cover, s.coverLocal)
                else ImageLoader.load(h.cover, this@MainMenuActivity, s.coverUrl)
            }
            // 单击整行播放
            v.setOnClickListener {
                if (mode == MODE_CURRENT) {
                    MusicPlayer.playAt(p)
                } else {
                    MusicPlayer.playQueue(this@MainMenuActivity, songList, p)
                    startActivity(Intent(this@MainMenuActivity, PlayerActivity::class.java))
                }
            }
            // 右侧「+」弹出菜单
            h.add.setOnClickListener { showAddMenu(it, s) }
            return v
        }
    }

    private inner class BriefAdapter : BaseAdapter() {
        override fun getCount() = briefList.size
        override fun getItem(p: Int) = briefList[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val v = cv ?: layoutInflater.inflate(R.layout.list_item_playlist, parent, false)
            v.findViewById<TextView>(R.id.item_pl_name).text = briefList[p].name
            ImageLoader.load(v.findViewById(R.id.item_pl_cover), this@MainMenuActivity, briefList[p].coverUrl)
            v.setOnClickListener {
                val i = Intent(this@MainMenuActivity, PlaylistActivity::class.java)
                i.putExtra("id", briefList[p].id)
                i.putExtra("type", "playlist")
                startActivity(i)
            }
            return v
        }
    }

    /** 推荐页分区适配器：分区标题 + 个性化入口 + 推荐歌单 */
    private inner class RecAdapter : BaseAdapter() {
        override fun getCount() = recList.size
        override fun getItem(p: Int) = recList[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(p: Int) = if (recList[p] is RecItem.Header) 0 else 1

        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val item = recList[p]
            return when (item) {
                is RecItem.Header -> {
                    val v = cv ?: layoutInflater.inflate(R.layout.list_item_section, parent, false)
                    v.findViewById<TextView>(R.id.section_title).text = item.title
                    v
                }
                is RecItem.Action -> {
                    val v = cv ?: layoutInflater.inflate(R.layout.list_item_playlist, parent, false)
                    v.findViewById<TextView>(R.id.item_pl_name).text = item.title
                    ImageLoader.load(v.findViewById(R.id.item_pl_cover), this@MainMenuActivity, item.coverUrl)
                    v.setOnClickListener {
                        if (item.songs.isEmpty()) {
                            Toast.makeText(this@MainMenuActivity, "暂无可播放歌曲", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        MusicPlayer.playQueue(this@MainMenuActivity, item.songs, 0)
                        startActivity(Intent(this@MainMenuActivity, PlayerActivity::class.java))
                    }
                    v
                }
                is RecItem.Pl -> {
                    val v = cv ?: layoutInflater.inflate(R.layout.list_item_playlist, parent, false)
                    v.findViewById<TextView>(R.id.item_pl_name).text = item.b.name
                    ImageLoader.load(v.findViewById(R.id.item_pl_cover), this@MainMenuActivity, item.b.coverUrl)
                    v.setOnClickListener {
                        val i = Intent(this@MainMenuActivity, PlaylistActivity::class.java)
                        i.putExtra("id", item.b.id)
                        i.putExtra("type", "playlist")
                        startActivity(i)
                    }
                    v
                }
            }
        }
    }

    private inner class LocalAdapter : BaseAdapter() {
        override fun getCount() = localList.size
        override fun getItem(p: Int) = localList[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val v: View
            val h: SongViewHolder
            if (cv != null) {
                v = cv
                h = v.tag as SongViewHolder
            } else {
                v = layoutInflater.inflate(R.layout.list_item_song, parent, false)
                h = SongViewHolder(
                    v.findViewById(R.id.item_name),
                    v.findViewById(R.id.item_artist),
                    v.findViewById(R.id.item_cover),
                    v.findViewById(R.id.item_add)
                )
                v.tag = h
            }
            val song = localList[p]
            h.name.text = song.title
            h.artist.text = if (song.artist.isBlank()) "未知歌手" else song.artist
            if (!listScrolling) {
                if (song.artPath.isNotBlank()) LocalCover.load(h.cover, song.artPath)
                else ImageLoader.load(h.cover, this@MainMenuActivity, "")
            }
            v.setOnClickListener {
                val queue = localList.map { localToSong(it) }
                MusicPlayer.playQueue(this@MainMenuActivity, queue, p)
                startActivity(Intent(this@MainMenuActivity, PlayerActivity::class.java))
            }
            val localSong = localToSong(song)
            h.add.setOnClickListener { showAddMenu(it, localSong) }
            return v
        }
    }

    /** 把 LocalStore.LocalSong 转换为播放用的 Song，并带上本地封面/歌词路径 */
    private fun localToSong(it: LocalStore.LocalSong): Song {
        val artist = if (it.artist.isBlank()) "未知歌手" else it.artist
        return Song(
            id = System.currentTimeMillis(),
            name = it.title,
            artist = artist,
            album = it.album,
            coverUrl = "",
            localPath = it.path,
            coverLocal = if (it.artPath.isBlank()) null else it.artPath,
            lyricLocal = if (it.lyricPath.isBlank()) null else it.lyricPath
        )
    }

    /** 本地红心歌单适配器：整行点击播放；右侧 ♥ 按钮点击取消该首红心 */
    private inner class LikedAdapter : BaseAdapter() {
        override fun getCount() = likedList.size
        override fun getItem(p: Int) = likedList[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, cv: View?, parent: ViewGroup): View {
            val v = cv ?: layoutInflater.inflate(R.layout.list_item_song, parent, false)
            val s = likedList[p]
            val name = if (s.name.isBlank()) "网易云收藏 #${s.id}" else s.name
            v.findViewById<TextView>(R.id.item_name).text = name
            v.findViewById<TextView>(R.id.item_artist).text = if (s.artist.isBlank()) "未知歌手" else s.artist
            val coverIv = v.findViewById<ImageView>(R.id.item_cover)
            if (!s.coverLocal.isNullOrEmpty()) LocalCover.load(coverIv, s.coverLocal)
            else ImageLoader.load(coverIv, this@MainMenuActivity, s.coverUrl)
            // 「加入」按钮复用为「取消红心」：显示实心红心，点击移除
            val addBtn = v.findViewById<ImageButton>(R.id.item_add)
            addBtn.setImageResource(R.drawable.ic_heart_filled)
            addBtn.setColorFilter(Theme.accent(this@MainMenuActivity), PorterDuff.Mode.SRC_IN)
            addBtn.setOnClickListener {
                LikedSongs.removeLiked(this@MainMenuActivity, s)
                loadLiked()
            }
            v.setOnClickListener {
                if (likedList.isEmpty()) return@setOnClickListener
                MusicPlayer.playQueue(this@MainMenuActivity, likedList, p)
                startActivity(Intent(this@MainMenuActivity, PlayerActivity::class.java))
            }
            return v
        }
    }

    // ---- 迷你播放器 / 播放状态 ----
    private fun bindMini() {
        val cur = MusicPlayer.current
        if (cur == null) {
            miniName.text = getString(R.string.mini_hint)
            miniArtist.text = ""
            miniLyric.text = ""
            miniLyricTarget = ""
            miniLines = emptyList()
            miniPlay.setImageResource(R.drawable.ic_mini_play)
            miniCover.setImageBitmap(null)
            applyIconTints()
            return
        }
        miniName.text = cur.name
        miniArtist.text = cur.artist
        miniLyric.text = ""
        miniLyricTarget = ""
        miniPlay.setImageResource(if (MusicPlayer.isPlaying()) R.drawable.ic_mini_pause else R.drawable.ic_mini_play)
        if (!cur.coverLocal.isNullOrEmpty()) LocalCover.load(miniCover, cur.coverLocal)
        else ImageLoader.load(miniCover, this, cur.coverUrl)
        // 套用用户配置的歌词字号 / 颜色
        applyMiniLyricStyle()
        loadMiniLyric(cur)
        applyIconTints()
    }

    /** 把「主页播放条配置」里的字号 / 颜色套用到迷你歌词上 */
    private fun applyMiniLyricStyle() {
        val sp = Settings.getMiniLyricSize(this)
        miniLyric.textSize = sp.toFloat()
        val c = Settings.getMiniLyricColor(this)
        miniLyric.setTextColor(if (c == -1) Theme.sub(this) else c)
        miniLyric.alpha = 1f
        miniLyricTarget = miniLyric.text?.toString() ?: ""
    }

    /** 加载当前歌曲的迷你歌词（单行滚动展示用） */
    private fun loadMiniLyric(s: Song) {
        miniLines = emptyList()
        miniLyric.text = ""
        miniLyric.isSelected = false
        // 本地歌词文件优先
        if (!s.localPath.isNullOrEmpty() && !s.lyricLocal.isNullOrEmpty()) {
            val parsed = LrcParser.parse(readLyricFile(s.lyricLocal))
            if (parsed.isNotEmpty()) {
                miniLines = parsed
                updateMiniLyric(MusicPlayer.currentPosition())
            }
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
                miniLines = parsed
                updateMiniLyric(MusicPlayer.currentPosition())
            }
        }.execute(id)
    }

    /** 按播放进度更新迷你歌词当前行（无歌词时显示歌手）。切行时立即换词 + 极短淡入，
     *  消除原先「先 160ms 淡出再出下一句」造成的慢半拍 */
    private fun updateMiniLyric(pos: Int) {
        if (miniLines.isEmpty()) return
        val idx = LrcParser.indexAt(miniLines, pos)
        val text = if (idx in miniLines.indices) miniLines[idx].second
        else MusicPlayer.current?.artist ?: ""
        if (text == miniLyricTarget) return
        miniLyricTarget = text
        // 取消进行中的动画 → 立即换词 → 极短(120ms)淡入，保证歌词与播放同步、不滞后
        miniLyric.animate().cancel()
        miniLyric.text = text
        miniLyric.isSelected = true
        miniLyric.alpha = 0f
        miniLyric.animate().alpha(1f).setDuration(120).start()
    }

    private fun readLyricFile(path: String): String? = try { File(path).readText() } catch (e: Exception) { null }

    /** 本机 WIFI 状态：已连接=实心 wifi 图标，未连接=带斜杠的 wifi 图标；
     *  颜色统一用主题前景色 [Theme.fg]，与顶部「退出 APP」图标（ic_close）一致大小和颜色，
     *  由 [updateWifi] 在 onCreate / onResume / 广播回调里刷新。 */
    private fun updateWifi() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val info = wm.connectionInfo
            val connected = info != null && info.networkId != -1
                && info.ssid != null && info.ssid != "<unknown ssid>" && info.ssid != "0x"
            imgWifi.setImageResource(if (connected) R.drawable.ic_wifi else R.drawable.ic_wifi_off)
            // 颜色统一为主题前景色（与退出 APP 图标一致），setImageResource 之后重新着色，
            // 避免 4.2 上换图后 colorFilter 丢失。
            imgWifi.setColorFilter(Theme.fg(this), PorterDuff.Mode.SRC_IN)
            imgWifi.contentDescription = if (connected)
                getString(R.string.wifi_connected_desc) else getString(R.string.wifi_disconnected_desc)
        } catch (e: Exception) {
            imgWifi.setImageResource(R.drawable.ic_wifi_off)
            imgWifi.setColorFilter(Theme.fg(this), PorterDuff.Mode.SRC_IN)
        }
    }

    /** 点击 WIFI 图标：打开系统 WIFI 设置页 */
    private fun openWifiSettings() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.wifi_open_failed, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        MusicPlayer.listener = this
        refreshLoginState()
        bindMini()
        applyIconTints()
        // 启动迷你歌词高频刷新（200ms），退出界面时停止
        miniLyricHandler.removeCallbacks(miniLyricTicker)
        miniLyricHandler.post(miniLyricTicker)
        applyAccentButtonColors()
        updateWifi()
        registerWifiReceiver()
        if (mode == MODE_CURRENT) {
            songList = MusicPlayer.queue()
            queueCount.text = songList.size.toString()
            highlightId = MusicPlayer.current?.id ?: 0L
            songAdapter.notifyDataSetChanged()
        } else if (mode == MODE_LIKED) {
            likedList = LikedSongs.getLikedSongs(this)
            likedCount.text = getString(R.string.liked_count).format(likedList.size)
            likedAdapter.notifyDataSetChanged()
        }
    }

    override fun onPause() {
        super.onPause()
        if (MusicPlayer.listener == this) MusicPlayer.listener = null
        unregisterWifiReceiver()
        miniLyricHandler.removeCallbacks(miniLyricTicker)
    }

    /** 注册 WIFI 状态变化广播：APP 打开期间中途连接/断开都能实时刷新图标 */
    private fun registerWifiReceiver() {
        if (wifiReceiver != null) return
        wifiReceiver = object : BroadcastReceiver() {
            override fun onReceive(c: android.content.Context?, i: Intent?) {
                updateWifi()
            }
        }
        val filter = IntentFilter().apply {
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(android.net.ConnectivityManager.CONNECTIVITY_ACTION)
        }
        registerReceiver(wifiReceiver, filter)
    }

    private fun unregisterWifiReceiver() {
        wifiReceiver?.let { unregisterReceiver(it) }
        wifiReceiver = null
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == REQ_LOGIN) refreshLoginState()
    }

    override fun onSongChanged(song: Song) {
        bindMini()
        // 当前播放列表：更新高亮（用主题强调色），并滚动定位到正在播放的那首
        highlightId = song.id
        if (mode == MODE_CURRENT) {
            songList = MusicPlayer.queue()
            queueCount.text = songList.size.toString()
            songAdapter.notifyDataSetChanged()
            val idx = MusicPlayer.currentIndex()
            if (idx in songList.indices) {
                // 列表很大时平滑滚动会逐行测量导致卡顿，直接瞬时定位更稳；
                // 小列表保留平滑滚动的观感
                if (songList.size > 300) rightList.post { rightList.setSelection(idx) }
                else rightList.smoothScrollToPosition(idx)
            }
        }
    }
    override fun onProgress(cur: Int, dur: Int) {
        updateMiniLyric(cur)
    }
    override fun onPlay(song: Song) {
        miniPlay.setImageResource(R.drawable.ic_mini_pause)
        applyIconTints()
    }
    override fun onToggle(playing: Boolean) {
        miniPlay.setImageResource(if (playing) R.drawable.ic_mini_pause else R.drawable.ic_mini_play)
        applyIconTints()
    }
    override fun onStopped() {
        miniPlay.setImageResource(R.drawable.ic_mini_play)
        applyIconTints()
    }
    override fun onPlaylistEnd() {
        miniPlay.setImageResource(R.drawable.ic_mini_play)
        applyIconTints()
    }
}
