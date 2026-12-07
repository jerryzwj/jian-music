package com.jerryzwj.jianmusic

/** 列表里的一首歌（搜索结果 / 榜单条目） */
data class Song(
    val bvid: String,
    val title: String,
    val author: String,
    val cover: String,
    val duration: Int,
    val play: Int,
    val parts: Int = 0,
)

/** 分 P */
data class Part(
    val cid: Long,
    val page: Int,
    val part: String,
    val duration: Int,
)

/** 真正进入播放队列的一条音轨：必须带 cid */
data class Track(
    val bvid: String,
    val cid: Long,
    val title: String,
    val author: String,
    val cover: String,
    val duration: Int,
) {
    val key: String get() = "$bvid:$cid"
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