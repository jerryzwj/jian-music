package com.jerryzwj.jianmusic

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 离线下载：音频落在 App 私有目录 files/downloads/，
 * 清单 index.json 记平台 / 歌曲 ID / 标题 / 时长，播放时优先用本地文件。
 */
object Downloads {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun dir(context: Context): File =
        File(context.filesDir, "downloads").apply { if (!exists()) mkdirs() }

    fun file(context: Context, track: Track): File =
        File(dir(context), "${sanitize(track.key)}.audio")

    fun has(context: Context, track: Track): Boolean = file(context, track).length() > 0

    fun list(context: Context): List<Track> =
        read(context).filter { file(context, it).length() > 0 }

    fun totalSize(context: Context): Long = list(context).sumOf { file(context, it).length() }

    fun remove(context: Context, track: Track) {
        file(context, track).delete()
        write(context, read(context).filter { it.key != track.key })
    }

    fun removeByKey(context: Context, key: String) {
        read(context).filter { it.key == key }.forEach { file(context, it).delete() }
        write(context, read(context).filter { it.key != key })
    }

    /**
     * 拉一条音轨存到本地。先在服务端把任务准备好，再下载最终音频地址。
     * 先写 .part 再改名，避免下载中断留下半个文件被当成完整音频。
     */
    fun download(context: Context, track: Track, onProgress: (Float) -> Unit): Long {
        val prepared = MusicApiHolder.api.resolve(track)
        val target = file(context, track)
        val temp = File(dir(context), "${sanitize(track.key)}.part")

        val request = Request.Builder()
            .url(prepared.audioUrl)
            .header("User-Agent", MusicApi.UA)
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("响应是空的")
            val total = body.contentLength()

            body.byteStream().use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var received = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        received += n
                        if (total > 0) onProgress((received.toFloat() / total).coerceIn(0f, 1f))
                    }
                    if (received <= 0) throw IOException("下载到的内容是空的")
                }
            }
        }

        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            temp.copyTo(target, overwrite = true)
            temp.delete()
        }
        upsert(context, track)
        onProgress(1f)
        return target.length()
    }

    private fun upsert(context: Context, track: Track) {
        val kept = read(context).filter { it.key != track.key }
        write(context, kept + track)
    }

    private fun sanitize(key: String): String =
        key.replace(Regex("[^A-Za-z0-9]"), "_")

    private fun read(context: Context): List<Track> {
        val file = File(dir(context), "index.json")
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            val list = ArrayList<Track>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val platform = obj.optString("platform")
                val id = obj.optString("id")
                if (platform.isEmpty() || id.isEmpty()) continue
                list.add(
                    Track(
                        platform = platform,
                        id = id,
                        title = obj.optString("title"),
                        artist = obj.optString("artist"),
                        cover = obj.optString("cover"),
                        duration = obj.optInt("duration"),
                    ),
                )
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun write(context: Context, list: List<Track>) {
        val array = JSONArray()
        list.forEach { track ->
            array.put(
                JSONObject().apply {
                    put("platform", track.platform)
                    put("id", track.id)
                    put("title", track.title)
                    put("artist", track.artist)
                    put("cover", track.cover)
                    put("duration", track.duration)
                },
            )
        }
        runCatching { File(dir(context), "index.json").writeText(array.toString()) }
    }
}
