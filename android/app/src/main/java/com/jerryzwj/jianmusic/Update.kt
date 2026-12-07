package com.jerryzwj.jianmusic

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 应用内更新清单。
 * 清单放在 https://github.com/jerryzwj/jian-music 的根目录 version.json，APK 放 Releases。
 *
 * 清单只有几百字节，所以每条地址给 8 秒，连不上立刻换下一条；国内优先走加速镜像。
 */
object Update {

    const val REPO = "jerryzwj/jian-music"
    const val REPO_URL = "https://github.com/jerryzwj/jian-music"

    private const val RAW = "https://raw.githubusercontent.com/$REPO/main/version.json"

    private val LIST_URLS = listOf(
        "https://ghfast.top/$RAW",
        "https://gh-proxy.com/$RAW",
        "https://github.com/$REPO/releases/latest/download/version.json",
        "https://cdn.jsdelivr.net/gh/$REPO@main/version.json",
        RAW,
        "https://raw.gitmirror.com/$REPO/main/version.json",
    )

    private val client = OkHttpClient.Builder()
        .callTimeout(8, TimeUnit.SECONDS)
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    data class Info(
        val versionCode: Int,
        val versionName: String,
        val apkUrls: List<String>,
        val size: Long,
        val md5: String,
        val notes: String,
    )

    /**
     * 拉清单。凡是比本机新的立刻返回，避免镜像缓存停在旧版本时漏掉真更新；
     * 都没有更新的就返回版本号最大的那份（用来提示「已是最新」）。
     */
    fun check(currentCode: Int): Info? {
        var lastError: Exception? = null
        val got = ArrayList<Info>(3)
        for (url in LIST_URLS) {
            val info = try {
                parse(text("$url?t=${System.currentTimeMillis()}"))
            } catch (e: Exception) {
                lastError = e
                null
            }
            if (info != null && info.apkUrls.isNotEmpty()) {
                got.add(info)
                if (info.versionCode >= currentCode) return info
            }
        }
        got.maxByOrNull { it.versionCode }?.let { return it }
        lastError?.let { throw it }
        return null
    }

    private fun text(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", BiliApi.UA)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("HTTP ${response.code}")
            return response.body?.string().orEmpty()
        }
    }

    fun parse(raw: String): Info? {
        if (raw.isBlank()) return null
        val json = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return null
        }
        val code = json.optInt("versionCode", 0)
        if (code <= 0) return null

        val urls = ArrayList<String>(3)
        val primary = str(json, "apkUrl")
        if (primary.isNotEmpty()) urls.add(primary)
        val mirror = str(json, "apkUrlMirror")
        if (mirror.isNotEmpty()) urls.add(mirror)
        json.optJSONArray("mirrors")?.let { array ->
            for (i in 0 until array.length()) {
                val m = array.optString(i).trim()
                if (m.isNotEmpty() && !urls.contains(m)) urls.add(m)
            }
        }
        if (urls.isEmpty()) return null

        return Info(
            versionCode = code,
            versionName = str(json, "versionName").ifEmpty { code.toString() },
            apkUrls = urls,
            size = json.optLong("size", 0L),
            md5 = str(json, "md5"),
            notes = str(json, "notes"),
        )
    }

    /** org.json 的 optString 会把 null 读成 "null" */
    private fun str(json: JSONObject, key: String): String {
        val value = json.optString(key).trim()
        return if (value == "null") "" else value
    }
}