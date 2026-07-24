package com.luanming.carmusic.util

import android.content.Context
import android.content.SharedPreferences

object Settings {
    private const val PREF = "carmusic_prefs"
    private const val KEY_QUALITY = "quality"
    private const val KEY_COOKIE = "music_u"
    private const val KEY_UID = "uid"
    private const val KEY_NICK = "nick"
    private const val KEY_PLAY_MODE = "play_mode"
    private const val KEY_LYRIC_SIZE = "lyric_size"
    private const val KEY_THEME = "theme_index"
    private const val KEY_SCAN_DIRS = "scan_dirs"
    private const val KEY_SCAN_ALL = "scan_all"
    private const val KEY_EXCLUDE_SHORT = "exclude_short"
    private const val KEY_MIN_DURATION = "min_duration"

    private const val KEY_CACHE_DIR = "cache_dir"
    private const val KEY_MEDIA_STORE_MODE = "media_store_mode"
    private const val KEY_MEDIA_DIR = "media_dir"

    private const val KEY_LAST_QUEUE = "last_queue"
    private const val KEY_LAST_INDEX = "last_index"
    private const val KEY_LAST_POSITION = "last_position"
    private const val KEY_LAST_SAVED_AT = "last_saved_at"
    private const val KEY_DARK = "dark_mode"
    private const val KEY_THEME_GEN = "theme_gen"

    /** 主页迷你播放条歌词字号（sp）/ 颜色（-1=跟随主题） */
    private const val KEY_MINI_LYRIC_SIZE = "mini_lyric_size"
    private const val KEY_MINI_LYRIC_COLOR = "mini_lyric_color"

    const val QUALITY_STANDARD = "standard"
    const val QUALITY_HIGHER = "higher"
    const val QUALITY_EXHIGH = "exhigh"

    /** 播放模式：0 顺序 / 1 歌单循环 / 2 单曲循环 / 3 随机（默认歌单循环，适合车机连续播放） */
    const val PLAY_MODE_ORDER = 0
    const val PLAY_MODE_LOOP_ALL = 1
    const val PLAY_MODE_LOOP_ONE = 2
    const val PLAY_MODE_SHUFFLE = 3

    /** 车机默认用较高音质（192k mp3，兼容性最好） */
    fun getQuality(ctx: Context): String {
        return prefs(ctx).getString(KEY_QUALITY, QUALITY_HIGHER) ?: QUALITY_HIGHER
    }

    fun setQuality(ctx: Context, q: String) {
        prefs(ctx).edit().putString(KEY_QUALITY, q).apply()
    }

    fun getPlayMode(ctx: Context): Int {
        return prefs(ctx).getInt(KEY_PLAY_MODE, PLAY_MODE_LOOP_ALL)
    }

    fun setPlayMode(ctx: Context, mode: Int) {
        prefs(ctx).edit().putInt(KEY_PLAY_MODE, mode).apply()
    }

    /** 歌词字体大小（sp），默认 18 */
    fun getLyricSize(ctx: Context): Int {
        return prefs(ctx).getInt(KEY_LYRIC_SIZE, 18)
    }

    fun setLyricSize(ctx: Context, sp: Int) {
        prefs(ctx).edit().putInt(KEY_LYRIC_SIZE, sp.coerceIn(12, 32)).apply()
    }

    /** 主页迷你播放条歌词字号（sp），默认 18，范围 12–32 */
    fun getMiniLyricSize(ctx: Context): Int =
        prefs(ctx).getInt(KEY_MINI_LYRIC_SIZE, 18)
    fun setMiniLyricSize(ctx: Context, sp: Int) {
        prefs(ctx).edit().putInt(KEY_MINI_LYRIC_SIZE, sp.coerceIn(12, 32)).apply()
    }

    /**
     * 主页迷你播放条歌词颜色：-1 表示跟随主题（用主题次色 appSub）；
     * 否则为具体颜色值（如 0xFFFFEB3B）。
     */
    fun getMiniLyricColor(ctx: Context): Int =
        prefs(ctx).getInt(KEY_MINI_LYRIC_COLOR, -1)
    fun setMiniLyricColor(ctx: Context, color: Int) {
        prefs(ctx).edit().putInt(KEY_MINI_LYRIC_COLOR, color).apply()
    }

    /** 主题：0 默认红 / 1 蓝 / 2 绿 / 3 紫 / 4 橙 */
    const val THEME_RED = 0
    const val THEME_BLUE = 1
    const val THEME_GREEN = 2
    const val THEME_PURPLE = 3
    const val THEME_ORANGE = 4

    fun getTheme(ctx: Context): Int = prefs(ctx).getInt(KEY_THEME, THEME_RED)
    fun setTheme(ctx: Context, t: Int) {
        prefs(ctx).edit().putInt(KEY_THEME, t.coerceIn(0, 4)).apply()
        bumpThemeGen(ctx)
    }

