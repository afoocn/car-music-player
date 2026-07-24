package com.luanming.carmusic.api

import android.content.Context
import android.util.Log
import com.luanming.carmusic.model.Playlist
import com.luanming.carmusic.model.PlaylistBrief
import com.luanming.carmusic.model.Song
import com.luanming.carmusic.util.CarLog
import com.luanming.carmusic.util.Crypto
import com.luanming.carmusic.util.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 直连网易云（https://music.163.com）的 weapi 接口。
 * 全程 HTTPS，由 Application 中注册的 Conscrypt 提供 TLS 1.2/1.3，
 * 不需要任何中转服务端。
 *
 * 登录态：登录成功后会拿到网易下发的 MUSIC_U cookie，存于内存(cookie)并持久化到
 * Settings；后续请求自动带上，从而能拉取「我的歌单」「推荐歌单」等需登录的接口。
 */
object ApiClient {

    private const val BASE = "https://music.163.com"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    /** 内存中的登录 cookie（启动时由 App 从 Settings 恢复） */
    var cookie: String? = null
    /** 内存中的用户 id（启动时由 App 从 Settings 恢复；登录成功后写入） */
    var uid: Long = 0L

    /** 登录结果 */
    data class LoginResult(
        val success: Boolean,
        val uid: Long?,
        val nickname: String?,
        val error: String?
    )

    /** 扫码登录轮询结果：code 见网易云 800/801/802/803 约定 */
    data class QrCheckResult(
        val code: Int,
        val success: Boolean,
        val uid: Long,
        val nickname: String
    )

