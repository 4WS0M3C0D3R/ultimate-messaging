package com.ultimate.messaging.about

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object InAppUpdateInstaller {
    private fun cacheFileForRelease(context: Context, releaseTag: String, assetName: String): File {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeTag = releaseTag.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val safeName = assetName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
        return File(updatesDir, "${safeTag}_${safeName}")
    }

    suspend fun downloadAndInstallReleaseApk(
        context: Context,
        assetDownloadUrl: String,
        releaseTag: String = "release",
        assetName: String = "ultimate-messaging-update.apk",
        bearerToken: String? = null,
        launchInstaller: Boolean = true,
        onProgress: (percent: Int, speedBytesPerSec: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val apkFile = cacheFileForRelease(context, releaseTag, assetName)

            val conn = (URL(assetDownloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("Accept", "application/octet-stream")
                if (!bearerToken.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $bearerToken")
                }
                connectTimeout = 20_000
                readTimeout = 30_000
            }

            conn.inputStream.use { input ->
                val total = conn.contentLengthLong.takeIf { it > 0L } ?: -1L
                var readSoFar = 0L
                var windowBytes = 0L
                var windowStartNs = System.nanoTime()
                var lastSpeedBps = 0L

                FileOutputStream(apkFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        readSoFar += n
                        windowBytes += n

                        val nowNs = System.nanoTime()
                        val elapsedNs = nowNs - windowStartNs
                        if (elapsedNs >= 250_000_000L) {
                            lastSpeedBps = (windowBytes * 1_000_000_000L) / elapsedNs
                            windowBytes = 0L
                            windowStartNs = nowNs
                            if (total > 0L) {
                                val pct = ((readSoFar * 100L) / total).toInt().coerceIn(0, 100)
                                withContext(Dispatchers.Main) { onProgress(pct, lastSpeedBps) }
                            }
                        }
                    }
                    output.flush()
                    if (total > 0L) {
                        withContext(Dispatchers.Main) { onProgress(100, lastSpeedBps) }
                    }
                }
            }

            if (launchInstaller) {
                withContext(Dispatchers.Main) { installApk(context, apkFile) }
            }
            apkFile
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(settingsIntent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    fun uninstallApp(context: Context) {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${context.packageName}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}