package com.ultimate.messaging.about

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseAssetOption(
    val tagName: String,
    val releaseName: String,
    val apkDownloadUrl: String,
    val apkAssetName: String,
    val isPrerelease: Boolean,
    val isDraft: Boolean,
    val changelog: String
)

data class ReleaseCheckResult(
    val latestTag: String,
    val apkDownloadUrl: String?,
    val apkAssetName: String?,
    val changelog: String,
    val releases: List<ReleaseAssetOption> = emptyList()
)

object GitHubReleaseUpdater {
    private fun semverTuple(tag: String): Triple<Int, Int, Int> {
        val clean = tag.trim().removePrefix("v").removePrefix("V").substringBefore("-")
        val parts = clean.split(".")
        return Triple(
            parts.getOrNull(0)?.toIntOrNull() ?: 0,
            parts.getOrNull(1)?.toIntOrNull() ?: 0,
            parts.getOrNull(2)?.toIntOrNull() ?: 0
        )
    }

    fun compareSemverDesc(a: String, b: String): Int {
        val ta = semverTuple(a)
        val tb = semverTuple(b)
        if (ta.first != tb.first) return tb.first.compareTo(ta.first)
        if (ta.second != tb.second) return tb.second.compareTo(ta.second)
        if (ta.third != tb.third) return tb.third.compareTo(ta.third)
        return b.compareTo(a)
    }

    private fun parseReleaseOption(json: JSONObject, bearerToken: String?): ReleaseAssetOption? {
        val isDraft = json.optBoolean("draft", false)
        val tag = json.optString("tag_name", "").trim()
        if (tag.isEmpty()) return null

        val notes = json.optString("body", "")
        val nameTitle = json.optString("name", tag).ifBlank { tag }
        val isPrerelease = json.optBoolean("prerelease", false)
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

        val chosenUrl = preferredUrl ?: fallbackUrl ?: return null
        val chosenName = preferredName ?: fallbackName ?: "$tag.apk"
        return ReleaseAssetOption(
            tagName = tag,
            releaseName = nameTitle,
            apkDownloadUrl = chosenUrl,
            apkAssetName = chosenName,
            isPrerelease = isPrerelease,
            isDraft = isDraft,
            changelog = notes
        )
    }

    fun fetchAllReleases(
        repoSlug: String,
        bearerToken: String? = null,
        includeDrafts: Boolean = false
    ): List<ReleaseAssetOption> {
        val url = URL("https://api.github.com/repos/$repoSlug/releases?per_page=30")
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
        val arr = JSONArray(body)
        val out = mutableListOf<ReleaseAssetOption>()
        for (i in 0 until arr.length()) {
            val opt = parseReleaseOption(arr.getJSONObject(i), bearerToken) ?: continue
            if (!includeDrafts && opt.isDraft) continue
            out.add(opt)
        }
        return out.sortedWith { a, b -> compareSemverDesc(a.tagName, b.tagName) }
    }

    fun fetchLatestRelease(repoSlug: String, bearerToken: String? = null): ReleaseCheckResult {
        val releases = fetchAllReleases(repoSlug, bearerToken, includeDrafts = false)
        val top = releases.firstOrNull()
        return ReleaseCheckResult(
            latestTag = top?.tagName.orEmpty(),
            apkDownloadUrl = top?.apkDownloadUrl,
            apkAssetName = top?.apkAssetName,
            changelog = top?.changelog.orEmpty(),
            releases = releases
        )
    }
}