    /** 深色模式开关 */
    fun getDark(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_DARK, false)
    fun setDark(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_DARK, v).apply()
        bumpThemeGen(ctx)
    }

    /** 主题代际：每次切换主题/深色模式时自增，供 Activity 在 onResume 检测并重建 */
    fun getThemeGen(ctx: Context): Int = prefs(ctx).getInt(KEY_THEME_GEN, 0)
    fun bumpThemeGen(ctx: Context) {
        prefs(ctx).edit().putInt(KEY_THEME_GEN, getThemeGen(ctx) + 1).apply()
    }

    /** 本地扫描配置 */
    fun getScanDirs(ctx: Context): Set<String> {
        return prefs(ctx).getStringSet(KEY_SCAN_DIRS, emptySet()) ?: emptySet()
    }
    fun addScanDir(ctx: Context, dir: String) {
        val set = HashSet(getScanDirs(ctx))
        set.add(dir)
        prefs(ctx).edit().putStringSet(KEY_SCAN_DIRS, set).apply()
    }
    fun removeScanDir(ctx: Context, dir: String) {
        val set = HashSet(getScanDirs(ctx))
        set.remove(dir)
        prefs(ctx).edit().putStringSet(KEY_SCAN_DIRS, set).apply()
    }
    fun getScanAll(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SCAN_ALL, false)
    fun setScanAll(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_SCAN_ALL, v).apply()
    }
    fun getExcludeShort(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_EXCLUDE_SHORT, true)
    fun setExcludeShort(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_EXCLUDE_SHORT, v).apply()
    }
    /** 最短时长（秒），默认 30 */
    fun getMinDuration(ctx: Context): Int = prefs(ctx).getInt(KEY_MIN_DURATION, 30)
    fun setMinDuration(ctx: Context, sec: Int) {
        prefs(ctx).edit().putInt(KEY_MIN_DURATION, sec.coerceAtLeast(0)).apply()
    }

    /**
     * 缓存目录：留空 = 默认（应用 cacheDir/proxycache）。
     * 非空时作为代理缓存文件的直接存放目录（整首 mp3 落盘于此）。
     */
    fun getCacheDir(ctx: Context): String = prefs(ctx).getString(KEY_CACHE_DIR, "") ?: ""
    fun setCacheDir(ctx: Context, dir: String) {
        prefs(ctx).edit().putString(KEY_CACHE_DIR, dir.trim()).apply()
    }

    /** 封面/歌词存放模式：0 与歌曲同目录（默认）/ 1 指定自定义目录 */
    const val MEDIA_STORE_SAME_DIR = 0
    const val MEDIA_STORE_CUSTOM = 1
    fun getMediaStoreMode(ctx: Context): Int =
        prefs(ctx).getInt(KEY_MEDIA_STORE_MODE, MEDIA_STORE_SAME_DIR)
    fun setMediaStoreMode(ctx: Context, mode: Int) {
        prefs(ctx).edit().putInt(KEY_MEDIA_STORE_MODE, mode).apply()
    }

    /** 自定义封面/歌词目录（媒体存储模式为 CUSTOM 时生效），留空则用默认 */
    fun getMediaDir(ctx: Context): String = prefs(ctx).getString(KEY_MEDIA_DIR, "") ?: ""
    fun setMediaDir(ctx: Context, dir: String) {
        prefs(ctx).edit().putString(KEY_MEDIA_DIR, dir.trim()).apply()
    }

    /** 退出时保存的播放队列（JSON 字符串） */
    fun getLastQueue(ctx: Context): String = prefs(ctx).getString(KEY_LAST_QUEUE, "") ?: ""
    fun setLastQueue(ctx: Context, json: String) {
        prefs(ctx).edit().putString(KEY_LAST_QUEUE, json).apply()
    }

    fun getLastIndex(ctx: Context): Int = prefs(ctx).getInt(KEY_LAST_INDEX, 0)
    fun setLastIndex(ctx: Context, idx: Int) {
        prefs(ctx).edit().putInt(KEY_LAST_INDEX, idx).apply()
    }

    fun getLastPosition(ctx: Context): Int = prefs(ctx).getInt(KEY_LAST_POSITION, 0)
    fun setLastPosition(ctx: Context, pos: Int) {
        prefs(ctx).edit().putInt(KEY_LAST_POSITION, pos.coerceAtLeast(0)).apply()
    }

    fun getLastSavedAt(ctx: Context): Long = prefs(ctx).getLong(KEY_LAST_SAVED_AT, 0L)
    fun setLastSavedAt(ctx: Context, ts: Long) {
        prefs(ctx).edit().putLong(KEY_LAST_SAVED_AT, ts).apply()
    }

    /** 登录态：只保存网易返回的 MUSIC_U cookie 与用户信息，绝不保存密码 */
    fun getCookie(ctx: Context): String = prefs(ctx).getString(KEY_COOKIE, "") ?: ""

    fun setCookie(ctx: Context, c: String) {
        prefs(ctx).edit().putString(KEY_COOKIE, c).apply()
    }

    fun getUserId(ctx: Context): Long = prefs(ctx).getLong(KEY_UID, 0L)

    fun setUserId(ctx: Context, u: Long) {
        prefs(ctx).edit().putLong(KEY_UID, u).apply()
    }

    fun getNickname(ctx: Context): String = prefs(ctx).getString(KEY_NICK, "") ?: ""

    fun setNickname(ctx: Context, n: String) {
        prefs(ctx).edit().putString(KEY_NICK, n).apply()
    }

    fun isLoggedIn(ctx: Context): Boolean =
        getUserId(ctx) != 0L || getCookie(ctx).contains("MUSIC_U=")

    fun logout(ctx: Context) {
        prefs(ctx).edit().remove(KEY_COOKIE).remove(KEY_UID).remove(KEY_NICK).apply()
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}
