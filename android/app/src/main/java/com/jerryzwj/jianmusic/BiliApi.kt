package com.jerryzwj.jianmusic

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 哔哩哔哩 Web 接口的极简封装。
 *
 * 安卓端不需要本地代理：播放器的数据源可以自己带 Referer / UA，
 * 所以这里只负责「签名 + 取数据 + 解析音频直链」。
 */
class BiliApi {

    companion object {
        const val UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        const val REFERER = "https://www.bilibili.com/"

        private val MIXIN = intArrayOf(
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35, 27, 43, 5, 49, 33, 9, 42, 19,
            29, 28, 14, 39, 12, 38, 41, 13, 37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
        )

        // 部分视频多个音质会返回相同 bandwidth，带宽相同时按档位兜底
        private val QUALITY_RANK = mapOf(30251 to 5, 30250 to 4, 30280 to 3, 30380 to 3, 30232 to 2, 30216 to 1)
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private var imgKey = ""
    private var subKey = ""
    private var wbiAt = 0L

    /** 音频直链缓存：key = "bvid:cid"，直链约 2 小时有效，这里 5 分钟就刷新一次 */
    private val audioCache = HashMap<String, Pair<String, Long>>()

    /* ------------------------------ 基础请求 ------------------------------ */

    private fun get(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Referer", REFERER)
            .header("Origin", "https://www.bilibili.com")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            if (body.isBlank()) throw IOException("接口返回为空")
            return JSONObject(body)
        }
    }

    @Synchronized
    private fun wbiKeys(): Pair<String, String> {
        if (imgKey.isNotEmpty() && System.currentTimeMillis() - wbiAt < 3_600_000L) {
            return imgKey to subKey
        }
        val wbiImg = get("https://api.bilibili.com/x/web-interface/nav")
            .optJSONObject("data")?.optJSONObject("wbi_img")
        val img = wbiImg?.optString("img_url").orEmpty().substringAfterLast('/').substringBefore('.')
        val sub = wbiImg?.optString("sub_url").orEmpty().substringAfterLast('/').substringBefore('.')
        if (img.isEmpty() || sub.isEmpty()) throw IOException("拿不到 WBI 密钥")
        imgKey = img
        subKey = sub
        wbiAt = System.currentTimeMillis()
        return img to sub
    }

