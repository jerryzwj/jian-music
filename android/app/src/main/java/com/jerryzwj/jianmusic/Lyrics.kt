package com.jerryzwj.jianmusic

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** 一行歌词 */
data class LrcLine(val timeMs: Long, val text: String)

/** 一次匹配的结果：歌词行 + 实际匹配到的曲目信息 */
data class LyricsResult(
    val lines: List<LrcLine>,
    val title: String,
    val artist: String,
)

/** 手动匹配时列出来的一条候选 */
data class LyricsCandidate(
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val score: Double,
    val lines: List<LrcLine>,
)

/**
 * lrc.cx 歌词接口。
 *
 * 文档里的 `/api/v1/lyrics/single` 实测 404，能用的只有：
 * - `GET /lyrics?title=&artist=`  返回纯 LRC 文本
 * - `GET /jsonapi?title=&artist=` 返回 10 条候选，带 lrc / duration / score
 *
 * 所以先打 /jsonapi 拿候选，自己排一遍序（歌手、时长、翻唱关键词都要看），
 * 全挂了再退回 /lyrics。
 */
object LyricsApi {

    private const val TAG = "LyricsApi"
    private const val BASE = "https://api.lrc.cx"

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private data class Candidate(
        val title: String,
        val artist: String,
        val duration: Double,
        val score: Double,
        val lrc: String,
    )

    /** 同一首歌反复打开歌词面板不重复请求 */
    private val cache = HashMap<String, LyricsResult?>()

    suspend fun fetch(rawTitle: String, uploader: String, durationSec: Int): LyricsResult? =
        withContext(Dispatchers.IO) {
            val key = "$rawTitle|$uploader|$durationSec"
            if (cache.containsKey(key)) return@withContext cache[key]

            val q = buildQuery(rawTitle, uploader)
            val result = runCatching { viaJson(q.first, q.second, durationSec) }.getOrNull()
                ?: runCatching { viaPlain(q.first, q.second) }.getOrNull()
            cache[key] = result
            result
        }

    /** 给界面用的歌名 */
    fun displayTitle(rawTitle: String, uploader: String): String =
        rawTitle.trim().ifBlank { uploader.trim() }

    /** 歌手名（新接口直接带歌手，原样返回） */
    fun displayArtist(rawTitle: String, uploader: String): String = uploader.trim()

