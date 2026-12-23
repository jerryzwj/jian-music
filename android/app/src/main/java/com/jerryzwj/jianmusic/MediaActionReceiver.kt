package com.jerryzwj.jianmusic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 通知栏三个按钮（上一首 / 播放暂停 / 下一首）落到后台服务上 */
class MediaActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val service = NowPlaying.service ?: return
        when (intent.getStringExtra(EXTRA_ACTION)) {
            PlaybackService.ACTION_PREV -> service.previous()
            PlaybackService.ACTION_NEXT -> service.next()
            PlaybackService.ACTION_TOGGLE -> service.toggle()
        }
    }

    companion object {
        const val EXTRA_ACTION = "media_action"
    }
}
