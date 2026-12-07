package com.jerryzwj.jianmusic

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import okhttp3.OkHttpClient

/**
 * B 站图片 CDN 有防盗链，Coil 默认不带 Referer 会拿到空白方块，
 * 这里把图片请求的 OkHttpClient 换掉，统一补 Referer / User-Agent。
 */
class JianMusicApp : Application(), ImageLoaderFactory {

    private val imageClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("Referer", "https://www.bilibili.com/")
                    .header("User-Agent", BiliApi.UA)
                    .build()
                chain.proceed(request)
            }
            .build()
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .callFactory(imageClient)
        .crossfade(180)
        .build()
}