package com.jerryzwj.jianmusic

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * 后台播放服务：ExoPlayer + MediaSession，
 * 通知栏、锁屏、蓝牙耳机上的媒体键都由 media3 自动接管。
 */
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null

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

        session = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 从最近任务里划掉时，没在播就彻底退出，在播就继续
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        session?.let {
            it.player.release()
            it.release()
        }
        session = null
        super.onDestroy()
    }
}
