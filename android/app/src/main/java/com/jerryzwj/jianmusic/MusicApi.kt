package com.jerryzwj.jianmusic

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * music.op.wiki 聚合音乐接口封装。
 *
 * 播放链路：搜索 / 推荐取元数据 → 点歌后创建 playback 任务 → 轮询到 completed → 取 audio_url。
 * 接口不需要登录态、不需要 Cookie；媒体地址以最新状态响应为准，相对路径用基址解析。
 */
object MusicApi {

    const val BASE = "https://music.op.wiki"
    const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    data class PlatformOption(val id: String, val label: String)

    data class Prepared(
        val audioUrl: String,
        val title: String,
        val artist: String,
        val duration: Int,
        val contentType: String?,
    )

    /** 聚合搜索覆盖的平台；顺序即结果交错顺序，Apple 排后避免全是它的版本 */
    val platforms: List<PlatformOption> = listOf(
        PlatformOption("netease", "网易云"),
        PlatformOption("tencent", "QQ音乐"),
        PlatformOption("applemusic", "Apple"),
        PlatformOption("bilibili", "B站"),
        PlatformOption("youtubemusic", "YT"),
    )

    /**
     * 默认「聚合」只查这几个平台：B 站是视频源、搜索命中多是合集视频，
     * 取流经常返回 -404，所以保留 B 站单独筛选，但不进聚合结果。
     */
    val aggregatePlatforms: List<PlatformOption> =
        platforms.filterNot { it.id == "bilibili" }

    /** 推荐歌单卡片 */
    data class PlaylistCard(
        val id: String,
        val name: String,
        val curator: String,
        val description: String,
        val cover: String,
        val url: String,
        val platform: String = "applemusic",
        /** 接口会混着返回专辑卡（resource_type=albums），界面据此分两行展示 */
        val isAlbum: Boolean = false,
    )

    /** 首页推荐：歌单卡片 + 歌曲 */
    data class HomeFeed(val playlists: List<PlaylistCard>, val tracks: List<Song>)

    /** 解析出来的歌单内容 */
    data class Collection(
        val platform: String,
        val title: String,
        val url: String,
        val songs: List<Song>,
        val cover: String = "",
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** 已准备好的音频地址缓存：key = platform:id:quality，任务音频约 2 小时内有效 */
    private val preparedCache = HashMap<String, CacheEntry>()

    private data class CacheEntry(val prepared: Prepared, val expireAt: Long)

    /* ------------------------------ 业务接口 ------------------------------ */

    /** 搜索歌曲 */
    fun search(platform: String, q: String, limit: Int = 20): List<Song> {
        val url = "$BASE/api/v1/search?platform=${enc(platform)}&q=${enc(q)}&limit=$limit"
        val arr = JSONArray(get(url) ?: throw IOException("搜索返回为空"))
        return shapeArray(arr)
    }

    /** 共享推荐（服务端源，非个人账号历史）；exclude 传已见过的歌曲 ID，便于翻页去重 */
    fun recommendations(limit: Int = 30, exclude: List<String> = emptyList()): List<Song> {
        val url = buildString {
            append("$BASE/api/v1/recommendations?limit=$limit")
            if (exclude.isNotEmpty()) {
                append("&exclude=").append(enc(exclude.joinToString(",")))
            }
        }
        val arr = JSONArray(get(url) ?: throw IOException("推荐返回为空"))
        return shapeArray(arr)
    }

    /** 首页推荐：Apple Music 精选歌单 + 歌曲（服务端共享源） */
    fun homeFeed(limit: Int = 30): HomeFeed {
        val body = get("$BASE/api/v1/recommendations/home?limit=$limit") ?: throw IOException("推荐返回为空")
        val json = JSONObject(body)
        val tracks = shapeArray(json.optJSONArray("tracks") ?: JSONArray())
        val playlists = ArrayList<PlaylistCard>()
        val list = json.optJSONArray("playlists") ?: JSONArray()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (url.isEmpty()) continue
            playlists.add(
                PlaylistCard(
                    id = o.optString("id"),
                    name = o.optString("name").ifBlank { "推荐歌单" },
                    curator = o.optString("curator"),
                    description = o.optString("description"),
                    cover = normalizeCover(o.optString("cover")),
                    url = url,
                    platform = "applemusic",
                    isAlbum = o.optString("resource_type").contains("album", ignoreCase = true),
                ),
            )
        }
        return HomeFeed(playlists, tracks)
    }

    /** 解析公开歌单 / 专辑：拿回整份曲目元数据，播放时再逐首准备音频 */
    fun resolveCollection(platform: String, url: String, limit: Int = 300): Collection {
        val api = "$BASE/api/v1/collections/resolve?platform=${enc(platform)}&url=${enc(url)}&limit=$limit"
        val body = get(api) ?: throw IOException("歌单解析失败")
        val json = JSONObject(body)
        return Collection(
            platform = json.optString("platform").ifBlank { platform },
            title = json.optString("title").ifBlank { "歌单" },
            url = json.optString("source_url").ifBlank { url },
            songs = shapeArray(json.optJSONArray("items") ?: JSONArray()),
        )
    }

