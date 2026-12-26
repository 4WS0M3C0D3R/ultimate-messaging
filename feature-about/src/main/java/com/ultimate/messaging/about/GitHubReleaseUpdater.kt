package com.ultimate.messaging.about

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseCheckResult(
    val latestTag: String,
    val apkDownloadUrl: String?,
    val apkAssetName: String?,
    val changelog: String
)

object GitHubReleaseUpdater {
    fun fetchLatestRelease(repoSlug: String, bearerToken: String? = null): ReleaseCheckResult {
        val url = URL("https://api.github.com/repos/$repoSlug/releases/latest")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            if (!bearerToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            connectTimeout = 8000
            readTimeout = 8000
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(body)
        val tag = json.optString("tag_name", "")
        val notes = json.optString("body", "")
        val assets = json.optJSONArray("assets")

        var preferredUrl: String? = null
        var preferredName: String? = null
        var fallbackUrl: String? = null
        var fallbackName: String? = null

        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name", "")
                if (!name.endsWith(".apk", ignoreCase = true)) continue

                // Prefer the GitHub API asset URL when using a bearer token (private repos),
                // otherwise fall back to browser_download_url.
                val apiUrl = asset.optString("url", "")
                val browserUrl = asset.optString("browser_download_url", "")
                val candidateUrl = if (!bearerToken.isNullOrBlank() && apiUrl.isNotBlank()) {
                    apiUrl
                } else {
                    browserUrl.ifBlank { apiUrl }
                }

                if (candidateUrl.isBlank()) continue

                if (name.startsWith("Ultimate_Messaging_v", ignoreCase = true)) {
                    preferredUrl = candidateUrl
                    preferredName = name
                    break
                } else if (fallbackUrl == null) {
                    fallbackUrl = candidateUrl
                    fallbackName = name
                }
            }
        }

        return ReleaseCheckResult(
            latestTag = tag,
            apkDownloadUrl = preferredUrl ?: fallbackUrl,
            apkAssetName = preferredName ?: fallbackName,
            changelog = notes
        )
    }
}
