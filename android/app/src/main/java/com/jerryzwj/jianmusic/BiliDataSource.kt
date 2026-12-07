package com.jerryzwj.jianmusic

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/**
 * 自定义数据源：ExoPlayer 拿到的 uri 形如 bili://audio?bvid=BVxxx&cid=123，
 * 打开时现场换成 B 站的音频直链，并补上 Referer / UA（这是能播的关键）。
 *
 * 直链会过期，收到 403 就强制重新解析一次再重试。
 */
class BiliDataSourceFactory(private val api: BiliApi) : DataSource.Factory {
    override fun createDataSource(): DataSource = BiliDataSource(api)
}

private class BiliDataSource(private val api: BiliApi) : DataSource {

    private var upstream: HttpDataSource? = null
    private var local: FileDataSource? = null
    private var dataSpec: DataSpec? = null
    private var transferListener: TransferListener? = null

    override fun addTransferListener(transferListener: TransferListener) {
        this.transferListener = transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec

        // 下载过的音轨是本地 file://，交给文件数据源读，别走 B 站那套
        if (dataSpec.uri.scheme == "file") {
            val source = FileDataSource()
            transferListener?.let { source.addTransferListener(it) }
            local = source
            return source.open(dataSpec)
        }

        val bvid = dataSpec.uri.getQueryParameter("bvid") ?: throw IOException("缺少 bvid")
        val cid = dataSpec.uri.getQueryParameter("cid")?.toLongOrNull() ?: 0L
        return openWith(bvid, cid, dataSpec, false)
    }

    private fun openWith(bvid: String, cid: Long, spec: DataSpec, refresh: Boolean): Long {
        upstream?.close()

        val urls = api.audioUrls(bvid, cid, refresh).map {
            // playurl 偶尔给 http 直链，targetSdk 34 默认禁明文，统一提到 https
            if (it.startsWith("http://")) "https://" + it.removePrefix("http://") else it
        }

        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(
                mapOf(
                    "Referer" to BiliApi.REFERER,
                    "User-Agent" to BiliApi.UA,
                    "Origin" to "https://www.bilibili.com",
                ),
            )
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setTransferListener(transferListener)
            .createDataSource()

        upstream = http

        // baseUrl 所在节点可能对当前 IP 直接 403，按 backupUrl 顺序继续试
        var lastError: IOException? = null
        for ((index, url) in urls.withIndex()) {
            try {
                android.util.Log.d("BiliDS", "open #$index refresh=$refresh host=${Uri.parse(url).host}")
                return http.open(spec.buildUpon().setUri(Uri.parse(url)).build())
            } catch (e: IOException) {
                lastError = e
                android.util.Log.w("BiliDS", "candidate #$index -> ${e.message}")
                runCatching { http.close() }
            }
        }

        // 全部候选都失败：直链可能整批过期，强制重新解析一次再试
        if (!refresh) return openWith(bvid, cid, spec, true)
        throw lastError ?: IOException("音频地址都不可用")
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        local?.let { return it.read(buffer, offset, length) }
        return upstream?.read(buffer, offset, length) ?: throw IOException("数据源尚未打开")
    }

    override fun getUri(): Uri? = dataSpec?.uri

    override fun close() {
        try {
            local?.close()
            upstream?.close()
        } finally {
            local = null
            upstream = null
            dataSpec = null
        }
    }
}