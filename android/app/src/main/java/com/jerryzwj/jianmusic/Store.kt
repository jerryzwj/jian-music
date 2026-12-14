package com.jerryzwj.jianmusic

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 队列 / 收藏 / 播放模式 / 音源平台，全部存本机 SharedPreferences */
class Store(context: Context) {

    private val sp = context.getSharedPreferences("jian_music", Context.MODE_PRIVATE)

    var queueIndex: Int
        get() = sp.getInt("queue_index", -1)
        set(value) = sp.edit().putInt("queue_index", value).apply()

    /** 0 = 列表循环，1 = 单曲循环，2 = 随机 */
    var mode: Int
        get() = sp.getInt("mode", 0)
        set(value) = sp.edit().putInt("mode", value).apply()

    /** 深色（黑夜）模式，默认开；关掉就是白天浅色界面 */
    var dark: Boolean
        get() = sp.getBoolean("dark", true)
        set(value) = sp.edit().putBoolean("dark", value).apply()

    /** 搜索默认平台，上次选了什么就记住 */
    var searchPlatform: String
        get() = sp.getString("search_platform", "netease") ?: "netease"
        set(value) = sp.edit().putString("search_platform", value).apply()

    fun queue(): List<Track> = decode(sp.getString("queue", null))

    fun saveQueue(list: List<Track>) = sp.edit().putString("queue", encode(list)).apply()

    fun favorites(): List<Track> = decode(sp.getString("favorites", null))

    fun saveFavorites(list: List<Track>) = sp.edit().putString("favorites", encode(list)).apply()

    private fun encode(list: List<Track>): String {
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
        return array.toString()
    }

    private fun decode(text: String?): List<Track> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(text)
            val list = ArrayList<Track>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val platform = obj.optString("platform")
                if (id.isEmpty() || platform.isEmpty()) continue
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
}
