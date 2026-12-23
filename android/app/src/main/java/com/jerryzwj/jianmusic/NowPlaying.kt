package com.jerryzwj.jianmusic

/**
 * 界面（ViewModel）与后台播放服务之间的歌词桥。
 *
 * 歌词在开始播放时就已经拉到，界面把它放进这里，
 * 通知栏由 [PlaybackService] 按播放进度自己算出当前这一句，
 * 这样锁屏 / 退到后台也能一直滚。
 */
object NowPlaying {

    /** 当前曲目的歌词行（真实歌词或媒体信息兜底） */
    @Volatile
    var lines: List<LrcLine> = emptyList()
        private set

    /** 是否是「媒体标题兜底」的假歌词 */
    @Volatile
    var fallback: Boolean = false
        private set

    /** 歌词属于哪一首，防止换歌时旧歌词被顶到新歌下面 */
    @Volatile
    var trackKey: String = ""
        private set

    @Volatile
    var service: PlaybackService? = null

    fun publish(key: String, newLines: List<LrcLine>, isFallback: Boolean) {
        trackKey = key
        lines = newLines
        fallback = isFallback
        service?.onLyricsUpdated()
    }

    fun clear() {
        trackKey = ""
        lines = emptyList()
        fallback = false
        service?.onLyricsUpdated()
    }

    /** 取当前时刻该显示的那一句；还没到第一句就显示第一句 */
    fun lineAt(positionMs: Long): String? {
        val list = lines
        if (list.isEmpty()) return null
        var index = 0
        for (i in list.indices) {
            if (list[i].timeMs <= positionMs + 120) index = i else break
        }
        return list[index].text.ifBlank { null }
    }
}
