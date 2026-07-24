package com.luanming.carmusic.util

/**
 * 解析 LRC 歌词文本，返回按时间升序排列的 (时间ms, 文本) 列表。
 * 支持一行多时间戳（[mm:ss.xx][mm:ss.xx]文本）以及普通单行文本。
 */
object LrcParser {

    private val TIME_RE = Regex("\\[(\\d{1,2}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")

    fun parse(raw: String?): List<Pair<Int, String>> {
        if (raw.isNullOrBlank()) return emptyList()
        val map = LinkedHashMap<Int, String>()
        raw.lineSequence().forEach { line ->
            val matches = TIME_RE.findAll(line).toList()
            if (matches.isEmpty()) return@forEach
            val text = line.replace(TIME_RE, "").trim()
            if (text.isEmpty()) return@forEach
            matches.forEach { m ->
                val min = m.groupValues[1].toIntOrNull() ?: 0
                val sec = m.groupValues[2].toIntOrNull() ?: 0
                val fracStr = m.groupValues[3]
                val frac = if (fracStr.isNotEmpty()) {
                    // 可能是 2 位(百分秒)或 3 位(毫秒)，统一归一到毫秒
                    val pad = (fracStr + "000").substring(0, 3).toIntOrNull() ?: 0
                    pad
                } else 0
                val ms = (min * 60 + sec) * 1000 + frac
                map[ms] = text
            }
        }
        return map.toList().sortedBy { it.first }
    }

    /** 根据当前播放时间(ms)找到应高亮的歌词行索引（<= time 的最后一行） */
    fun indexAt(lines: List<Pair<Int, String>>, time: Int): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.size - 1
        var res = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].first <= time) {
                res = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return res
    }
}
