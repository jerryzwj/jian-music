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
    /** 副标题，下载列表里用来标明「P1/2 · 原视频标题 · BV号」 */
    val subtitle: String = "",
    /** 下载列表里用来区分同一个视频的不同 P，其他列表为 0 */
    val cid: Long = 0,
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
    /** 第几个 P（从 1 开始），单 P 视频为 1 */
    val partIndex: Int = 1,
    /** 源视频一共几个 P */
    val partTotal: Int = 1,
    /** 源视频标题，多 P 时用来说明这条属于哪个视频 */
    val groupTitle: String = "",
) {
    val key: String get() = "$bvid:$cid"

    /** 下载列表里显示的出处：P1/3 · 《原视频标题》 · BV1xx */
    val origin: String get() = buildString {
        if (partTotal > 1) append("P$partIndex/$partTotal · ")
        // 单 P 视频的 groupTitle 和标题一样，别重复一遍
        val group = groupTitle.ifBlank { author }
        if (group.isNotBlank() && group != title) append(group).append(" · ")
        append(bvid)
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