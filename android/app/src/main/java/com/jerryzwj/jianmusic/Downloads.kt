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
 * 清单 index.json 记 bvid/cid/标题/时长，播放时优先用本地文件。
 */
object Downloads {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    fun dir(context: Context): File =
        File(context.filesDir, "downloads").apply { if (!exists()) mkdirs() }

    fun file(context: Context, track: Track): File =
        File(dir(context), "${track.bvid}_${track.cid}.m4a")

    fun has(context: Context, track: Track): Boolean = file(context, track).length() > 0

    fun list(context: Context): List<Track> =
        read(context).filter { file(context, it).length() > 0 }

    fun totalSize(context: Context): Long = list(context).sumOf { file(context, it).length() }

    fun remove(context: Context, track: Track) {
        file(context, track).delete()
        write(context, read(context).filter { it.key != track.key })
    }

    fun removeByBvid(context: Context, bvid: String) {
        read(context).filter { it.bvid == bvid }.forEach { file(context, it).delete() }
        write(context, read(context).filter { it.bvid != bvid })
    }

    /**
     * 拉一条音轨存到本地。直链有几个候选节点，逐个试，全部失败才抛。
     * 先写 .part 再改名，避免下载中断留下半个文件被当成完整音频。
     */
    fun download(context: Context, track: Track, onProgress: (Float) -> Unit): Long {
        val urls = BiliApiHolder.api.audioUrls(track.bvid, track.cid).map {
            if (it.startsWith("http://")) "https://" + it.removePrefix("http://") else it
        }
        val target = file(context, track)
        val temp = File(dir(context), "${track.bvid}_${track.cid}.part")
        var lastError: Exception? = null

        for (url in urls) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("Referer", BiliApi.REFERER)
                    .header("User-Agent", BiliApi.UA)
                    .header("Origin", "https://www.bilibili.com")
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
                                if (total > 0) {
                                    onProgress((received.toFloat() / total).coerceIn(0f, 1f))
                                }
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
            } catch (e: Exception) {
                lastError = e
                temp.delete()
            }
        }
        throw lastError ?: IOException("音频地址都不可用")
    }

    private fun upsert(context: Context, track: Track) {
        val kept = read(context).filter { it.key != track.key }
        write(context, kept + track)
    }

    private fun read(context: Context): List<Track> {
        val file = File(dir(context), "index.json")
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            val list = ArrayList<Track>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val bvid = obj.optString("bvid")
                val cid = obj.optLong("cid")
                if (bvid.isEmpty() || cid <= 0) continue
                list.add(
                    Track(
                        bvid = bvid,
                        cid = cid,
                        title = obj.optString("title"),
                        author = obj.optString("author"),
                        cover = obj.optString("cover"),
                        duration = obj.optInt("duration"),
                        partIndex = obj.optInt("partIndex", 1),
                        partTotal = obj.optInt("partTotal", 1),
                        groupTitle = obj.optString("groupTitle"),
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
                    put("bvid", track.bvid)
                    put("cid", track.cid)
                    put("title", track.title)
                    put("author", track.author)
                    put("cover", track.cover)
                    put("duration", track.duration)
                    put("partIndex", track.partIndex)
                    put("partTotal", track.partTotal)
                    put("groupTitle", track.groupTitle)
                },
            )
        }
        runCatching { File(dir(context), "index.json").writeText(array.toString()) }
    }
}