    private fun md5(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun sign(params: Map<String, Any>, img: String, sub: String): String {
        val mixin = MIXIN.map { (img + sub).getOrNull(it) ?: "" }.joinToString("").take(32)
        val all = params.toMutableMap().apply { put("wts", System.currentTimeMillis() / 1000) }
        val query = all.keys.sorted().joinToString("&") { key ->
            val value = all[key].toString().replace(Regex("[!'()*]"), "")
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        return "$query&w_rid=${md5(query + mixin)}"
    }

    private fun wbiGet(path: String, params: Map<String, Any>): JSONObject {
        val (img, sub) = wbiKeys()
        return get("https://api.bilibili.com$path?${sign(params, img, sub)}")
    }

    /* ------------------------------ 数据整形 ------------------------------ */

    private fun stripTags(text: String): String = text
        .replace(Regex("<[^>]+>"), "")
        .replace("&quot;", "\"")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

    private fun coverOf(pic: String): String = when {
        pic.isBlank() -> ""
        pic.startsWith("//") -> "https:$pic"
        else -> pic
    }

    private fun parseDurationText(text: String): Int {
        val nums = text.split(":").mapNotNull { it.trim().toIntOrNull() }
        return when (nums.size) {
            3 -> nums[0] * 3600 + nums[1] * 60 + nums[2]
            2 -> nums[0] * 60 + nums[1]
            1 -> nums[0]
            else -> 0
        }
    }

    private inline fun JSONArray.forEachObject(block: (JSONObject) -> Unit) {
        for (i in 0 until length()) {
            val obj = optJSONObject(i) ?: continue
            block(obj)
        }
    }

    /* ------------------------------ 业务接口 ------------------------------ */

    /** 视频搜索 */
    fun search(keyword: String, page: Int = 1): List<Song> {
        val json = wbiGet(
            "/x/web-interface/wbi/search/type",
            mapOf(
                "search_type" to "video",
                "keyword" to keyword,
                "page" to page,
                "page_size" to 30,
            ),
        )
        if (json.optInt("code") != 0) throw IOException(json.optString("message", "搜索失败"))
        val result = json.optJSONObject("data")?.optJSONArray("result") ?: return emptyList()
        val songs = ArrayList<Song>()
        result.forEachObject { obj ->
            val bvid = obj.optString("bvid")
            if (bvid.isNotEmpty()) {
                songs.add(
                    Song(
                        bvid = bvid,
                        title = stripTags(obj.optString("title")),
                        author = obj.optString("author"),
                        cover = coverOf(obj.optString("pic")),
                        duration = parseDurationText(obj.optString("duration")),
                        play = obj.optInt("play"),
                        parts = 0, // 搜索接口不给分 P 数，后面按需补查
                    ),
                )
            }
        }
        return songs
    }

    /** 音乐区排行榜 */
    fun ranking(): List<Song> {
        val json = get("https://api.bilibili.com/x/web-interface/ranking/v2?rid=3&type=all")
        val list = json.optJSONObject("data")?.optJSONArray("list") ?: return emptyList()
        val songs = ArrayList<Song>()
        list.forEachObject { obj ->
            val duration = obj.optInt("duration")
            if (duration >= 60) { // 榜单里混着几十秒短片，过滤掉
                songs.add(
                    Song(
                        bvid = obj.optString("bvid"),
                        title = stripTags(obj.optString("title")),
                        author = obj.optJSONObject("owner")?.optString("name").orEmpty(),
                        cover = coverOf(obj.optString("pic")),
                        duration = duration,
                        play = obj.optJSONObject("stat")?.optInt("view") ?: 0,
                        parts = obj.optInt("videos", 1),
                    ),
                )
            }
        }
        return songs
    }

    /** 分 P 列表 */
    fun pages(bvid: String): List<Part> {
        val json = get("https://api.bilibili.com/x/player/pagelist?bvid=$bvid&jsonp=jsonp")
        if (json.optInt("code") != 0) throw IOException(json.optString("message", "分 P 获取失败"))
        val data = json.optJSONArray("data") ?: return emptyList()
        val parts = ArrayList<Part>()
        data.forEachObject { obj ->
            parts.add(
                Part(
                    cid = obj.optLong("cid"),
                    page = obj.optInt("page"),
                    part = obj.optString("part"),
                    duration = obj.optInt("duration"),
                ),
            )
        }
        return parts
    }

    /** 视频标题等信息（播放器通知栏、收藏时补数据用） */
    fun videoInfo(bvid: String): Song {
        val json = get("https://api.bilibili.com/x/web-interface/view?bvid=$bvid")
        if (json.optInt("code") != 0) throw IOException(json.optString("message", "视频不存在或已失效"))
        val data = json.optJSONObject("data") ?: throw IOException("数据为空")
        return Song(
            bvid = bvid,
            title = data.optString("title"),
            author = data.optJSONObject("owner")?.optString("name").orEmpty(),
            cover = coverOf(data.optString("pic")),
            duration = data.optInt("duration"),
            play = data.optJSONObject("stat")?.optInt("view") ?: 0,
            parts = data.optJSONArray("pages")?.length() ?: 1,
        )
    }

    /**
     * 解析 DASH 音频直链，取最高音质。
     * 403（直链过期）时调用方传 force = true 重新解析。
     */
    @Synchronized
    fun audioUrl(bvid: String, cid: Long, force: Boolean = false): String {
        // 队列里没解析过的条目 cid 为 0，这里兜底取第一 P
        val realCid = if (cid > 0) cid else pages(bvid).firstOrNull()?.cid
            ?: throw IOException("没有可播放的分 P")
        val key = "$bvid:$realCid"
        val cached = audioCache[key]
        if (!force && cached != null && cached.second > System.currentTimeMillis()) return cached.first

        val json = wbiGet(
            "/x/player/wbi/playurl",
            mapOf("bvid" to bvid, "cid" to realCid, "fnval" to 4048, "fnver" to 0, "fourk" to 1),
        )
        if (json.optInt("code") != 0) throw IOException(json.optString("message", "解析失败"))
        val dash = json.optJSONObject("data")?.optJSONObject("dash") ?: throw IOException("没有可用的纯音频流")

        val candidates = ArrayList<Triple<Int, Long, String>>()
        dash.optJSONArray("audio")?.forEachObject { obj ->
            val url = obj.optString("baseUrl")
            if (url.isNotEmpty()) candidates.add(Triple(obj.optInt("id"), obj.optLong("bandwidth"), url))
        }
        dash.optJSONObject("dolby")?.optJSONArray("audio")?.forEachObject { obj ->
            val url = obj.optString("baseUrl")
            if (url.isNotEmpty()) candidates.add(Triple(obj.optInt("id"), obj.optLong("bandwidth"), url))
        }
        dash.optJSONObject("flac")?.optJSONObject("audio")?.let { obj ->
            val url = obj.optString("baseUrl")
            if (url.isNotEmpty()) candidates.add(Triple(obj.optInt("id"), obj.optLong("bandwidth"), url))
        }
        if (candidates.isEmpty()) throw IOException("没有可用的纯音频流")

        val best = candidates.maxWith(compareBy({ it.second }, { QUALITY_RANK[it.first] ?: 0 }))
        audioCache[key] = best.third to (System.currentTimeMillis() + 5 * 60_000L)
        return best.third
    }
}

/** 全进程共用一个实例，保证播放器与界面读到同一份直链缓存 */
object BiliApiHolder {
    val api = BiliApi()
}