    /**
     * 手动匹配：按用户写的「歌名 / 歌手」拉候选，返回能解析出歌词的若干条，按相关度排序。
     * 自动匹配失败或者匹配错版本时用。
     */
    suspend fun search(title: String, artist: String, durationSec: Int): List<LyricsCandidate> =
        withContext(Dispatchers.IO) {
            val url = buildString {
                append(BASE).append("/jsonapi?title=").append(enc(title))
                if (artist.isNotBlank()) append("&artist=").append(enc(artist))
            }
            val body = runCatching { get(url) }.getOrNull() ?: return@withContext emptyList()
            val arr = runCatching { JSONArray(body) }.getOrNull() ?: return@withContext emptyList()

            val out = ArrayList<LyricsCandidate>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val lrc = o.optString("lrc")
                if (lrc.isBlank() || lrc == "null") continue
                val lines = parse(lrc)
                if (lines.isEmpty()) continue
                val c = Candidate(
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    duration = o.optDouble("duration", 0.0),
                    score = o.optDouble("score", 0.0),
                    lrc = lrc,
                )
                out.add(
                    LyricsCandidate(
                        title = c.title.ifBlank { title },
                        artist = c.artist,
                        album = o.optString("album"),
                        durationSec = c.duration.toInt(),
                        score = rank(c, title, artist, durationSec),
                        lines = lines,
                    )
                )
            }
            out.sortedByDescending { it.score }
                .distinctBy { norm(it.title) to norm(it.artist) }
                .take(20)
        }

    /* ------------------------------ 查询词整理 ------------------------------ */

    /**
     * 把 B 站视频标题收拾成「歌名 + 歌手」。
     * 「有何不可-许嵩」→ (有何不可, 许嵩)；「【4K】庐州月 官方MV」→ (庐州月, UP 主)。
     * 不收拾的话接口会优先返翻唱，实测差别很大。
     */
    private fun buildQuery(rawTitle: String, uploader: String): Pair<String, String> {
        var t = rawTitle
        // 括注整段去掉
        t = t.replace(Regex("[【\\[（(〔][^】\\]）)〕]*[】\\]）)〕]"), " ")
        t = t.replace("《", "").replace("》", "")
        // 常见的水词
        listOf("官方", "高清", "无损", "高音质", "完整版", "纯享版", "纯享", "MV", "mv").forEach {
            t = t.replace(it, " ")
        }
        t = t.replace(Regex("\\s+"), " ").trim()
        // 开头的 P1 / 01 之类
        t = t.replace(Regex("^(P\\d{1,3}|\\d{1,3}[.、]?)\\s+"), "").trim()

        var artist = ""
        // 歌名-歌手：右半边不允许再带横线，避免把 L-O-V-E 拆坏
        val m = Regex("^(.+?)\\s*[-–—]\\s*([^-–—]{1,24})$").find(t)
        if (m != null) {
            t = m.groupValues[1].trim()
            artist = m.groupValues[2].trim()
        }
        if (artist.isBlank()) artist = uploader.trim()
        if (t.isBlank()) t = rawTitle
        return t to artist
    }

    /* ------------------------------ 候选排序 ------------------------------ */

    private fun rank(c: Candidate, qTitle: String, qArtist: String, durationSec: Int): Double {
        var s = c.score

        val ct = norm(c.title)
        val qt = norm(qTitle)
        s += when {
            ct == qt -> 90.0
            ct.startsWith(qt) || qt.startsWith(ct) -> 35.0
            ct.contains(qt) || qt.contains(ct) -> 10.0
            else -> -50.0
        }

        // 歌手对上（B 站 UP 主常常不是歌手，对不上时别一棍子打死）
        if (qArtist.isNotBlank()) {
            val ca = norm(c.artist)
            val qa = norm(qArtist)
            s += when {
                ca.isNotEmpty() && (ca.contains(qa) || qa.contains(ca)) -> 60.0
                else -> -18.0
            }
        }

        // 翻唱 / 伴奏 / 片段 一律往后排
        val badWords = listOf("cover", "翻唱", "原唱", "伴奏", "remix", "dj", "片段", "抖音", "完整版")
        val lowerTitle = c.title.lowercase()
        if (badWords.any { lowerTitle.contains(it) }) s -= 45.0

        // 时长越接近，说明越可能是同一版
        if (durationSec > 0 && c.duration > 1.0) {
            val d = abs(c.duration - durationSec)
            s += when {
                d <= 4 -> 45.0
                d <= 12 -> 22.0
                d <= 35 -> 0.0
                else -> -25.0
            }
        }
        return s
    }

    private fun norm(s: String): String = s
        .lowercase()
        .replace(Regex("[\\s·・\\-–—_/\\\\|,，.。:：'\"“”‘’()（）\\[\\]【】《》!！?？]"), "")
        .trim()

    /* ------------------------------ 两个接口 ------------------------------ */

    private fun viaJson(title: String, artist: String, durationSec: Int): LyricsResult? {
        val url = buildString {
            append(BASE).append("/jsonapi?title=").append(enc(title))
            if (artist.isNotBlank()) append("&artist=").append(enc(artist))
        }
        val body = get(url) ?: return null
        val arr = JSONArray(body)

        val list = ArrayList<Candidate>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val lrc = o.optString("lrc")
            if (lrc.isBlank() || lrc == "null") continue
            list.add(
                Candidate(
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    duration = o.optDouble("duration", 0.0),
                    score = o.optDouble("score", 0.0),
                    lrc = lrc,
                )
            )
        }
        if (list.isEmpty()) return null

        val best = list.maxByOrNull { rank(it, title, artist, durationSec) } ?: return null
        // 歌名对不上就当没匹配到：宁可滚媒体标题，也别把别的歌的歌词顶到这首歌下面
        if (!titleRelated(best.title, title)) return null
        if (rank(best, title, artist, durationSec) < 25.0) return null
        val lines = parse(best.lrc)
        if (lines.isEmpty()) return null
        return LyricsResult(lines, best.title.ifBlank { title }, best.artist)
    }

    /** 候选歌名和查询歌名是否「说的是同一首」：完全相同，或一方包含另一方 */
    private fun titleRelated(candidate: String, query: String): Boolean {
        val c = norm(candidate)
        val q = norm(query)
        if (c.isEmpty() || q.isEmpty()) return false
        if (c == q) return true
        if (c.length < 2 || q.length < 2) return false
        return c.contains(q) || q.contains(c)
    }

    private fun viaPlain(title: String, artist: String): LyricsResult? {
        val url = buildString {
            append(BASE).append("/lyrics?title=").append(enc(title))
            if (artist.isNotBlank()) append("&artist=").append(enc(artist))
        }
        val body = get(url) ?: return null
        val lines = parse(body)
        if (lines.isEmpty()) return null
        return LyricsResult(lines, title, artist)
    }

    private fun get(url: String): String? {
        repeat(2) { attempt ->
            try {
                val req = Request.Builder().url(url).header("User-Agent", UA).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return null
                    val text = resp.body?.string() ?: return null
                    // 接口 404 时会给 {"detail":"Not Found"} 这样的包
                    if (text.trimStart().startsWith("{") && text.contains("\"detail\"")) return null
                    return text
                }
            } catch (e: Exception) {
                Log.w(TAG, "请求失败 try=$attempt $url", e)
                Thread.sleep(600)
            }
        }
        return null
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /* ------------------------------ LRC 解析 ------------------------------ */

    private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    /** 支持一行多时间戳、[00:22.756] / [00:22:75] 两种毫秒写法，跳过 [Verse] 这类段落标记 */
    fun parse(lrc: String): List<LrcLine> {
        val out = ArrayList<LrcLine>()
        lrc.lineSequence().forEach lineLoop@{ raw ->
            val tags = TIME_TAG.findAll(raw).toList()
            if (tags.isEmpty()) return@lineLoop
            val text = raw.substring(tags.last().range.last + 1).trim()
            if (text.isEmpty()) return@lineLoop

            tags.forEach { m ->
                val min = m.groupValues[1].toLongOrNull() ?: return@forEach
                val sec = m.groupValues[2].toLongOrNull() ?: return@forEach
                val frac = m.groupValues[3]
                val ms = when {
                    frac.isEmpty() -> 0L
                    frac.length == 1 -> frac.toLong() * 100
                    frac.length == 2 -> frac.toLong() * 10
                    else -> frac.take(3).toLong()
                }
                out.add(LrcLine(min * 60_000 + sec * 1_000 + ms, text))
            }
        }
        return out
            .sortedBy { it.timeMs }
            .distinctBy { it.timeMs to it.text }
    }
}
