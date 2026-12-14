package com.jerryzwj.jianmusic

/** 列表里的一首歌（搜索结果 / 推荐条目 / 收藏 / 下载） */
data class Song(
    val platform: String,
    val id: String,
    val title: String,
    val artist: String,
    val cover: String,
    val duration: Int = 0,
    val subtitle: String = "",
) {
    val key: String get() = "$platform:$id"
}

/** 真正进入播放队列的一条音轨 */
data class Track(
    val platform: String,
    val id: String,
    val title: String,
    val artist: String,
    val cover: String,
    val duration: Int,
) {
    val key: String get() = "$platform:$id"

    /** 下载列表里显示的出处 */
    val origin: String
        get() = buildString {
            append(platform)
            append(" · ")
            append(title)
        }
}

enum class Tab { RANK, SEARCH, FAV, DOWN }

/** 应用内更新的界面状态 */
sealed interface UpdateUi {
    data object Idle : UpdateUi
    data object Checking : UpdateUi
    data class Latest(val versionName: String) : UpdateUi
    data class Found(val info: Update.Info) : UpdateUi
    data class Downloading(val progress: Float, val received: Long, val total: Long) : UpdateUi
    data class Failed(val reason: String) : UpdateUi
}
