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
 * 自定义数据源：ExoPlayer 拿到的 uri 形如 music://track?platform=netease&id=123&title=...，
 * 打开时先在服务端把任务准备好（轮询到 completed），再换成最新 audio_url 交给 HTTP 数据源。
 *
 * 下载过的音轨是本地 file://，直接走文件数据源。
 */
class MusicDataSourceFactory(private val api: MusicApi) : DataSource.Factory {
    override fun createDataSource(): DataSource = MusicDataSource(api)
}

private class MusicDataSource(private val api: MusicApi) : DataSource {

    private var upstream: HttpDataSource? = null
    private var local: FileDataSource? = null
    private var dataSpec: DataSpec? = null
    private var transferListener: TransferListener? = null

    override fun addTransferListener(transferListener: TransferListener) {
        this.transferListener = transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec

        // 下载过的音轨直接播本地文件，断网也能听
        if (dataSpec.uri.scheme == "file") {
            val source = FileDataSource()
            transferListener?.let { source.addTransferListener(it) }
            local = source
            return source.open(dataSpec)
        }

        val uri = dataSpec.uri
        val platform = uri.getQueryParameter("platform") ?: throw IOException("缺少 platform")
        val id = uri.getQueryParameter("id") ?: throw IOException("缺少歌曲 id")
        val title = uri.getQueryParameter("title").orEmpty()
        val artist = uri.getQueryParameter("artist").orEmpty()
        val cover = uri.getQueryParameter("cover").orEmpty()
        val duration = uri.getQueryParameter("duration")?.toIntOrNull() ?: 0
        val track = Track(platform, id, title, artist, cover, duration)

        // 阻塞等待服务端任务完成，拿到最新音频地址
        val prepared = api.resolve(track)

        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(mapOf("User-Agent" to MusicApi.UA))
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)
            .setTransferListener(transferListener)
            .createDataSource()

        upstream = http
        return http.open(dataSpec.buildUpon().setUri(Uri.parse(prepared.audioUrl)).build())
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
