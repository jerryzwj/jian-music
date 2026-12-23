package com.jerryzwj.jianmusic

import android.app.Application
import android.content.ComponentName
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MusicViewModel(app: Application) : AndroidViewModel(app) {

    private val api = MusicApiHolder.api
    private val store = Store(app)

    /* ------------------------------ 列表状态 ------------------------------ */

    var tab by mutableStateOf(Tab.RANK)
        private set
    var songs by mutableStateOf<List<Song>>(emptyList())
        private set
    var heading by mutableStateOf("推荐歌曲")
        private set
    var subheading by mutableStateOf("多平台聚合 · 点任意一条即可收听")
        private set
    var loading by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var noMore by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /** 搜索结果展示哪个平台：all = 聚合全部 */
    var searchFilter by mutableStateOf(store.searchFilter)
        private set

    /** 聚合搜索的完整结果（各平台合并去重），界面按 searchFilter 过滤显示 */
    var searchAllResults by mutableStateOf<List<Song>>(emptyList())
        private set

    /* ------------------------------ 推荐歌单 ------------------------------ */

    var playlists by mutableStateOf<List<MusicApi.PlaylistCard>>(emptyList())
        private set
    var playlistsLoading by mutableStateOf(false)
        private set

    /** 打开中的歌单详情；null 表示没打开 */
    var collection by mutableStateOf<MusicApi.Collection?>(null)
        private set
    var collectionLoading by mutableStateOf(false)
        private set
    var collectionError by mutableStateOf<String?>(null)
        private set

    /** 每个标签最近一次的列表，切回来先铺上旧的 */
    private val cache = HashMap<Tab, List<Song>>()

    /* ------------------------------ 播放状态 ------------------------------ */

    var queue by mutableStateOf(store.queue())
        private set
    var currentIndex by mutableStateOf(-1)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var positionMs by mutableStateOf(0L)
        private set
    var durationMs by mutableStateOf(0L)
        private set
    var mode by mutableStateOf(store.mode)
        private set
    var dark by mutableStateOf(store.dark)
        private set
    var controllerReady by mutableStateOf(false)
        private set

    /* ------------------------------ 歌词 ------------------------------ */

    var showLyrics by mutableStateOf(false)
        private set
    var lyrics by mutableStateOf<List<LrcLine>>(emptyList())
        private set
    var lyricsLoading by mutableStateOf(false)
        private set
    var lyricsError by mutableStateOf<String?>(null)
        private set
    /** 实际匹配到的「歌名 · 歌手」，面板顶部显示，方便判断是不是串歌了 */
    var lyricsMatch by mutableStateOf("")
        private set
    /** 拿不到歌词时用媒体标题 / 歌手信息充当滚动歌词 */
    var lyricsFallback by mutableStateOf(false)
        private set
    private var lyricsKey = ""

    /** 手动匹配：搜索结果与加载态 */
    var manualResults by mutableStateOf<List<LyricsCandidate>>(emptyList())
        private set
    var manualLoading by mutableStateOf(false)
        private set
    var manualSearched by mutableStateOf(false)
        private set

    var favorites by mutableStateOf(store.favorites())
        private set

    /** 最近一次搜索的关键词，切到别的列表后还能原样切回来 */
    var searchKeyword by mutableStateOf("")
        private set

    /* ------------------------------ 本地下载 ------------------------------ */

    var downloads by mutableStateOf<List<Track>>(emptyList())
        private set

    /** 歌曲 key -> 0..1，下载中的条目在列表里显示百分比 */
    var downloadProgress by mutableStateOf<Map<String, Float>>(emptyMap())
        private set

    /* ------------------------------ 应用内更新 ------------------------------ */

    var updateUi by mutableStateOf<UpdateUi>(UpdateUi.Idle)
        private set

    val appVersionName: String
    val appVersionCode: Int

    private var controller: MediaController? = null

    /** 播放器正在缓冲（取流慢的时候按钮上转圈提示） */
    var buffering by mutableStateOf(false)
        private set

    /** 连续播放失败计数：成功缓冲一次就清零，用来避免整队失败时空转 */
    private var skipStreak = 0

    /** 当前搜索结果是否来自「B 站」这类单平台查询；非空时切回聚合要重查 */
    private var searchFromPlatformOnly: String? = null

    val currentTrack: Track?
        get() = queue.getOrNull(currentIndex)

    init {
        val info = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        appVersionName = info?.versionName ?: "1.0.0"
        appVersionCode = info?.let {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                it.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION") it.versionCode
            }
        } ?: 1
    }

    init {
        connectPlayer()
        downloads = Downloads.list(app)
        Palette.dark = dark
        // 首屏直接铺推荐，不用用户先点一下
        if (songs.isEmpty() && tab == Tab.RANK) loadRanking()
    }

    fun toggleDark() {
        dark = !dark
        store.dark = dark
        Palette.dark = dark
        message = if (dark) "已切换到夜间模式" else "已切换到白天模式"
    }

    /* ------------------------------ 播放器连接 ------------------------------ */

    private fun connectPlayer() {
        if (controllerReady) return
        val context = getApplication<Application>()
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()

        future.addListener({
            val mediaController = runCatching { future.get() }.getOrNull() ?: return@addListener
            mediaController.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                    // 起播就把歌词拉起来，别等用户点开歌词页才开始加载
                    if (playing && lyrics.isEmpty() && !lyricsLoading) loadLyrics()
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val newIndex = mediaController.currentMediaItemIndex
                    // 同一条被原地替换（通知栏写歌词会改元数据），别重置进度、也别重拉歌词
                    if (newIndex == currentIndex && mediaItem?.mediaId == currentTrack?.key) return
                    currentIndex = newIndex
                    store.queueIndex = currentIndex
                    durationMs = mediaController.duration.coerceAtLeast(0L)
                    positionMs = 0
                    // 换歌立刻同步找歌词，通知栏也能马上滚起来
                    loadLyrics()
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    durationMs = mediaController.duration.coerceAtLeast(0L)
                    buffering = playbackState == Player.STATE_BUFFERING
                    if (playbackState == Player.STATE_READY) skipStreak = 0
                    if (playbackState == Player.STATE_ENDED) isPlaying = false
                }

                override fun onPlayerError(error: PlaybackException) {
                    // 音源取流失败：自动跳下一首；连续多首失败就停下，别一路空转
                    val name = currentTrack?.title ?: "当前歌曲"
                    skipStreak += 1
                    val c = mediaController
                    val hasNext = c.mediaItemCount > 1 && c.currentMediaItemIndex < c.mediaItemCount - 1
                    if (skipStreak >= 3 || !hasNext) {
                        message = if (skipStreak >= 3) {
                            "连续 $skipStreak 首无法播放，已暂停"
                        } else {
                            "「$name」无法播放，队列已播完"
                        }
                        skipStreak = 0
                        c.stop()
                    } else {
                        message = "「$name」无法播放，已自动跳过"
                        c.seekToNextMediaItem()
                    }
                }
            })

            controller = mediaController
            controllerReady = true
            currentIndex = if (store.queueIndex in queue.indices) store.queueIndex else if (queue.isEmpty()) -1 else 0
            applyMode()
            // 上次退出时队列还在：先把当前这手的歌词备好
            if (currentTrack != null) loadLyrics()
        }, ContextCompat.getMainExecutor(context))
    }

    /* ------------------------------ 列表加载 ------------------------------ */

    /** 首页热门 = 服务端共享推荐（Apple Music 精选歌单 + 歌曲） */
    fun loadRanking() {
        tab = Tab.RANK
        songs = cache[Tab.RANK].orEmpty()
        loading = songs.isEmpty()
        noMore = false
        loadingMore = false
        message = null
        playlistsLoading = playlists.isEmpty()
        viewModelScope.launch {
            try {
                val feed = withContext(Dispatchers.IO) { api.homeFeed(30) }
                playlists = feed.playlists
                val tracks = if (feed.tracks.isNotEmpty()) {
                    feed.tracks
                } else {
                    withContext(Dispatchers.IO) { api.recommendations() }
                }
                songs = tracks
                cache[Tab.RANK] = tracks
                heading = "为你推荐"
                subheading = "Apple Music 精选 · 多平台聚合播放"
            } catch (e: Exception) {
                // 首页接口挂了退回纯推荐，别让整页空着
                try {
                    val list = withContext(Dispatchers.IO) { api.recommendations() }
                    songs = list
                    cache[Tab.RANK] = list
                    heading = "推荐歌曲"
                    subheading = "多平台聚合 · 点任意一条即可收听"
                } catch (e2: Exception) {
                    message = e2.message ?: "推荐加载失败"
                }
            } finally {
                loading = false
                playlistsLoading = false
            }
        }
    }

    /** 点开推荐歌单：解析出整份曲目 */
    fun openCollection(card: MusicApi.PlaylistCard) {
        if (collectionLoading) return
        collectionError = null
        collection = MusicApi.Collection(card.platform, card.name, card.url, emptyList(), card.cover)
        collectionLoading = true
        viewModelScope.launch {
            try {
                val detail = withContext(Dispatchers.IO) { api.resolveCollection(card.platform, card.url) }
                collection = detail.copy(
                    title = detail.title.ifBlank { card.name },
                    cover = card.cover,
                )
            } catch (e: Exception) {
                collectionError = e.message ?: "歌单解析失败"
            } finally {
                collectionLoading = false
            }
        }
    }

    fun closeCollection() {
        collection = null
        collectionLoading = false
        collectionError = null
    }

    /** 歌单里点一首：整份歌单进队列，从这首开始 */
    fun playCollection(index: Int) {
        val songs = collection?.songs.orEmpty()
        if (index !in songs.indices) return
        playList(songs.map { it.toTrack() }, index)
        message = "开始播放《${songs[index].title}》"
    }

    fun loadFavorites() {
        tab = Tab.FAV
        songs = favorites.map { fav ->
            Song(fav.platform, fav.id, fav.title, fav.artist, fav.cover, fav.duration)
        }
        cache[Tab.FAV] = songs
        heading = "我的收藏"
        subheading = "共 ${songs.size} 首 · 收藏保存在本机"
        message = null
    }

    fun loadDownloads() {
        tab = Tab.DOWN
        val raw = Downloads.list(getApplication())
        downloads = raw
        songs = raw.map { track ->
            Song(
                platform = track.platform,
                id = track.id,
                title = track.title,
                artist = track.artist,
                cover = track.cover,
                duration = track.duration,
                subtitle = track.origin,
            )
        }
        cache[Tab.DOWN] = songs
        heading = "本地下载"
        subheading = if (songs.isEmpty()) {
            "还没有下载，点列表里的下载按钮试试"
        } else {
            "共 ${songs.size} 首 · ${formatSize(Downloads.totalSize(getApplication()))} · 离线也能听"
        }
        message = null
    }

    /** 从收藏 / 下载切回上次的搜索结果，不重新请求 */
    fun showSearch() {
        if (searchAllResults.isEmpty() && searchKeyword.isBlank()) return
        tab = Tab.SEARCH
        if (searchAllResults.isEmpty() && searchKeyword.isNotBlank()) {
            search(searchKeyword)
            return
        }
        applySearchFilter()
        message = null
    }

    /** 聚合搜索：所有平台并发查一遍，交错合并后按平台去重 */
    fun search(rawKeyword: String) {
        val keyword = rawKeyword.trim()
        if (keyword.isEmpty()) return
        message = null

        tab = Tab.SEARCH
        loading = true
        noMore = false
        loadingMore = false
        searchKeyword = keyword
        songs = emptyList()
        searchAllResults = emptyList()
        searchFromPlatformOnly = null
        // 停在不参与聚合的平台（如 B 站）时，直接按单平台查，别拿聚合结果过滤成空
        if (searchFilter != "all" && MusicApi.aggregatePlatforms.none { it.id == searchFilter }) {
            loading = false
            searchSinglePlatform(searchFilter)
            return
        }
        viewModelScope.launch {
            try {
                val perPlatform = withContext(Dispatchers.IO) {
                    MusicApi.aggregatePlatforms.map { p ->
                        async {
                            runCatching { api.search(p.id, keyword, 10) }.getOrDefault(emptyList())
                        }
                    }.awaitAll()
                }
                val merged = mergeResults(perPlatform)
                searchAllResults = merged
                songs = filtered(merged)
                heading = "搜索「$keyword」"
                subheading = if (searchFilter == "all") {
                    "聚合 ${MusicApi.aggregatePlatforms.size} 个平台 · ${merged.size} 条"
                } else {
                    "${platformLabel(searchFilter)} · ${songs.size} 条"
                }
                if (merged.isEmpty()) message = "没有搜到相关歌曲"
            } catch (e: Exception) {
                message = e.message ?: "搜索失败"
                songs = emptyList()
                searchAllResults = emptyList()
            } finally {
                loading = false
            }
        }
    }

    /** 交错合并：每个平台轮流取一条，同一首歌只留最先出现的平台 */
    private fun mergeResults(groups: List<List<Song>>): List<Song> {
        val out = ArrayList<Song>()
        val seen = HashSet<String>()
        val maxSize = groups.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxSize) {
            groups.forEach { list ->
                val song = list.getOrNull(i) ?: return@forEach
                if (seen.add(song.dedupeKey())) out.add(song)
            }
        }
        return out
    }

    private fun Song.dedupeKey(): String {
        val title = title.lowercase().filter { it.isLetterOrDigit() }
        val singer = artist.lowercase()
            .split('/', '&', ',', '、')
            .firstOrNull().orEmpty()
            .filter { it.isLetterOrDigit() }
        return "$title|$singer"
    }

    private fun filtered(list: List<Song>): List<Song> =
        if (searchFilter == "all") list else list.filter { it.platform == searchFilter }

    private fun applySearchFilter() {
        songs = filtered(searchAllResults)
        heading = "搜索「$searchKeyword」"
        subheading = if (searchFilter == "all") {
            "聚合 ${MusicApi.aggregatePlatforms.size} 个平台 · ${searchAllResults.size} 条"
        } else {
            "${platformLabel(searchFilter)} · ${songs.size} 条"
        }
    }

    /** 平台筛选：聚合平台在已有结果里过滤；B 站这类不参与聚合的平台单独请求一次 */
    fun selectPlatformFilter(platform: String) {
        if (searchFilter == platform) return
        searchFilter = platform
        store.searchFilter = platform
        if (tab != Tab.SEARCH) return
        if (searchFromPlatformOnly == null && platform != "all" &&
            MusicApi.aggregatePlatforms.none { it.id == platform }
        ) {
            searchSinglePlatform(platform)
            return
        }
        if (searchFromPlatformOnly != null && platform == "all") {
            // 从单独平台切回聚合：聚合结果没缓存，重查一遍
            if (searchKeyword.isNotBlank()) search(searchKeyword) else applySearchFilter()
            return
        }
        applySearchFilter()
    }

    /** 只查某一个平台（聚合未覆盖的平台用） */
    private fun searchSinglePlatform(platform: String) {
        val keyword = searchKeyword
        if (keyword.isBlank()) return
        loading = true
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { api.search(platform, keyword, 20) }.getOrDefault(emptyList())
            }
            if (searchFilter != platform) return@launch
            searchFromPlatformOnly = platform
            searchAllResults = list
            songs = list
            heading = "搜索「$keyword」"
            subheading = "${platformLabel(platform)} · ${list.size} 条"
            message = if (list.isEmpty()) "这个平台没搜到相关结果" else null
            loading = false
        }
    }

    /** 列表滚到底部时调用：推荐再拉一批去重追加；搜索 / 收藏 / 下载不支持翻页 */
    fun loadMore() {
        if (loading || loadingMore) return
        when (tab) {
            Tab.FAV, Tab.DOWN -> return
            Tab.SEARCH -> { noMore = true; return }
            Tab.RANK -> Unit
        }
        loadingMore = true
        viewModelScope.launch {
            try {
                val seen = songs.map { it.id }
                val list = withContext(Dispatchers.IO) { api.recommendations(30, seen) }
                val keys = songs.map { it.key }.toHashSet()
                val merged = songs + list.filter { keys.add(it.key) }
                songs = merged
                cache[Tab.RANK] = merged
                if (list.isEmpty()) noMore = true
            } catch (e: Exception) {
                message = e.message ?: "加载更多失败"
            } finally {
                loadingMore = false
            }
        }
    }

    /* ------------------------------ 点歌 ------------------------------ */

    fun onSongClick(song: Song) {
        // 下载页的条目直接用本地文件起播，不用再联网准备
        if (tab == Tab.DOWN) {
            val index = downloads.indexOfFirst { it.key == song.key }
            if (index >= 0) playList(downloads, index)
            return
        }
        val tracks = songs.map { it.toTrack() }
        val index = songs.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
        playList(tracks, index)
    }

    /* ------------------------------ 播放控制 ------------------------------ */

    private fun playList(tracks: List<Track>, index: Int) {
        if (tracks.isEmpty()) return
        queue = tracks
        currentIndex = index.coerceIn(0, tracks.size - 1)
        store.saveQueue(tracks)
        store.queueIndex = currentIndex

        val c = controller ?: return
        c.setMediaItems(tracks.map { it.toMediaItem() }, currentIndex, 0L)
        c.prepare()
        c.play()
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.mediaItemCount == 0) {
            if (queue.isEmpty()) return
            val index = currentIndex.coerceIn(0, queue.size - 1)
            c.setMediaItems(queue.map { it.toMediaItem() }, index, 0L)
            c.prepare()
            c.play()
            return
        }
        if (c.isPlaying) c.pause() else c.play()
    }

    fun next() {
        controller?.takeIf { it.mediaItemCount > 0 }?.seekToNextMediaItem()
    }

    fun previous() {
        val c = controller ?: return
        if (c.currentPosition > 3000) c.seekTo(0) else c.seekToPreviousMediaItem()
    }

    fun seekToFraction(fraction: Float) {
        val c = controller ?: return
        val total = c.duration
        if (total > 0) {
            val target = (total * fraction.coerceIn(0f, 1f)).toLong()
            c.seekTo(target)
            // 先把进度顶上，免得松手后条子等下一次轮询再回弹一下
            positionMs = target
        }
    }

    /* ------------------------------ 歌词 ------------------------------ */

    fun openLyrics() {
        if (currentTrack == null) {
            message = "先挑一首歌再来看歌词"
            return
        }
        showLyrics = true
        loadLyrics()
    }

    fun closeLyrics() {
        showLyrics = false
    }

    /** 拉当前这首的歌词；同一首已经拉到就复用 */
    fun loadLyrics(force: Boolean = false) {
        val t = currentTrack ?: return
        val key = t.key
        if (!force && key == lyricsKey && lyrics.isNotEmpty()) return
        lyricsKey = key
        lyricsLoading = true
        lyricsError = null
        lyricsFallback = false
        // 换歌立刻清掉上一首的歌词，别让旧歌词顶在新歌标题下面
        lyrics = emptyList()
        lyricsMatch = ""
        NowPlaying.clear()
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { MusicApi.lyrics(t.platform, t.id, t.title, t.artist, t.duration) }
                    .getOrNull()
                    ?: LyricsApi.fetch(t.title, t.artist, t.duration)
            }
            if (lyricsKey != key) return@launch
            lyricsLoading = false
            val real = r?.lines.orEmpty()
            if (real.isEmpty()) {
                // 没有歌词（或匹配到的根本不是这首歌）就把媒体标题 / 歌手当字幕，跟着播放滚动
                val fb = fallbackLines(t)
                lyrics = fb
                lyricsMatch = ""
                lyricsFallback = true
                lyricsError = "暂无歌词，正在滚动显示歌曲信息"
                NowPlaying.publish(key, fb, true)
            } else {
                lyrics = real
                lyricsMatch = listOf(r!!.title, r.artist).filter { it.isNotBlank() }.joinToString(" · ")
                lyricsFallback = false
                lyricsError = null
                NowPlaying.publish(key, real, false)
            }
        }
    }

    /** 媒体信息兜底歌词：标题 / 歌手 / 平台按时长均匀铺开，播放时像歌词一样滚动高亮 */
    private fun fallbackLines(t: Track): List<LrcLine> {
        val total = when {
            durationMs > 0 -> durationMs
            t.duration > 0 -> t.duration * 1000L
            else -> 180_000L
        }.coerceAtLeast(20_000L)

        val texts = buildList {
            // 长标题（B 站视频名常见）先按分隔符拆成短句，滚动起来才像歌词
            val title = t.title.ifBlank { "未知歌曲" }
            if (title.length > 16) {
                val phrases = title.split('-', '|', '/', '·', '【', '】', '「', '」', '(', ')')
                    .map { it.trim() }
                    .filter { it.length >= 2 }
                    .flatMap { seg -> chunkTitle(seg) }
                if (phrases.isEmpty()) add(title.take(20)) else phrases.take(6).forEach { add(it) }
            } else {
                add(title)
            }
            if (t.artist.isNotBlank() && t.artist != "未知歌手") add(t.artist)
            val mins = t.duration / 60
            val secs = t.duration % 60
            val extra = buildString {
                append(platformLabel(t.platform))
                if (t.duration > 0) append(" · %d:%02d".format(mins, secs))
            }
            add(extra)
            add("暂无歌词")
        }

        val step = total / texts.size
        return texts.mapIndexed { index, text -> LrcLine(step * index, text) }
    }

    /** 把过长的标题切行：优先在空格处断，尾巴太短就丢掉，避免出现单个字的碎片 */
    private fun chunkTitle(seg: String, max: Int = 18): List<String> {
        if (seg.length <= max) return listOf(seg)
        val out = ArrayList<String>()
        var rest = seg
        while (rest.length > max) {
            var cut = rest.lastIndexOf(' ', max)
            if (cut < max / 2) cut = max
            out.add(rest.take(cut).trim())
            rest = rest.drop(cut).trim()
        }
        if (rest.length >= 4) out.add(rest)
        return out.ifEmpty { listOf(seg.take(max)) }
    }

    /** 手动匹配：用户自己写歌名 / 歌手去搜，列表里挑一条 */
    fun searchLyricsManually(title: String, artist: String) {
        val t = currentTrack ?: return
        manualLoading = true
        manualSearched = false
        manualResults = emptyList()
        viewModelScope.launch {
            val list = LyricsApi.search(title.trim(), artist.trim(), t.duration)
            manualLoading = false
            manualSearched = true
            manualResults = list
        }
    }

    fun clearManualLyrics() {
        manualResults = emptyList()
        manualLoading = false
        manualSearched = false
    }

    /** 用挑中的那条候选替换当前歌词，并记住是手动选的 */
    fun applyLyrics(candidate: LyricsCandidate) {
        val t = currentTrack ?: return
        lyricsKey = t.key
        lyrics = candidate.lines
        lyricsMatch = listOf(candidate.title, candidate.artist)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        lyricsError = null
        lyricsLoading = false
        lyricsFallback = false
        clearManualLyrics()
        NowPlaying.publish(t.key, candidate.lines, false)
        message = "已换用《${candidate.title}》的歌词"
    }

    fun cycleMode() {
        mode = when (mode) {
            0 -> 1
            1 -> 2
            else -> 0
        }
        store.mode = mode
        applyMode()
        message = when (mode) {
            0 -> "列表循环"
            1 -> "单曲循环"
            else -> "随机播放"
        }
    }

    private fun applyMode() {
        val c = controller ?: return
        c.repeatMode = if (mode == 1) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_ALL
        c.shuffleModeEnabled = mode == 2
    }

    /** 由界面每 500ms 调一次，刷新进度 */
    fun tick() {
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        positionMs = c.currentPosition.coerceAtLeast(0L)
        if (c.duration > 0) durationMs = c.duration
    }

    /* ------------------------------ 队列操作 ------------------------------ */

    fun playAt(index: Int) {
        if (index !in queue.indices) return
        currentIndex = index
        store.queueIndex = index
        val c = controller ?: return
        if (c.mediaItemCount != queue.size) {
            c.setMediaItems(queue.map { it.toMediaItem() }, index, 0L)
            c.prepare()
        } else {
            c.seekToDefaultPosition(index)
        }
        c.play()
    }

    fun addToQueue(track: Track) {
        if (queue.any { it.key == track.key }) {
            message = "队列里已经有了"
            return
        }
        queue = queue + track
        store.saveQueue(queue)
        controller?.let { c ->
            if (c.mediaItemCount == queue.size - 1) {
                c.addMediaItem(track.toMediaItem())
            } else {
                c.setMediaItems(queue.map { it.toMediaItem() }, currentIndex.coerceAtLeast(0), 0L)
            }
        }
        message = "已加入播放队列"
    }

    fun removeAt(index: Int) {
        if (index !in queue.indices) return
        val c = controller ?: return
        val tracks = queue.toMutableList().apply { removeAt(index) }
        queue = tracks
        store.saveQueue(tracks)

        if (tracks.isEmpty()) {
            c.stop()
            c.clearMediaItems()
            currentIndex = -1
            durationMs = 0
            positionMs = 0
            return
        }

        if (c.mediaItemCount == queue.size + 1) {
            c.removeMediaItem(index)
            currentIndex = c.currentMediaItemIndex.coerceAtLeast(0)
        } else {
            currentIndex = index.coerceAtMost(tracks.size - 1)
            c.setMediaItems(tracks.map { it.toMediaItem() }, currentIndex, 0L)
            c.prepare()
        }
    }

    fun clearQueue() {
        queue = emptyList()
        currentIndex = -1
        store.saveQueue(queue)
        store.queueIndex = -1
        controller?.run {
            stop()
            clearMediaItems()
        }
        durationMs = 0
        positionMs = 0
        lyrics = emptyList()
        lyricsKey = ""
        lyricsFallback = false
        NowPlaying.clear()
    }

    /* ------------------------------ 收藏 ------------------------------ */

    fun isFavorite(song: Song): Boolean = favorites.any { it.key == song.key }

    fun toggleFavorite(song: Song) {
        val exists = favorites.firstOrNull { it.key == song.key }
        favorites = if (exists != null) {
            favorites - exists
        } else {
            listOf(song.toTrack()) + favorites
        }
        store.saveFavorites(favorites)
        message = if (exists != null) "已取消收藏" else "已收藏"
        if (tab == Tab.FAV) loadFavorites()
    }

    fun toastShown() {
        message = null
    }

    fun hint(text: String) {
        message = text
    }

    /* ------------------------------ 下载 ------------------------------ */

    fun isDownloaded(song: Song): Boolean = downloads.any { it.key == song.key }

    /** 歌词页顶部下载当前正在播放的曲目 */
    fun downloadCurrent() {
        val t = currentTrack ?: return
        startDownload(Song(t.platform, t.id, t.title, t.artist, t.cover, t.duration))
    }

    /** 单首直接下；下载中显示百分比 */
    fun startDownload(song: Song) {
        if (downloadProgress.containsKey(song.key)) return
        val app = getApplication<Application>()
        val main = Handler(Looper.getMainLooper())

        viewModelScope.launch {
            main.post { downloadProgress = downloadProgress + (song.key to 0f) }
            try {
                val track = song.toTrack()
                if (!Downloads.has(app, track)) {
                    withContext(Dispatchers.IO) {
                        Downloads.download(app, track) { part ->
                            main.post {
                                downloadProgress = downloadProgress + (song.key to part.coerceIn(0f, 1f))
                            }
                        }
                    }
                }
                val local = Downloads.list(app)
                main.post {
                    downloads = local
                    message = "已下载到本地"
                    if (tab == Tab.DOWN) loadDownloads()
                }
            } catch (e: Exception) {
                main.post { message = "下载失败：${e.message}" }
            } finally {
                main.post { downloadProgress = downloadProgress - song.key }
            }
        }
    }

    fun removeDownload(song: Song) {
        val app = getApplication<Application>()
        val target = Downloads.list(app).firstOrNull { it.key == song.key }
        if (target != null) Downloads.remove(app, target) else Downloads.removeByKey(app, song.key)
        downloads = Downloads.list(app)
        message = "已删除本地文件"
        if (tab == Tab.DOWN) loadDownloads()
    }

    /* ------------------------------ 应用内更新 ------------------------------ */

    fun checkUpdate() {
        if (updateUi is UpdateUi.Checking || updateUi is UpdateUi.Downloading) return
        updateUi = UpdateUi.Checking
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { Update.check(appVersionCode) }
                updateUi = when {
                    info == null -> UpdateUi.Failed("没有拿到更新清单")
                    info.versionCode > appVersionCode -> UpdateUi.Found(info)
                    else -> UpdateUi.Latest(info.versionName)
                }
            } catch (e: Exception) {
                updateUi = UpdateUi.Failed(e.message ?: "网络不可用")
            }
        }
    }

    fun downloadUpdate() {
        val info = (updateUi as? UpdateUi.Found)?.info ?: return
        val context = getApplication<Application>()

        if (!Updater.canInstall(context)) {
            message = "请先允许「安装未知来源应用」，授权后再点下载"
            Updater.openInstallSettings(context)
            return
        }

        updateUi = UpdateUi.Downloading(0f, 0L, info.size)
        val main = Handler(Looper.getMainLooper())

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val file = Updater.download(context, info.apkUrls, info.size, info.md5) { received, total ->
                    val progress = if (total > 0) (received.toFloat() / total).coerceIn(0f, 1f) else 0f
                    main.post { updateUi = UpdateUi.Downloading(progress, received, total) }
                }
                main.post {
                    updateUi = UpdateUi.Idle
                    Updater.install(context, file)
                }
            } catch (e: Exception) {
                main.post { updateUi = UpdateUi.Failed("下载失败：${e.message}") }
            }
        }
    }

    fun dismissUpdate() {
        if (updateUi is UpdateUi.Downloading) return
        updateUi = UpdateUi.Idle
    }

    /* ------------------------------ 工具 ------------------------------ */

    private fun Song.toTrack(): Track = Track(platform, id, title, artist, cover, duration)

    private fun platformLabel(id: String): String =
        api.platforms.firstOrNull { it.id == id }?.label ?: id

    private fun Track.toMediaItem(): MediaItem {
        val artwork = cover.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }
        // 下载过的音轨直接播本地文件，断网也能听
        val local = Downloads.file(getApplication(), this)
        val builder = MediaItem.Builder()
            .setMediaId(key)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setArtworkUri(artwork)
                    .build(),
            )
        return if (local.length() > 0) {
            builder.setUri(Uri.fromFile(local)).setMimeType("audio/*").build()
        } else {
            val uri = Uri.Builder()
                .scheme("music")
                .authority("track")
                .appendQueryParameter("platform", platform)
                .appendQueryParameter("id", id)
                .appendQueryParameter("title", title)
                .appendQueryParameter("artist", artist)
                .appendQueryParameter("cover", cover)
                .appendQueryParameter("duration", duration.toString())
                .build()
            builder.setUri(uri).build()
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024)
        bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}
