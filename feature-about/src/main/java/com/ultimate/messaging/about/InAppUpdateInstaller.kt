package com.ultimate.messaging.about

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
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

    private fun tempPartFile(apkFile: File): File =
        File(apkFile.parentFile, "${apkFile.name}.part")

    suspend fun downloadAndInstallReleaseApk(
        context: Context,
        assetDownloadUrl: String,
        releaseTag: String = "release",
        assetName: String = "ultimate-messaging-update.apk",
        bearerToken: String? = null,
        launchInstaller: Boolean = true,
        respectPolicy: Boolean = false,
        onStatusMessage: (message: String) -> Unit = {},
        onProgress: (percent: Double, speedBytesPerSec: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val apkFile = cacheFileForRelease(context, releaseTag, assetName)
            val partFile = tempPartFile(apkFile)
            val policy = AutoUpdatePrefs.getNetworkPolicy(context)

            val maxAttempts = 8
            var attempt = 0
            var completed = false

            var windowBytes = 0L
            var windowStartNs = System.nanoTime()
            var lastSpeedBps = 0L

            while (!completed && attempt < maxAttempts) {
                attempt++
                ensureActive()

                if (respectPolicy && !UpdateNotifier.isNetworkAllowed(context, policy)) {
                    withContext(Dispatchers.Main) {
                        onStatusMessage("Paused — waiting for ${policy.label}")
                    }
                    delay(2_000L * attempt.coerceAtMost(5))
                    continue
                }

                val existingBytes = if (partFile.exists()) partFile.length() else 0L
                val conn = (URL(assetDownloadUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/octet-stream")
                    if (!bearerToken.isNullOrBlank()) {
                        setRequestProperty("Authorization", "Bearer $bearerToken")
                    }
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                    }
                    connectTimeout = 20_000
                    readTimeout = 30_000
                }

                try {
                    conn.connect()
                    val code = conn.responseCode
                    if (code == 416) {
                        partFile.delete()
                        continue
                    }
                    if (code !in 200..299) {
                        error("HTTP $code from release server")
                    }

                    val append = (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L)
                    val baseOffset = if (append) existingBytes else 0L
                    val remaining = conn.contentLengthLong
                    val totalExpected = if (remaining > 0L) baseOffset + remaining else -1L

                    var readSoFar = baseOffset
                    conn.inputStream.use { input ->
                        FileOutputStream(partFile, append).use { output ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                ensureActive()
                                if (respectPolicy && !UpdateNotifier.isNetworkAllowed(context, policy)) {
                                    throw IOException("Network switched outside policy (${policy.label})")
                                }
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
                                    val pct = if (totalExpected > 0L) {
                                        ((readSoFar * 100.0) / totalExpected).coerceIn(0.0, 99.99)
                                    } else {
                                        0.0
                                    }
                                    withContext(Dispatchers.Main) { onProgress(pct, lastSpeedBps) }
                                }
                            }
                            output.flush()
                        }
                    }

                    if (totalExpected > 0L && partFile.length() < totalExpected) {
                        throw IOException("Incomplete transfer: ${partFile.length()}/$totalExpected")
                    }

                    if (apkFile.exists()) apkFile.delete()
                    if (!partFile.renameTo(apkFile)) {
                        partFile.copyTo(apkFile, overwrite = true)
                        partFile.delete()
                    }
                    completed = true
                    withContext(Dispatchers.Main) { onProgress(100.0, lastSpeedBps) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    if (attempt >= maxAttempts) throw e
                    val backoffMs = 1_000L * (1 shl (attempt - 1).coerceAtMost(4))
                    val pct = if (totalExpectedKnownOrFallback(partFile)) 1.0 else 0.0
                    withContext(Dispatchers.Main) {
                        onStatusMessage("Network changed — resuming (${e.message ?: "retrying"})...")
                        onProgress(pct, 0L)
                    }
                    delay(backoffMs)
                } finally {
                    conn.disconnect()
                }
            }

            check(completed && apkFile.exists() && apkFile.length() > 0L) {
                "Download did not complete after $maxAttempts attempts"
            }

            if (launchInstaller) {
                withContext(Dispatchers.Main) { installApk(context, apkFile) }
            }
            apkFile
        }
    }

    private fun totalExpectedKnownOrFallback(partFile: File): Boolean =
        partFile.exists() && partFile.length() > 0L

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

    /**
     * Deletes stale APKs and leftover .part files from cacheDir/updates.
     * Pass [keepFile] when a download is actively ready to install.
     * Pass [installedVersionName] on app startup/resume to delete an APK that is already installed.
     */
    fun pruneUpdateCache(
        context: Context,
        keepFile: File? = null,
        installedVersionName: String? = null,
        deletePartFiles: Boolean = true
    ): Int {
        val updatesDir = File(context.cacheDir, "updates")
        if (!updatesDir.exists()) return 0

        val cleanInstalled = installedVersionName?.removePrefix("v")?.trim().orEmpty()
        var deletedCount = 0

        updatesDir.listFiles()?.forEach { file ->
            if (!file.isFile) return@forEach
            val isKeep = keepFile != null && file.absolutePath == keepFile.absolutePath
            val isPart = file.name.endsWith(".part", ignoreCase = true)
            val isApk = file.name.endsWith(".apk", ignoreCase = true)

            val matchesInstalled = cleanInstalled.isNotEmpty() && isApk && (
                file.name.startsWith("v${cleanInstalled}_", ignoreCase = true) ||
                    file.name.startsWith("${cleanInstalled}_", ignoreCase = true)
                )

            val shouldDelete = when {
                isPart -> deletePartFiles
                isKeep -> false
                matchesInstalled -> true
                keepFile != null && isApk -> true
                else -> false
            }

            if (shouldDelete && file.delete()) {
                deletedCount++
            }
        }
        return deletedCount
    }

    fun getUpdateCacheSizeBytes(context: Context): Long {
        val updatesDir = File(context.cacheDir, "updates")
        if (!updatesDir.exists()) return 0L
        return updatesDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    fun clearAllUpdateCache(context: Context): Int {
        val updatesDir = File(context.cacheDir, "updates")
        if (!updatesDir.exists()) return 0
        var deleted = 0
        updatesDir.listFiles()?.forEach { f ->
            if (f.isFile && f.delete()) deleted++
        }
        return deleted
    }
}