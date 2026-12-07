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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MusicViewModel(app: Application) : AndroidViewModel(app) {

    private val api = BiliApiHolder.api
    private val store = Store(app)

    /* ------------------------------ 列表状态 ------------------------------ */

    var tab by mutableStateOf(Tab.RANK)
        private set
    var songs by mutableStateOf<List<Song>>(emptyList())
        private set
    var heading by mutableStateOf("音乐排行榜")
        private set
    var subheading by mutableStateOf("哔哩哔哩音乐区 · 点任意一条即可收听")
        private set
    var loading by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    /** 每个标签最近一次的列表，切回来先铺上旧的，列表长度不变滚动位置才不会被夹回顶部 */
    private val cache = HashMap<Tab, List<Song>>()

    /** 已展开分 P 的视频：bvid -> 分 P 列表 */
    var expanded by mutableStateOf<Map<String, List<Part>>>(emptyMap())
        private set
    var loadingParts by mutableStateOf<Set<String>>(emptySet())
        private set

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

    /** 最近一次搜索的关键词与结果，切到别的列表后还能原样切回来 */
    var searchKeyword by mutableStateOf("")
        private set
    var searchResults by mutableStateOf<List<Song>>(emptyList())
        private set

    /* ------------------------------ 本地下载 ------------------------------ */

    var downloads by mutableStateOf<List<Track>>(emptyList())
        private set

    /** bvid -> 0..1，下载中的条目在列表里显示百分比 */
    var downloadProgress by mutableStateOf<Map<String, Float>>(emptyMap())
        private set

    /* ------------------------------ 应用内更新 ------------------------------ */

    var updateUi by mutableStateOf<UpdateUi>(UpdateUi.Idle)
        private set

    val appVersionName: String
    val appVersionCode: Int

    private var controller: MediaController? = null
    private var enrichJob: Job? = null

    val currentTrack: Track?
        get() = queue.getOrNull(currentIndex)

    init {
        val info = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        appVersionName = info?.versionName ?: "1.0.0"
        appVersionCode = info?.let {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                it.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                it.versionCode
            }
        } ?: 1
    }

    init {
        connectPlayer()
        downloads = Downloads.list(app)
        Palette.dark = dark
        // 首屏直接铺榜单，不用用户先点一下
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
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    currentIndex = mediaController.currentMediaItemIndex
                    store.queueIndex = currentIndex
                    durationMs = mediaController.duration.coerceAtLeast(0L)
                    positionMs = 0
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    durationMs = mediaController.duration.coerceAtLeast(0L)
                    if (playbackState == Player.STATE_ENDED) isPlaying = false
                }
            })

            controller = mediaController
            controllerReady = true
            currentIndex = if (store.queueIndex in queue.indices) store.queueIndex else if (queue.isEmpty()) -1 else 0
            applyMode()
        }, ContextCompat.getMainExecutor(context))
    }

    /* ------------------------------ 列表加载 ------------------------------ */

    fun loadRanking() {
        tab = Tab.RANK
        expanded = emptyMap()
        songs = cache[Tab.RANK].orEmpty()
        loading = songs.isEmpty()
        message = null
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { api.ranking() }
                songs = list
                cache[Tab.RANK] = list
                heading = "音乐排行榜"
                subheading = "哔哩哔哩音乐区 · 已过滤 1 分钟以下短片"
            } catch (e: Exception) {
                message = e.message ?: "排行榜加载失败"
            } finally {
                loading = false
            }
        }
    }

    fun loadFavorites() {
        tab = Tab.FAV
        expanded = emptyMap()
        songs = favorites.map { fav ->
            Song(fav.bvid, fav.title, fav.author, fav.cover, fav.duration, 0, 1)
        }
        cache[Tab.FAV] = songs
        heading = "我的收藏"
        subheading = "共 ${songs.size} 首 · 收藏保存在本机"
        message = null
    }

    fun loadDownloads() {
        tab = Tab.DOWN
        expanded = emptyMap()
        val raw = Downloads.list(getApplication())
        // 旧版本留下的记录没存 P 序号，按同一 BV 下 cid 的顺序补齐，列表里也能看出是第几个 P
        val grouped = raw.groupBy { it.bvid }
        downloads = raw.map { track ->
            val group = grouped[track.bvid].orEmpty().sortedBy { it.cid }
            if (track.partTotal > 1 || group.size < 2) track
            else track.copy(partIndex = group.indexOf(track) + 1, partTotal = group.size)
        }
        songs = downloads.map { track ->
            Song(
                bvid = track.bvid,
                title = track.title,
                author = track.author,
                cover = track.cover,
                duration = track.duration,
                play = 0,
                parts = 1,
                subtitle = track.origin,
                cid = track.cid,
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
        if (searchResults.isEmpty() && searchKeyword.isBlank()) return
        tab = Tab.SEARCH
        expanded = emptyMap()
        songs = searchResults
        heading = "搜索「$searchKeyword」"
        subheading = "结果来自哔哩哔哩音乐区 · ${searchResults.size} 条"
        message = null
    }

    fun search(rawKeyword: String) {
        val keyword = rawKeyword.trim()
        if (keyword.isEmpty()) return
        message = null

        // 粘贴 BV 号或视频链接时直接解析播放
        val bv = Regex("BV[0-9A-Za-z]{10}").find(keyword)?.value
        if (bv != null) {
            playByBvid(bv)
            return
        }

        tab = Tab.SEARCH
        loading = true
        expanded = emptyMap()
        searchKeyword = keyword
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { api.search(keyword) }
                songs = list
                searchResults = list
                heading = "搜索「$keyword」"
                subheading = "结果来自哔哩哔哩音乐区 · ${list.size} 条"
                if (list.isEmpty()) message = "没有搜到相关视频"
                enrichParts()
            } catch (e: Exception) {
                message = e.message ?: "搜索失败"
                songs = emptyList()
                searchResults = emptyList()
            } finally {
                loading = false
            }
        }
    }

    private fun playByBvid(bvid: String) {
        loading = true
        viewModelScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { api.videoInfo(bvid) }
                val parts = withContext(Dispatchers.IO) { api.pages(bvid) }
                val track = Track(
                    bvid = bvid,
                    cid = parts.firstOrNull()?.cid ?: 0L,
                    title = info.title,
                    author = info.author,
                    cover = info.cover,
                    duration = info.duration,
                )
                playList(listOf(track), 0)
                heading = info.title
                subheading = "BV 直连播放"
            } catch (e: Exception) {
                message = e.message ?: "解析失败"
            } finally {
                loading = false
            }
        }
    }

    /** 搜索接口不给分 P 数，这里低并发补查，查到一条补一条 */
    private fun enrichParts() {
        enrichJob?.cancel()
        val targets = songs.filter { it.parts == 0 }
        if (targets.isEmpty()) return
        enrichJob = viewModelScope.launch {
            var fails = 0
            for (song in targets) {
                if (fails >= 3) break
                try {
                    val parts = withContext(Dispatchers.IO) { api.pages(song.bvid) }
                    updateParts(song.bvid, parts.size)
                    fails = 0
                } catch (e: Exception) {
                    fails++ // 连续失败多半触发了风控，停手
                }
                delay(180)
            }
        }
    }

    private fun updateParts(bvid: String, count: Int) {
        songs = songs.map { if (it.bvid == bvid) it.copy(parts = count) else it }
        searchResults = searchResults.map { if (it.bvid == bvid) it.copy(parts = count) else it }
    }

    /* ------------------------------ 点歌 ------------------------------ */

    /** 行点击：多 P 展开分 P，单 P 直接播 */
    fun onSongClick(song: Song) {
        // 下载页的条目直接用本地文件起播，不用再联网解析
        if (tab == Tab.DOWN) {
            // 同一个视频的不同 P 共用 bvid，必须再按 cid 区分，否则点哪首都放第一首
            val index = downloads.indexOfFirst {
                it.bvid == song.bvid && (song.cid <= 0L || it.cid == song.cid)
            }
            if (index >= 0) playList(downloads, index)
            return
        }
        if (expanded.containsKey(song.bvid)) {
            expanded = expanded - song.bvid
            return
        }
        if (loadingParts.contains(song.bvid)) return

        viewModelScope.launch {
            loadingParts = loadingParts + song.bvid
            try {
                val parts = withContext(Dispatchers.IO) { api.pages(song.bvid) }
                updateParts(song.bvid, parts.size)
                if (parts.size > 1) {
                    expanded = expanded + (song.bvid to parts)
                } else {
                    val cid = parts.firstOrNull()?.cid ?: 0L
                    val tracks = songs.map { s ->
                        if (s.bvid == song.bvid) s.toTrack(cid) else s.toTrack(0L)
                    }
                    val index = songs.indexOfFirst { it.bvid == song.bvid }.coerceAtLeast(0)
                    playList(tracks, index)
                }
            } catch (e: Exception) {
                message = e.message ?: "打开失败"
            } finally {
                loadingParts = loadingParts - song.bvid
            }
        }
    }

    fun onPartClick(song: Song, part: Part) {
        val parts = expanded[song.bvid] ?: return
        val tracks = parts.map { p ->
            Track(song.bvid, p.cid, p.part.ifBlank { song.title }, song.author, song.cover, p.duration)
        }
        val index = parts.indexOfFirst { it.cid == part.cid }.coerceAtLeast(0)
        playList(tracks, index)
        expanded = emptyMap()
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
        // 换歌立刻清掉上一首的歌词，别让旧歌词顶在新歌标题下面
        lyrics = emptyList()
        lyricsMatch = ""
        viewModelScope.launch {
            val r = LyricsApi.fetch(t.title, t.author, t.duration)
            if (lyricsKey != key) return@launch
            lyricsLoading = false
            if (r == null) {
                lyrics = emptyList()
                lyricsMatch = ""
                lyricsError = "没找到《${t.title}》的歌词，换个版本试试"
                if (showLyrics) message = "没找到《${t.title}》的歌词"
            } else {
                lyrics = r.lines
                lyricsMatch = listOf(r.title, r.artist).filter { it.isNotBlank() }.joinToString(" · ")
                lyricsError = null
            }
        }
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
        clearManualLyrics()
        message = "已换用《${candidate.title}》的歌词"
    }

    fun cycleMode() {        mode = when (mode) {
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
    }

    /* ------------------------------ 收藏 ------------------------------ */

    fun isFavorite(song: Song): Boolean = favorites.any { it.bvid == song.bvid }

    fun toggleFavorite(song: Song) {
        val exists = favorites.firstOrNull { it.bvid == song.bvid }
        favorites = if (exists != null) {
            favorites - exists
        } else {
            listOf(song.toTrack(0L)) + favorites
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

    /** 分 P 选择面板：null 表示没打开 */
    var pickerSong by mutableStateOf<Song?>(null)
        private set
    var pickerParts by mutableStateOf<List<Part>>(emptyList())
        private set
    var pickerLoading by mutableStateOf(false)
        private set

    fun isDownloaded(song: Song): Boolean {
        val mine = downloads.filter { it.bvid == song.bvid }
        if (mine.isEmpty()) return false
        return if (song.parts > 1) mine.size >= song.parts else true
    }

    fun isPartDownloaded(song: Song, part: Part): Boolean =
        Downloads.has(getApplication(), trackOf(song, part, pickerParts.size.coerceAtLeast(1)))

    /** 单 P 视频直接下；多 P 视频先让用户挑要下哪个 P */
    fun startDownload(song: Song) {
        if (song.parts > 1) openParts(song) else downloadTracks(song.bvid, 1) { total -> listOf(trackOf(song, null, total)) }
    }

    fun openParts(song: Song) {
        pickerSong = song
        pickerParts = emptyList()
        pickerLoading = true
        viewModelScope.launch {
            try {
                pickerParts = withContext(Dispatchers.IO) { api.pages(song.bvid) }
            } catch (e: Exception) {
                message = "分P读取失败：${e.message}"
                pickerSong = null
            } finally {
                pickerLoading = false
            }
        }
    }

    fun closeParts() {
        pickerSong = null
        pickerParts = emptyList()
        pickerLoading = false
    }

    fun downloadPart(song: Song, part: Part) {
        val total = pickerParts.size.coerceAtLeast(1)
        downloadTracks(song.bvid, total) { listOf(trackOf(song, part, total)) }
    }

    fun downloadAllParts(song: Song) {
        val parts = pickerParts
        if (parts.isEmpty()) return
        downloadTracks(song.bvid, parts.size) { parts.map { part -> trackOf(song, part, parts.size) } }
    }

    private fun trackOf(song: Song, part: Part?, total: Int): Track = Track(
        bvid = song.bvid,
        cid = part?.cid ?: 0L,
        title = part?.part?.ifBlank { song.title } ?: song.title,
        author = song.author,
        cover = song.cover,
        duration = part?.duration ?: song.duration,
        partIndex = part?.page ?: 1,
        partTotal = total,
        groupTitle = song.title,
    )

    /** 真正的下载：拿到音轨列表后逐条下，进度按条数折算 */
    private fun downloadTracks(bvid: String, totalParts: Int, tracksOf: (Int) -> List<Track>) {
        if (downloadProgress.containsKey(bvid)) return
        val app = getApplication<Application>()
        val main = Handler(Looper.getMainLooper())

        viewModelScope.launch {
            main.post { downloadProgress = downloadProgress + (bvid to 0f) }
            try {
                // 单 P 时 cid 还没解析，先查一次分P列表拿 cid
                var tracks = tracksOf(totalParts)
                if (tracks.any { it.cid <= 0L }) {
                    val parts = withContext(Dispatchers.IO) { api.pages(bvid) }
                    tracks = tracks.map { track ->
                        if (track.cid > 0L) track else track.copy(cid = parts.firstOrNull()?.cid ?: 0L)
                    }
                }

                var done = 0
                var failed = 0
                for (track in tracks) {
                    if (!Downloads.has(app, track)) {
                        try {
                            withContext(Dispatchers.IO) {
                                Downloads.download(app, track) { part ->
                                    val base = done.toFloat() / tracks.size
                                    val value = (base + part / tracks.size).coerceIn(0f, 1f)
                                    main.post { downloadProgress = downloadProgress + (bvid to value) }
                                }
                            }
                        } catch (e: Exception) {
                            failed++
                            android.util.Log.w("Download", "${track.key} 失败：${e.message}")
                        }
                    }
                    done++
                }

                val local = Downloads.list(app)
                main.post {
                    downloads = local
                    message = when {
                        failed > 0 -> "有 $failed 个分 P 下载失败，可以重试"
                        tracks.size > 1 -> "已下载 ${tracks.size} 个分 P"
                        else -> "已下载到本地"
                    }
                    closeParts()
                    if (tab == Tab.DOWN) loadDownloads()
                }
            } catch (e: Exception) {
                main.post { message = "下载失败：${e.message}" }
            } finally {
                main.post { downloadProgress = downloadProgress - bvid }
            }
        }
    }

    fun removeDownload(song: Song) {
        val app = getApplication<Application>()
        // 只删这一条：同一个视频的不同 P 是不同文件，不能连带删掉
        val target = Downloads.list(app).firstOrNull {
            it.bvid == song.bvid && (song.cid <= 0L || it.cid == song.cid)
        }
        if (target != null) Downloads.remove(app, target) else Downloads.removeByBvid(app, song.bvid)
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

    private fun Song.toTrack(cid: Long) = Track(bvid, cid, title, author, cover, duration)

    private fun Track.toMediaItem(): MediaItem {
        val artwork = cover.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }
        // 下载过的音轨直接播本地文件，断网也能听
        val local = Downloads.file(getApplication(), this)
        val builder = MediaItem.Builder()
            .setMediaId(key)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(author)
                    .setArtworkUri(artwork)
                    .build(),
            )
        return if (local.length() > 0) {
            builder.setUri(Uri.fromFile(local)).setMimeType("audio/mp4").build()
        } else {
            builder.setUri(Uri.parse("bili://audio?bvid=$bvid&cid=$cid")).build()
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024)
        bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}