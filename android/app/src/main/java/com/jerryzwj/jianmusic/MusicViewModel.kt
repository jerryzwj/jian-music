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
        loading = true
        message = null
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { api.ranking() }
                songs = list
                heading = "音乐排行榜"
                subheading = "哔哩哔哩音乐区 · 已过滤 1 分钟以下短片"
            } catch (e: Exception) {
                message = e.message ?: "排行榜加载失败"
                songs = emptyList()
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
        heading = "我的收藏"
        subheading = "共 ${songs.size} 首 · 收藏保存在本机"
        message = null
    }

    fun loadDownloads() {
        tab = Tab.DOWN
        expanded = emptyMap()
        downloads = Downloads.list(getApplication())
        songs = downloads.map { track ->
            Song(track.bvid, track.title, track.author, track.cover, track.duration, 0, 1)
        }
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
        subheading = "结果来自哔哩哔哩视频 · ${searchResults.size} 条"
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
                subheading = "结果来自哔哩哔哩视频 · ${list.size} 条"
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
            val index = downloads.indexOfFirst { it.bvid == song.bvid }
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
        if (total > 0) c.seekTo((total * fraction.coerceIn(0f, 1f)).toLong())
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

    fun isDownloaded(song: Song): Boolean = downloads.any { it.bvid == song.bvid }

    fun isDownloaded(track: Track): Boolean = Downloads.has(getApplication(), track)

    /** 多分 P 的视频整包下载：每 P 一条音轨，进度按 P 数折算成整体百分比 */
    fun startDownload(song: Song) {
        if (downloadProgress.containsKey(song.bvid)) return
        val app = getApplication<Application>()
        val main = Handler(Looper.getMainLooper())

        viewModelScope.launch {
            main.post { downloadProgress = downloadProgress + (song.bvid to 0f) }
            try {
                val parts = withContext(Dispatchers.IO) { api.pages(song.bvid) }
                val tracks = if (parts.size > 1) {
                    parts.map { part ->
                        Track(
                            bvid = song.bvid,
                            cid = part.cid,
                            title = part.part.ifBlank { song.title },
                            author = song.author,
                            cover = song.cover,
                            duration = part.duration,
                        )
                    }
                } else {
                    listOf(
                        Track(
                            bvid = song.bvid,
                            cid = parts.firstOrNull()?.cid ?: 0L,
                            title = song.title,
                            author = song.author,
                            cover = song.cover,
                            duration = song.duration,
                        ),
                    )
                }

                var done = 0
                for (track in tracks) {
                    if (!Downloads.has(app, track)) {
                        withContext(Dispatchers.IO) {
                            Downloads.download(app, track) { part ->
                                val base = done.toFloat() / tracks.size
                                val value = (base + part / tracks.size).coerceIn(0f, 1f)
                                main.post { downloadProgress = downloadProgress + (song.bvid to value) }
                            }
                        }
                    }
                    done++
                }

                val local = Downloads.list(app)
                main.post {
                    downloads = local
                    message = if (tracks.size > 1) "已下载 ${tracks.size} 个分 P" else "已下载到本地"
                    if (tab == Tab.DOWN) loadDownloads()
                }
            } catch (e: Exception) {
                main.post { message = "下载失败：${e.message}" }
            } finally {
                main.post { downloadProgress = downloadProgress - song.bvid }
            }
        }
    }

    fun removeDownload(song: Song) {
        val app = getApplication<Application>()
        Downloads.removeByBvid(app, song.bvid)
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