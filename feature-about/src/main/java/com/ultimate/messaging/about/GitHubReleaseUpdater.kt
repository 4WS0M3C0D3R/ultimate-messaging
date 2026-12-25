package com.ultimate.messaging.about

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseCheckResult(
    val latestTag: String,
    val apkDownloadUrl: String?,
    val changelog: String
)

object GitHubReleaseUpdater {
    fun fetchLatestRelease(repoSlug: String): ReleaseCheckResult {
        val url = URL("https://api.github.com/repos/$repoSlug/releases/latest")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            connectTimeout = 8000
            readTimeout = 8000
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        val tag = json.optString("tag_name", "")
        val notes = json.optString("body", "")
        val assets = json.optJSONArray("assets")
        var apkUrl: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name", "")
                if (name.endsWith(".apk")) {
                    apkUrl = asset.optString("browser_download_url", null)
                    break
                }
            }
        }
        return ReleaseCheckResult(latestTag = tag, apkDownloadUrl = apkUrl, changelog = notes)
    }
}
