package com.jerryzwj.jianmusic

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory

/** 应用入口：默认图片加载器，无需额外防盗链头。 */
class JianMusicApp : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .crossfade(180)
        .build()
}