    /**
     * 把一条音轨准备成可播的音频地址。
     * 重复命中缓存直接返回；否则建任务并轮询到 completed，拿到最新 audio_url。
     * 在 IO 线程 / 数据源打开线程里调用。
     */
    @Synchronized
    fun resolve(track: Track, quality: String = "high"): Prepared {
        val cacheKey = "${track.platform}:${track.id}:$quality"
        preparedCache[cacheKey]?.let {
            if (System.currentTimeMillis() < it.expireAt) return it.prepared
        }

        val body = JSONObject().apply {
            put("platform", track.platform)
            put("query", track.title)
            put("selected_id", track.id)
            put("quality", quality)
            put("include_cover", false)
        }
        var task = postJson("/api/v1/playbacks", body)
        // POST 响应把任务详情放在 playback 里；GET 任务详情时直接就是任务对象
        task = task.optJSONObject("playback") ?: task

        // 命中缓存可能直接 completed；否则轮询（20s 内未就绪即判失败，避免长时间卡住）
        val deadline = System.currentTimeMillis() + 20_000L
        while (true) {
            val status = task.optString("status")
            if (status == "completed") break
            if (status == "failed") throw IOException(task.optString("error", "音频准备失败"))
            if (System.currentTimeMillis() > deadline) throw IOException("音频准备超时，请稍后再试")
            Thread.sleep(700)
            val id = task.optString("id")
            task = getJson("$BASE/api/v1/playbacks/$id")
        }

        val audioUrl = resolveUrl(task.optString("audio_url"))
        val prepared = Prepared(
            audioUrl = audioUrl,
            title = task.optString("title").ifBlank { track.title },
            artist = task.optString("artist").ifBlank { track.artist },
            duration = task.optInt("duration", track.duration),
            contentType = task.optString("content_type").ifBlank { null },
        )
        preparedCache[cacheKey] = CacheEntry(prepared, System.currentTimeMillis() + 2 * 3600_000L)
        return prepared
    }

    /** 按平台歌曲 ID 取歌词；找不到返回 null */
    fun lyrics(platform: String, trackId: String, title: String, artist: String, duration: Int): LyricsResult? {
        val query = buildString {
            append("platform=").append(enc(platform))
            append("&track_id=").append(enc(trackId))
            if (title.isNotBlank()) append("&title=").append(enc(title))
            if (artist.isNotBlank()) append("&artist=").append(enc(artist))
            if (duration > 0) append("&duration=").append(duration)
        }
        val body = get("$BASE/api/v1/lyrics?$query") ?: return null
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (!json.optBoolean("available", false)) return null
        val plain = json.optString("plain")
        val lines = LyricsApi.parse(plain)
        if (lines.isEmpty()) return null
        return LyricsResult(lines, title, artist)
    }

    /* ------------------------------ 内部工具 ------------------------------ */

    private fun shapeArray(arr: JSONArray): List<Song> {
        val out = ArrayList<Song>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isEmpty()) continue
            out.add(
                Song(
                    platform = o.optString("platform"),
                    id = id,
                    title = o.optString("song"),
                    artist = o.optString("singer"),
                    cover = normalizeCover(o.optString("cover")),
                ),
            )
        }
        return out
    }

    /** 126.net 等封面常见 http 明文，targetSdk 34 默认禁明文，统一提到 https */
    private fun normalizeCover(pic: String): String = when {
        pic.isBlank() -> ""
        pic.startsWith("http://") -> "https://" + pic.removePrefix("http://")
        else -> pic
    }

    private fun get(url: String): String? {
        var last: Exception? = null
        repeat(2) { attempt ->
            try {
                val req = Request.Builder().url(url).header("User-Agent", UA).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    return resp.body?.string().orEmpty().ifEmpty { null }
                }
            } catch (e: Exception) {
                last = e
                Log.w("MusicApi", "GET 失败 try=$attempt $url", e)
                if (attempt == 0) Thread.sleep(300)
            }
        }
        return null
    }

    private fun getJson(url: String): JSONObject {
        val body = get(url) ?: throw IOException("接口返回为空")
        return JSONObject(body)
    }

    private fun postJson(path: String, body: JSONObject): JSONObject {
        var last: Exception? = null
        repeat(2) { attempt ->
            try {
                val req = Request.Builder()
                    .url("$BASE$path")
                    .header("User-Agent", UA)
                    .header("Content-Type", "application/json")
                    .post(body.toString().toRequestBody())
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val text = resp.body?.string().orEmpty()
                    return JSONObject(text)
                }
            } catch (e: Exception) {
                last = e
                Log.w("MusicApi", "POST 失败 try=$attempt $path", e)
                if (attempt == 0) Thread.sleep(400)
            }
        }
        throw last ?: IOException("请求失败")
    }

    private fun resolveUrl(maybeRelative: String): String = try {
        when {
            maybeRelative.startsWith("http://") || maybeRelative.startsWith("https://") -> maybeRelative
            else -> URL(URL("$BASE/"), maybeRelative).toString()
        }
    } catch (e: Exception) {
        maybeRelative
    }

    private fun enc(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/** 全进程共用一个实例，播放器数据源与界面读到同一份地址缓存 */
object MusicApiHolder {
    val api = MusicApi
}
