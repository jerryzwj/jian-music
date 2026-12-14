package com.jerryzwj.jianmusic

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 客户端内下载 + 拉起系统安装器，不跳浏览器 */
object Updater {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun apkFile(context: Context): File =
        File(File(context.cacheDir, "update").apply { mkdirs() }, "jian-music-new.apk")

    /** 逐个镜像试，任意一个成功就返回文件；边下边回调进度 */
    fun download(
        context: Context,
        urls: List<String>,
        size: Long,
        md5: String,
        onProgress: (received: Long, total: Long) -> Unit,
    ): File {
        var lastError: Exception? = null
        for (url in urls) {
            // 同一条镜像给两次机会：网络抖一下就换源太浪费，先退 1 秒再试一次
            for (attempt in 0 until 2) {
                val out = apkFile(context)
                try {
                    out.delete()
                    downloadOne(url, out, onProgress)
                    verify(out, size, md5)
                    return out
                } catch (e: Exception) {
                    lastError = e
                    runCatching { out.delete() }
                    if (attempt == 0) {
                        try {
                            Thread.sleep(1000)
                        } catch (ignored: InterruptedException) {
                        }
                    }
                }
            }
        }
        throw lastError ?: IOException("下载失败")
    }

    private fun downloadOne(url: String, out: File, onProgress: (Long, Long) -> Unit) {
        // 带上时间戳，绕开 GitHub / 镜像 CDN 对旧 APK 的边缘缓存
        val bust = url + if (url.contains('?')) "&t=" else "?t="
        val request = Request.Builder()
            .url(bust + System.currentTimeMillis())
            .header("User-Agent", MusicApi.UA)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body ?: throw IOException("没有响应内容")
            val total = if (body.contentLength() > 0) body.contentLength() else 0L
            var received = 0L
            body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        received += read
                        onProgress(received, total)
                    }
                }
            }
        }
    }

    private fun verify(file: File, size: Long, md5: String) {
        if (!file.exists() || file.length() < 1024) throw IOException("下载的文件不完整")
        if (size > 0 && file.length() != size) throw IOException("文件大小不一致：${file.length()} / $size")
        if (md5.isNotEmpty() && !md5Of(file).equals(md5, ignoreCase = true)) {
            throw IOException("md5 校验不通过")
        }
    }

    private fun md5Of(file: File): String {
        val digest = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Android 8 起安装 APK 需要「安装未知来源应用」授权 */
    fun canInstall(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    fun openInstallSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intents = listOf(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)),
            Intent(Settings.ACTION_SECURITY_SETTINGS),
        )
        for (intent in intents) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (ignored: Exception) {
            }
        }
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun openUrl(context: Context, url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (ignored: Exception) {
        }
    }
}