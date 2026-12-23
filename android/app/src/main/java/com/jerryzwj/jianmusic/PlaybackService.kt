package com.jerryzwj.jianmusic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaButtonReceiver
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import android.support.v4.media.session.PlaybackStateCompat

/**
 * 后台播放服务：ExoPlayer + MediaSession。
 *
 * 通知栏不走 media3 的默认样式，自己发一条 MediaStyle 常驻通知，
 * 第二行就是按进度滚动的歌词（没有歌词时用媒体标题兜底），
 * 锁屏 / 后台 / 息屏都不会断。
 */
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

    private val handler = Handler(Looper.getMainLooper())
    private var inForeground = false
    private var lastNotifiedLine: String? = null
    private var lastNotifyAt = 0L

    /** 每条曲目的真实歌手：把歌词写进元数据、顶掉 artist 之后还要能还原 */
    private val realArtists = HashMap<String, String>()
    private var applyingLyric = false

    /** 跟着播放进度刷新歌词行的定时器（400ms 一次，只在行变化时重发通知） */
    private val lyricTicker = object : Runnable {
        override fun run() {
            val player = session?.player
            if (player == null || player.mediaItemCount == 0) {
                handler.postDelayed(this, 600)
                return
            }
            val line = NowPlaying.lineAt(player.currentPosition)
            if (line != lastNotifiedLine) {
                lastNotifiedLine = line
                // 系统媒体卡（Android 13+ 的通知栏 / 锁屏）第二行读的是 MediaSession 元数据，
                // 所以歌词必须写进 artist，光改通知文本是看不见的
                syncLyricMetadata(line)
                pushNotification()
            }
            handler.postDelayed(this, 400)
        }
    }

    override fun onCreate() {
        super.onCreate()

        val mediaSources = ProgressiveMediaSource.Factory(
            MusicDataSourceFactory(MusicApiHolder.api),
            DefaultExtractorsFactory().setConstantBitrateSeekingEnabled(true),
        )
            // 取流失败不反复重试，直接走 onPlayerError 自动跳过
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(0))

        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSources)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true, // 打断别的音频（比如正在放短视频）
            )
            .setHandleAudioBecomingNoisy(true) // 拔耳机自动暂停
            .build()

        createChannel()
        session = MediaSession.Builder(this, player).build()
        NowPlaying.service = this

        player.addListener(object : Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
                if (applyingLyric) return // 自己写歌词引起的变化，别再刷一遍
                lastNotifiedLine = null
                pushNotification()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                pushNotification()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                pushNotification()
            }
        })

        handler.post(lyricTicker)
    }

    /* ------------------------------ 歌词写进媒体元数据 ------------------------------ */

    private fun syncLyricMetadata(line: String?) {
        val player = session?.player ?: return
        val index = player.currentMediaItemIndex
        if (index < 0) return
        val item = player.currentMediaItem ?: return
        val md = item.mediaMetadata

        val key = item.mediaId
        if (!realArtists.containsKey(key)) {
            realArtists[key] = md.artist?.toString().orEmpty()
        }
        val realArtist = realArtists[key].orEmpty()
        val wantedArtist = line?.takeIf { it.isNotBlank() } ?: realArtist
        val wantedAlbum = if (line != null && realArtist.isNotBlank()) realArtist else md.albumTitle?.toString()

        if (md.artist?.toString() == wantedArtist &&
            (md.albumTitle?.toString() ?: "") == (wantedAlbum ?: "")
        ) {
            return
        }

        val newMd = md.buildUpon()
            .setArtist(wantedArtist)
            .setAlbumTitle(wantedAlbum)
            .build()
        applyingLyric = true
        runCatching {
            player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(newMd).build())
        }
        applyingLyric = false
    }

    /* ------------------------------ 通知栏 ------------------------------ */

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "正在播放",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "播放控制与歌词"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    /** media3 每次需要更新通知时回调这里（含开始前台服务） */
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val n = buildNotification()
        if (startInForegroundRequired) startAsForeground(n) else postNotification(n)
    }

    fun onLyricsUpdated() {
        lastNotifiedLine = NowPlaying.lineAt(session?.player?.currentPosition ?: 0L)
        pushNotification()
    }

    /** 通知栏状态变化（播放/暂停/换歌）时立刻刷一次 */
    private fun pushNotification() {
        val s = session ?: return
        if (s.player.mediaItemCount == 0) return
        val n = buildNotification()
        if (inForeground) startAsForeground(n) else postNotification(n)
    }

    private fun startAsForeground(n: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, n, type)
        inForeground = true
        lastNotifyAt = System.currentTimeMillis()
    }

    private fun postNotification(n: Notification) {
        // 已经在前台就不要用 notify 抢同一个 id，直接走 startForeground 更新
        if (inForeground) {
            startAsForeground(n)
            return
        }
        if (System.currentTimeMillis() - lastNotifyAt < 250) return
        runCatching { NotificationManagerCompat.from(this).notify(NOTIF_ID, n) }
        lastNotifyAt = System.currentTimeMillis()
    }

    private fun buildNotification(): Notification {
        val player = session?.player
        val item = player?.currentMediaItem
        val metadata = item?.mediaMetadata
        val title = metadata?.title?.toString()?.ifBlank { null } ?: "简·音乐"
        // 元数据里的 artist 可能已经被歌词顶掉了，真歌手单独记着
        val artist = item?.mediaId?.let { realArtists[it] } ?: metadata?.artist?.toString().orEmpty()
        val playing = player != null && player.playWhenReady &&
            player.playbackState != Player.STATE_ENDED

        val lyric = NowPlaying.lineAt(player?.currentPosition ?: 0L)
        val text = when {
            artist.isNotBlank() -> artist
            player?.playbackState == Player.STATE_BUFFERING -> "正在缓冲…"
            else -> "简·音乐"
        }

        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(session?.sessionCompatToken)
                    .setShowActionsInCompactView(0, 1, 2),
            )
            .addAction(
                R.drawable.ic_prev,
                "上一首",
                actionPendingIntent(ACTION_PREV),
            )
            .addAction(
                if (playing) R.drawable.ic_pause else R.drawable.ic_play,
                if (playing) "暂停" else "播放",
                actionPendingIntent(ACTION_TOGGLE),
            )
            .addAction(
                R.drawable.ic_next,
                "下一首",
                actionPendingIntent(ACTION_NEXT),
            )

        // 歌词靠元数据驱动系统媒体卡；subText 留一份，部分 OEM 会用到
        if (lyric != null) builder.setSubText(lyric)

        return builder.build()
    }

    private fun actionPendingIntent(action: String): PendingIntent {
        val intent = Intent(this, MediaActionReceiver::class.java).apply {
            putExtra(MediaActionReceiver.EXTRA_ACTION, action)
        }
        return PendingIntent.getBroadcast(
            this,
            action.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /* ------------------------------ 通知里的按钮 ------------------------------ */

    fun previous() {
        val p = session?.player ?: return
        p.seekToPreviousMediaItem()
    }

    fun toggle() {
        val p = session?.player ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    fun next() {
        session?.player?.seekToNextMediaItem()
    }

    /* ------------------------------ 生命周期 ------------------------------ */

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 从最近任务里划掉时，没在播就彻底退出，在播就继续
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (NowPlaying.service === this) NowPlaying.service = null
        session?.let {
            it.player.release()
            it.release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "jian_music_playback"
        const val NOTIF_ID = 1001

        const val ACTION_PREV = "prev"
        const val ACTION_TOGGLE = "toggle"
        const val ACTION_NEXT = "next"
    }
}