    /** 搜索歌曲 */
    fun search(keyword: String, limit: Int = 30): List<Song> {
        return try {
            val obj = mapOf("s" to keyword, "type" to 1, "offset" to 0, "limit" to limit)
            parseSearch(postWeapi("/weapi/cloudsearch/get/web", obj))
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 歌单详情 */
    fun getPlaylist(id: Long): Playlist? = fetchPlaylist(id)

    /** 取可播放音频地址（HTTPS）。无版权/失败返回 null。
     *  依次尝试多个端点与音质，提升在车机（仅 MUSIC_U / 自动 __csrf）下的成功率。 */
    fun getSongUrl(id: Long, quality: String): String? {
        val attempts = listOf(
            "/weapi/song/enhance/player/url/v1" to mapOf("ids" to "[$id]", "level" to quality, "encodeType" to "mp3"),
            "/weapi/song/enhance/player/url/v1" to mapOf("ids" to "[$id]", "level" to "standard", "encodeType" to "mp3"),
            "/weapi/song/enhance/player/url" to mapOf("ids" to "[$id]", "br" to 320000),
            "/weapi/song/enhance/player/url" to mapOf("ids" to "[$id]", "br" to 128000)
        )
        for ((path, obj) in attempts) {
            val u = tryUrl(path, obj)
            if (u != null) {
                CarLog.d("PLAY", "url ok via $path -> ${u.take(64)}")
                return u
            }
        }
        CarLog.d("PLAY", "url null for song $id (all endpoints returned empty)")
        return null
    }

    private fun tryUrl(path: String, obj: Map<String, Any>): String? {
        return try {
            val json = postWeapi(path, obj)
            val root = JSONObject(json)
            val data = root.optJSONArray("data") ?: return null
            if (data.length() == 0) return null
            val url = data.getJSONObject(0).optString("url", "")
            if (url.isBlank()) null else url
        } catch (e: Exception) {
            null
        }
    }

    /** 取歌词原文（LRC 文本）。无歌词/失败返回 null */
    fun getLyric(id: Long): String? {
        return try {
            val obj = mapOf("id" to id, "lv" to -1, "kv" to -1, "tv" to -1)
            val json = postWeapi("/weapi/song/lyric", obj)
            val root = JSONObject(json)
            val lrc = root.optJSONObject("lrc")
            val lyric = lrc?.optString("lyric", "") ?: ""
            if (lyric.isBlank()) null else lyric
        } catch (e: Exception) {
            null
        }
    }

    /** 获取登录二维码 key（unikey），失败返回 null */
    fun getQrUnikey(): String? {
        return try {
            val json = postWeapi("/weapi/login/qrcode/unikey", mapOf("type" to 1))
            val root = JSONObject(json)
            val candidates = listOf(
                root.optString("unikey", ""),
                root.optString("key", ""),
                root.optJSONObject("result")?.optString("unikey", "") ?: "",
                root.optJSONObject("data")?.optString("unikey", "") ?: "",
                root.optJSONObject("data")?.optString("key", "") ?: ""
            )
            candidates.firstOrNull { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 轮询扫码登录状态。code: 800 过期 / 801 等待 / 802 已扫码待确认 / 803 成功。
     * 803 时 MUSIC_U 可能经由 Set-Cookie 下发，也可能直接放在响应体 JSON 的 cookie 字段里
     * （形如 "MUSIC_U=xxx; __csrf=yyy"）。两者都尝试捕获，确保登录态写入。
     */
    fun checkQrLogin(ctx: Context, key: String): QrCheckResult {
        return try {
            val json = postWeapi(
                "/weapi/login/qrcode/client/login",
                mapOf("key" to key, "type" to 1)
            )
            CarLog.d("checkQrLogin raw=${json.take(400)}")
            val root = JSONObject(json)
            val data = root.optJSONObject("data")
            val code = if (root.has("code")) root.optInt("code", -1)
            else data?.optInt("code", -1) ?: -1
            // 成功判定：803 或 200，且响应携带登录态（cookie 含 MUSIC_U 或 profile 有 userId）。
            // 部分接口/版本对“扫码确认成功”返回的是 200（而非 803），仅用 803 判断会把成功当成
            // “等待中”继续轮询，直到二维码被消耗返回 800 过期才停，导致界面停在失效二维码不跳转。
            val bodyCookie = root.optString("cookie", "")
            val profile = root.optJSONObject("profile") ?: data?.optJSONObject("profile")
            val hasSession = bodyCookie.contains("MUSIC_U=") ||
                    (profile != null && profile.optLong("userId", 0L) != 0L)
            // 803 即“授权登录成功”，是网易云权威成功信号，直接信任（登录态 Cookie 通常经 Set-Cookie
            // 下发，已由 postWeapi 并入内存 cookie；profile 缺失时用 getAccount() 兜底）。
            // 仅当返回 200 时才要求响应确实携带登录态，避免把“等待中”误判为成功。
            val ok = if (code == 803) true else (code == 200 && hasSession)
            CarLog.d("checkQrLogin code=$code ok=$ok hasSession=$hasSession")
            if (!ok) {
                return QrCheckResult(code, false, 0L, "")
            }
            // postWeapi 已把登录响应下发的 Set-Cookie（含 MUSIC_U 与 __csrf）合并进 cookie。
            // 这里只做兜底：若内存 cookie 还没有 MUSIC_U，才用响应体里的值补充，绝不可覆盖 __csrf，
            // 否则后续需登录接口（每日推荐/私人FM/私人雷达）会因请求体 csrf_token 为空被拒。
            val bodyU = extractMusicU(bodyCookie)
            if (bodyU != null && (cookie?.contains("MUSIC_U=") != true)) {
                cookie = if (cookie.isNullOrEmpty()) bodyU else "$cookie; $bodyU"
            }
            var u = profile?.optLong("userId", 0L) ?: 0L
            var nick = profile?.optString("nickname", "") ?: ""
            if (u == 0L) {
                val acc = getAccount()
                u = acc.first
                nick = acc.second
            }
            // 兜底重试一次：账号接口偶发网络抖动返回 0，会让上层误判未登录（isLoggedIn 依赖 uid）
            if (u == 0L && cookie?.contains("MUSIC_U=") == true) {
                val acc = getAccount()
                u = acc.first
                nick = acc.second
                if (u == 0L) nick = if (nick.isBlank()) "网易云用户" else nick
            }
            val ck = cookie ?: ""
            Settings.setCookie(ctx, ck)
            Settings.setUserId(ctx, u)
            Settings.setNickname(ctx, nick)
            ApiClient.uid = u
            CarLog.d("QR login success uid=$u nick=$nick hasMUSIC_U=${ck.contains("MUSIC_U=")}")
            QrCheckResult(803, true, u, nick)
        } catch (e: Exception) {
            CarLog.e("checkQrLogin exception key=$key", e)
            QrCheckResult(-1, false, 0L, "")
        }
    }

    /** 803 未直接带 profile 时，单独拉账户信息 */
    private fun getAccount(): Pair<Long, String> {
        return try {
            val json = postWeapi("/weapi/w/nuser/account/get", mapOf<String, Any>())
            val root = JSONObject(json)
            val account = root.optJSONObject("account")
            val u = account?.optLong("id", 0L) ?: 0L
            val profile = root.optJSONObject("profile")
            val nick = profile?.optString("nickname", "") ?: ""
            Pair(u, nick)
        } catch (e: Exception) {
            Pair(0L, "")
        }
    }

    /** 我创建的歌单（creator 为自己）。需登录。 */
    fun getMyPlaylists(): List<PlaylistBrief> {
        if (uid == 0L) return emptyList()
        return try {
            val obj = mapOf("uid" to uid, "limit" to 1000, "offset" to 0)
            parseUserPlaylist(postWeapi("/weapi/user/playlist", obj))
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 网易推荐的歌单：登录时用个性化推荐，未登录时回退到热门歌单（无需登录）。 */
    fun getRecommendedPlaylists(): List<PlaylistBrief> {
        return try {
            val obj = mapOf("limit" to 30, "total" to true, "n" to 1000)
            val list = parseRecommended(postWeapi("/weapi/personalized/playlist", obj))
            if (list.isNotEmpty()) list else guestPlaylists()
        } catch (e: Exception) {
            guestPlaylists()
        }
    }

    /** 游客可见的热门歌单（/weapi/playlist/list，无需登录） */
    private fun guestPlaylists(): List<PlaylistBrief> {
        return try {
            val obj = mapOf("cat" to "全部", "order" to "hot", "limit" to 30, "offset" to 0)
            parsePlaylistList(postWeapi("/weapi/playlist/list", obj))
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * 会员每日推荐歌曲（登录后可见）。尝试多个候选端点 + 参数，返回第一个成功解析出歌曲的列表。
     * 候选：/weapi/v3/discovery/recommend/songs（带 total/limit/offset）、/weapi/discovery/recommend/songs。
     */
    fun getDailyRecommendSongs(): List<Song> {
        val candidates = listOf(
            "/weapi/v3/discovery/recommend/songs" to mapOf("total" to "true", "limit" to 20, "offset" to 0),
            "/weapi/discovery/recommend/songs" to mapOf("total" to "true", "limit" to 20, "offset" to 0)
        )
        for ((path, params) in candidates) {
            try {
                val json = postWeapi(path, params)
                val root = JSONObject(json)
                val code = root.optInt("code", 200)
                val data = root.optJSONObject("data")
                val arr = data?.optJSONArray("dailySongs")
                CarLog.d("getDailyRecommendSongs path=$path code=$code hasData=${data != null} songs=${arr?.length() ?: 0}")
                if (data != null && arr != null) {
                    val list = (0 until arr.length()).mapNotNull { parseSong(arr.optJSONObject(it)) }
                    if (list.isNotEmpty()) return list
                }
            } catch (e: Exception) {
                CarLog.e("getDailyRecommendSongs path=$path exception", e)
            }
        }
        return emptyList()
    }

    /**
     * 私人 FM（登录后可见）。真实端点为 /weapi/v1/radio/get（多个第三方客户端实测），兼容 /weapi/personal_fm。
     * 该接口是「私人电台」：每次调用只返回一小批（约 3 首）且会按 FM 游标推进。
     * 为凑出可播放的歌单，这里循环多次拉取、按 id 去重累积，直到达到目标数量或某轮无新增（服务端不再推进）为止。
     * 响应可能是 data 数组（每项 {song:{...}, radio:{...}}）或 data.songs。
     */
    fun getPersonalFm(): List<Song> {
        val candidates = listOf("/weapi/v1/radio/get", "/weapi/personal_fm")
        val collected = LinkedHashMap<Long, Song>()
        for (path in candidates) {
            for (round in 0 until 8) {
                try {
                    val json = postWeapi(path, mapOf<String, Any>())
                    val root = JSONObject(json)
                    val code = root.optInt("code", 200)
                    val dataArr = root.optJSONArray("data")
                    val songsArr = dataArr ?: root.optJSONObject("data")?.optJSONArray("songs")
                    if (songsArr == null) break
                    var added = 0
                    for (i in 0 until songsArr.length()) {
                        val item = songsArr.optJSONObject(i) ?: continue
                        val s = item.optJSONObject("song") ?: item
                        val song = parseSong(s) ?: continue
                        if (!collected.containsKey(song.id)) {
                            collected[song.id] = song
                            added++
                        }
                    }
                    CarLog.d("getPersonalFm path=$path round=$round code=$code added=$added total=${collected.size}")
                    if (added == 0) break   // 服务端不再推进，停止循环
                    if (collected.size >= 30) break
                } catch (e: Exception) {
                    CarLog.e("getPersonalFm path=$path round=$round exception", e)
                    break
                }
            }
            if (collected.isNotEmpty()) return collected.values.toList()
        }
        return emptyList()
    }

    /**
     * 用户专属宝藏歌单（登录后可见）：抓取「为你推荐的歌单」(/weapi/v1/discovery/recommend/resource)。
     * 返回每日为当前账号精选的歌单列表（含 id / 名称 / 封面），用于替换原「私人雷达」区块。
     * 结构兼容 recommend 数组（每项 {id,name,picUrl,reason}）或 data.recommend / result.recommend。
     */
    fun getTreasurePlaylists(): List<PlaylistBrief> {
        if (!authed()) return emptyList()
        return try {
            val json = postWeapi("/weapi/v1/discovery/recommend/resource", mapOf<String, Any>())
            val root = JSONObject(json)
            val arr = root.optJSONArray("recommend")
                ?: root.optJSONObject("data")?.optJSONArray("recommend")
                ?: root.optJSONObject("result")?.optJSONArray("recommend")
            CarLog.d("getTreasurePlaylists code=${root.optInt("code", 200)} recommendArr=${arr?.length() ?: -1}")
            val list = ArrayList<PlaylistBrief>()
            arr?.let {
                for (i in 0 until it.length()) {
                    val p = it.optJSONObject(i) ?: continue
                    val id = p.optLong("id")
                    if (id == 0L) continue
                    val name = p.optString("name", "未命名歌单")
                    val cover = p.optString("picUrl",
                        p.optString("coverUrl", p.optString("coverImgUrl", "")))
                    list.add(PlaylistBrief(id, name, cover))
                }
            }
            list
        } catch (e: Exception) {
            CarLog.e("getTreasurePlaylists exception", e)
            emptyList()
        }
    }

    /**
     * 私人雷达（登录后可见）。尝试多个候选端点，返回第一个成功解析出歌曲的列表。
     * 老端点 /weapi/personal/radar/get 在 2025 安全升级后已不可用时，尝试其他候选。
     * 兼容多种响应结构：data.tracks、data.playlist.tracks、data 数组（每项 song/自身）。
     */
    fun getPrivateRadar(): List<Song> {
        val candidates = listOf(
            "/weapi/personal/radar/get",
            "/weapi/v3/personal/radar/get",
            "/weapi/personal/radar",
            "/weapi/recommend/radar",
            "/weapi/personalized/radar"
        )
        for (path in candidates) {
            try {
                val json = postWeapi(path, mapOf<String, Any>())
                val root = JSONObject(json)
                val code = root.optInt("code", 200)
                val data = root.optJSONObject("data")
                val tracks = data?.optJSONArray("tracks")
                    ?: data?.optJSONObject("playlist")?.optJSONArray("tracks")
                val arr = root.optJSONArray("data")
                CarLog.d("getPrivateRadar path=$path code=$code hasData=${data != null} tracks=${tracks?.length() ?: 0} arr=${arr?.length() ?: 0}")
                if (tracks != null) {
                    val list = (0 until tracks.length()).mapNotNull { parseSong(tracks.optJSONObject(it)) }
                    if (list.isNotEmpty()) return list
                }
                if (arr != null) {
                    val songs = ArrayList<Song>()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val s = item.optJSONObject("song") ?: item
                        parseSong(s)?.let { songs.add(it) }
                    }
                    if (songs.isNotEmpty()) return songs
                }
            } catch (e: Exception) {
                CarLog.e("getPrivateRadar path=$path exception", e)
            }
        }
        return emptyList()
    }

    /**
     * 粘贴 Cookie 登录：从用户粘贴的内容里取出 MUSIC_U，写入后用 /weapi/w/nuser/account/get
     * 校验有效性并取回用户信息。成功则持久化（不保存密码）。
     */
    fun loginByCookie(ctx: Context, raw: String): LoginResult {
        // 自动从任意粘贴文本（含完整浏览器 cookie、curl 命令、换行分隔等）中提炼 MUSIC_U 值，
        // 不再要求用户手工删除多余字段。
        val mu = extractMusicUValue(raw)
        if (mu.isNullOrEmpty()) {
            return LoginResult(false, null, null, "未找到 MUSIC_U，请粘贴包含 MUSIC_U 的 Cookie")
        }
        val csrf = extractCsrfValue(raw)
        // 首选「完整浏览器 cookie」：保留 NMTID/WNMCID/_ntes_nuid 等浏览器正常会带的字段 + 真实 __csrf。
        // 仅 MUSIC_U 的裸 cookie 会被网易写接口风控判为「网络环境风险」(-460)，导致红心等写操作失败；
        // 完整 cookie 才是「根正苗红」的请求，能过风控。音频 CDN 只认 MUSIC_U，多余字段不干扰播放。
        // 仅在完整 cookie 也拿不到账号时，才退到裸 cookie 兜底（至少能过账号校验、能播放）。
        val full = extractLoginCookies(raw)
        val minimal = "MUSIC_U=$mu; __csrf=${csrf ?: randomCsrf()}"
        cookie = full ?: minimal
        CarLog.d("COOKIE", "try cookie hasMUSIC_U=true usedFull=${full != null} hasCsrf=${csrf != null}")
        var acc = getAccount()
        var usedFull = full != null
        if (acc.first == 0L && full != null) {
            CarLog.d("COOKIE", "full cookie getAccount failed, retry minimal cookie")
            cookie = minimal
            acc = getAccount()
            usedFull = false
        }
        if (acc.first == 0L) {
            cookie = null
            return LoginResult(false, null, null, "Cookie 无效或已过期")
        }
        val nick = if (acc.second.isBlank()) "用户${acc.first}" else acc.second
        // 持久化「最终成功用的 cookie」：getAccount 内的请求可能已通过 Set-Cookie 合并回真实 __csrf，
        // 必须用合并后的 ApiClient.cookie，而不是登录前的原始字符串。
        Settings.setCookie(ctx, cookie ?: minimal)
        Settings.setUserId(ctx, acc.first)
        Settings.setNickname(ctx, nick)
        uid = acc.first
        CarLog.d("COOKIE", "login ok uid=${acc.first} usedFull=$usedFull hasMUSIC_U=${cookie?.contains("MUSIC_U=") ?: false}")
        return LoginResult(true, acc.first, nick, null)
    }

    /** 从粘贴/抓包文本中提炼 MUSIC_U 的「值」（不含键名）。兼容引号、换行、Cookie: 前缀、多余空格。 */
    private fun extractMusicUValue(raw: String): String? {
        val m = Regex("MUSIC_U\\s*=\\s*\"?\\s*([^\";\\s]+)\\s*\"?").find(raw)
        val v = m?.groupValues?.getOrNull(1)?.trim()
        return if (v.isNullOrEmpty()) null else v
    }

    /** 从粘贴文本中提炼 __csrf 值（请求体 csrf_token 需与会话 __csrf 一致，写接口方可校验通过） */
    private fun extractCsrfValue(raw: String): String? {
        val m = Regex("__csrf\\s*=\\s*\"?\\s*([^\";\\s]+)\\s*\"?").find(raw)
        val v = m?.groupValues?.getOrNull(1)?.trim()
        return if (v.isNullOrEmpty()) null else v
    }

    /** 从粘贴的 Cookie 文本中提取 MUSIC_U=xxx（截到分号或结尾）。仅用于兜底补充登录态。 */
    private fun extractMusicU(raw: String): String? {
        val v = extractMusicUValue(raw) ?: return null
        return "MUSIC_U=$v"
    }

    /**
     * 从粘贴的 Cookie 文本中清洗出较完整的登录 cookie（MUSIC_U + 其余字段 + __csrf），
     * 作为「仅 MUSIC_U」最小 cookie 失败时的兜底方案。处理引号/换行/Cookie: 前缀/重复字段。
     */
    private fun extractLoginCookies(raw: String): String? {
        val mu = extractMusicUValue(raw)
        if (mu.isNullOrEmpty()) return null
        val cleaned = raw
            .replace("(?i)^cookie:\\s*".toRegex(), "")
            .split(";", "\n", "\r", "\t")
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.contains("=") && !it.startsWith("=") }
            .filter { !it.substringBefore("=").trim().equals("MUSIC_U", ignoreCase = true) }
            .toMutableList().apply { add(0, "MUSIC_U=$mu") }
            .distinctBy { it.substringBefore("=").trim().lowercase() }
            .joinToString("; ")
        return if (cleaned.contains("__csrf=")) cleaned
        else "$cleaned; __csrf=${randomCsrf()}"
    }

    /** 生成 16 位十六进制随机串，作为自签发的 __csrf（与请求体 csrf_token 配对通过校验） */
    private fun randomCsrf(): String {
        val chars = "0123456789abcdef"
        val rnd = java.util.Random()
        return buildString {
            repeat(16) { append(chars[rnd.nextInt(chars.length)]) }
        }
    }

    /** 是否处于登录态：以 cookie 含 MUSIC_U 为准（与 UI 的 Settings.isLoggedIn 一致）。
     *  不再强制要求 uid，因为收藏等写操作只需 cookie 校验；而「我喜欢」列表所需的 uid
     *  会在 getLikedIds 内兜底获取。 */
    private fun authed(): Boolean = cookie?.contains("MUSIC_U=") ?: false

    /**
     * 获取「我喜欢的音乐」id 列表，用于红心状态判定。
     * 旧端点 /weapi/song/like/getList 在网易线上已 404（接口下线），
     * 改用标准做法：user/playlist 找到 specialType==5 的「我喜欢的音乐」歌单 → playlist/detail 取歌曲 id。
     * 一次性拉取并缓存（由调用方存入 LikedSongs），避免每次切歌都打网络。失败返回空集合。
     */
    fun getLikedIds(): Set<Long> {
        if (!authed()) return emptySet()
        // uid 可能未在恢复登录态时写入，兜底从 account 接口取一次
        var useUid = uid
        if (useUid == 0L) {
            val acc = getAccount()
            useUid = acc.first
            if (useUid != 0L) uid = useUid
        }
        if (useUid == 0L) return emptySet()
        return try {
            // 1) 取用户歌单，找出 specialType==5 的「我喜欢的音乐」歌单 id
            val plJson = postWeapi("/weapi/user/playlist", mapOf("uid" to useUid, "limit" to 1000, "offset" to 0))
            CarLog.d("LIKELIST raw=${plJson.take(200)}")
            val plRoot = JSONObject(plJson)
            val arr = plRoot.optJSONArray("playlist")
            var likedPlId = 0L
            arr?.let {
                for (i in 0 until it.length()) {
                    val p = it.optJSONObject(i) ?: continue
                    if (p.optInt("specialType", 0) == 5) { likedPlId = p.optLong("id", 0L); break }
                }
            }
            CarLog.d("LIKELIST found specialType5 playlist id=$likedPlId")
            if (likedPlId == 0L) {
                CarLog.d("LIKELIST no specialType5 (code=${plRoot.optInt("code", 200)})")
                return emptySet()
            }
            // 2) 取该歌单详情，收集歌曲 id
            val pl = fetchPlaylist(likedPlId)
            val s = LinkedHashSet<Long>()
            pl?.songs?.forEach { s.add(it.id) }
            CarLog.d("LIKELIST code=200 playlistId=$likedPlId count=${s.size}")
            s
        } catch (e: Exception) {
            CarLog.e("getLikedIds exception", e)
            emptySet()
        }
    }

    /**
     * 获取「我喜欢的音乐」完整 Song 列表（带歌名/歌手/封面），用于「我的红心」歌单展示与播放。
     * 与 getLikedIds 同源：user/playlist 找 specialType==5 歌单 → playlist/detail 取 Song。
     * 失败返回空列表。
     */
    fun getLikedSongs(): List<Song> {
        if (!authed()) return emptyList()
        var useUid = uid
        if (useUid == 0L) {
            val acc = getAccount()
            useUid = acc.first
            if (useUid != 0L) uid = useUid
        }
        if (useUid == 0L) return emptyList()
        return try {
            val plJson = postWeapi("/weapi/user/playlist", mapOf("uid" to useUid, "limit" to 1000, "offset" to 0))
            val plRoot = JSONObject(plJson)
            val arr = plRoot.optJSONArray("playlist")
            var likedPlId = 0L
            arr?.let {
                for (i in 0 until it.length()) {
                    val p = it.optJSONObject(i) ?: continue
                    if (p.optInt("specialType", 0) == 5) { likedPlId = p.optLong("id", 0L); break }
                }
            }
            if (likedPlId == 0L) return emptyList()
            val pl = fetchPlaylist(likedPlId)
            pl?.songs ?: emptyList()
        } catch (e: Exception) {
            CarLog.e("getLikedSongs exception", e)
            emptyList()
        }
    }

    /**
     * 红心收藏 / 取消收藏（喜欢音乐，/weapi/radio/like）。
     * trackId 为歌曲 id，like=true 收藏、false 取消。成功返回 true。
     */
    fun likeSong(trackId: Long, like: Boolean): Boolean {
        if (!authed() || trackId <= 0L) return false
        return try {
            val obj = mapOf(
                "trackId" to trackId,
                "like" to like,
                "alg" to "itembased",
                "time" to 25
            )
            val json = postWeapi("/weapi/radio/like", obj)
            CarLog.d("LIKE raw=${json.take(400)}")
            val root = JSONObject(json)
            val code = root.optInt("code", -1)
            val msg = root.optString("message", "")
            val ok = code == 200 || root.optBoolean("success", false)
            CarLog.d("LIKE trackId=$trackId like=$like code=$code msg=$msg ok=$ok")
            ok
        } catch (e: Exception) {
            CarLog.e("likeSong trackId=$trackId exception", e)
            false
        }
    }

    private fun fetchPlaylist(id: Long): Playlist? {
        return try {
            val obj = mapOf("id" to id, "n" to 1000, "s" to 8)
            parsePlaylist(postWeapi("/weapi/v3/playlist/detail", obj), id)
        } catch (e: Exception) {
            null
        }
    }

    /** 从登录 cookie 中提取 __csrf，供 weapi 请求体携带（网易云校验的是请求体里的 csrf_token，而非仅 URL 参数） */
    private val csrfToken: String
        get() = Regex("__csrf=([^;]+)").find(cookie ?: "")?.groupValues?.getOrNull(1) ?: ""

    private fun postWeapi(path: String, obj: Map<String, Any>): String {
        // 把真实 __csrf 并入请求体，确保每日推荐/私人FM/私人雷达等需登录接口通过校验
        val bodyMap = LinkedHashMap<String, Any>(obj)
        bodyMap["csrf_token"] = csrfToken
        // 每次请求携带唯一 timestamp：扫码轮询的 URL 与加密体在会话内完全相同，
        // 部分运营商/中间代理会据此缓存响应，导致一直返回首次的 801（等待中），
        // 手机端已确认授权却始终收不到 803 → 界面卡在二维码页不跳转。时间戳可破除该缓存。
        val ts = System.currentTimeMillis()
        bodyMap["timestamp"] = ts
        val body = Crypto.weapi(bodyMap)
        val postData = "params=" + URLEncoder.encode(body.params, "UTF-8") +
                "&encSecKey=" + URLEncoder.encode(body.encSecKey, "UTF-8")
        // csrf_token 取自既有的 __csrf（若存在），提升部分接口兼容性
        val csrf = Regex("__csrf=([^;]+)").find(cookie ?: "")?.groupValues?.getOrNull(1) ?: ""
        val conn = URL(BASE + path + "?csrf_token=$csrf&timestamp=$ts").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.setRequestProperty("Referer", "https://music.163.com/")
        conn.setRequestProperty("User-Agent", UA)
        // 绕过网易「网络环境风险」(-460) 风控：网易对写操作(红心等)按请求来源 IP 做风控，
        // 车机出口 IP 可能被判为非可信网络。X-Real-IP/X-Forwarded-For 携带一个国内 IP，
        // 使风控信任请求来自国内容器/网络（与 NeteaseCloudMusicApi 官方 -460 解法一致）。
        conn.setRequestProperty("X-Real-IP", "211.161.244.70")
        conn.setRequestProperty("X-Forwarded-For", "211.161.244.70")
        if (!cookie.isNullOrEmpty()) {
            conn.setRequestProperty("Cookie", cookie)
        }
        conn.connect()
        conn.outputStream.use { os ->
            os.write(postData.toByteArray(charset("UTF-8")))
            os.flush()
        }
        val code = conn.responseCode
        // 收集服务端下发的全部 Set-Cookie（含 MUSIC_U、__csrf 等），合并到登录态
        val merged = linkedMapOf<String, String>()
        fun addFrom(s: String?) {
            s?.split(";")?.firstOrNull()?.trim()?.let { pair ->
                val idx = pair.indexOf('=')
                if (idx > 0) merged[pair.substring(0, idx)] = pair.substring(idx + 1)
            }
        }
        cookie?.split("; ")?.forEach { addFrom(it) }
        conn.headerFields["Set-Cookie"]?.forEach { addFrom(it) }
        if (merged.isNotEmpty()) {
            cookie = merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = BufferedReader(InputStreamReader(stream, "UTF-8")).use { it.readText() }
        conn.disconnect()
        return text
    }

    private fun parseSearch(json: String): List<Song> {
        val root = JSONObject(json)
        val result = root.optJSONObject("result") ?: return emptyList()
        val arr = result.optJSONArray("songs") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { parseSong(arr.optJSONObject(it)) }
    }

    private fun parsePlaylist(json: String, id: Long): Playlist? {
        val root = JSONObject(json)
        val pl = root.optJSONObject("playlist") ?: return null
        val name = pl.optString("name", "未知歌单")
        val cover = pl.optString("coverImgUrl", "")
        val tracks = pl.optJSONArray("tracks") ?: JSONArray()
        val songs = (0 until tracks.length()).mapNotNull { parseSong(tracks.optJSONObject(it)) }
        return Playlist(id, name, cover, songs)
    }

    private fun parseUserPlaylist(json: String): List<PlaylistBrief> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("playlist") ?: return emptyList()
        val result = ArrayList<PlaylistBrief>()
        val myUid = uid
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val creator = p.optJSONObject("creator")
            val creatorId = creator?.optLong("userId", 0L) ?: 0L
            // 只保留自己创建的歌单（订阅的歌单 creator 为别人）
            if (myUid != 0L && creatorId != myUid) continue
            val id = p.optLong("id")
            if (id == 0L) continue
            val name = p.optString("name", "未命名歌单")
            val cover = p.optString("coverImgUrl", "")
            result.add(PlaylistBrief(id, name, cover))
        }
        return result
    }

    private fun parseRecommended(json: String): List<PlaylistBrief> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("result") ?: return emptyList()
        val result = ArrayList<PlaylistBrief>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val id = p.optLong("id")
            if (id == 0L) continue
            val name = p.optString("name", "未命名歌单")
            val cover = p.optString("picUrl", p.optString("coverImgUrl", ""))
            result.add(PlaylistBrief(id, name, cover))
        }
        return result
    }

    private fun parsePlaylistList(json: String): List<PlaylistBrief> {
        val root = JSONObject(json)
        val arr = root.optJSONArray("playlists") ?: return emptyList()
        val result = ArrayList<PlaylistBrief>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val id = p.optLong("id")
            if (id == 0L) continue
            val name = p.optString("name", "未命名歌单")
            val cover = p.optString("coverImgUrl", "")
            result.add(PlaylistBrief(id, name, cover))
        }
        return result
    }

    private fun parseSong(s: JSONObject?): Song? {
        if (s == null) return null
        val id = s.optLong("id")
        if (id == 0L) return null
        val name = s.optString("name", "")
        val artistArr = s.optJSONArray("artists") ?: s.optJSONArray("ar")
        val artist = if (artistArr != null && artistArr.length() > 0)
            artistArr.getJSONObject(0).optString("name", "") else ""
        val albumObj = s.optJSONObject("album") ?: s.optJSONObject("al")
        val albumName = albumObj?.optString("name") ?: ""
        val cover = albumObj?.optString("picUrl") ?: albumObj?.optString("cover") ?: ""
        return Song(id, name, artist, albumName, cover)
    }
}
