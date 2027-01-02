package com.stockbitidx.analyzer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val downloadUrl: String,
    val changelog: List<String>
)

object UpdateChecker {
    private const val RELEASES_API_URL =
        "https://api.github.com/repos/gorengkentang2026-cmyk/artha-/releases/latest"
    private const val VERSION_JSON_URL =
        "https://raw.githubusercontent.com/gorengkentang2026-cmyk/artha-/main/version.json"

    suspend fun checkForUpdate(currentVersionCode: Long): UpdateInfo? = withContext(Dispatchers.IO) {
        // 1. Cek langsung dari GitHub Releases API (otomatis terupdate setiap build APK di GitHub)
        val releaseUpdate = checkFromGitHubRelease(currentVersionCode)
        if (releaseUpdate != null) return@withContext releaseUpdate

        // 2. Fallback cek dari version.json
        checkFromVersionJson(currentVersionCode)
    }

    private fun checkFromGitHubRelease(currentVersionCode: Long): UpdateInfo? {
        return try {
            val conn = (URL(RELEASES_API_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                useCaches = false
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Artha-Android-App")
            }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)

            val tagName = json.optString("tag_name", "").removePrefix("v") // e.g. "1.0.12"
            val latestCode = tagName.substringAfterLast(".").toLongOrNull() ?: return null
            if (latestCode <= currentVersionCode) return null

            var apkUrl = json.optString(
                "html_url",
                "https://github.com/gorengkentang2026-cmyk/artha-/releases/latest"
            )
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val dl = asset.optString("browser_download_url", "")
                    if (dl.endsWith(".apk")) {
                        apkUrl = dl
                        break
                    }
                }
            }

            val releaseBody = json.optString("body", "")
                .lines()
                .map { it.trim().removePrefix("- ").removePrefix("* ") }
                .filter { it.isNotBlank() && !it.startsWith("**Full Changelog**") }
                .take(6)
                .ifEmpty { listOf("Pembaruan versi terbaru Artha v$tagName dari GitHub") }

            UpdateInfo(latestCode, tagName, apkUrl, releaseBody)
        } catch (_: Exception) {
            null
        }
    }

    private fun checkFromVersionJson(currentVersionCode: Long): UpdateInfo? {
        return try {
            val conn = (URL(VERSION_JSON_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)

            val latestCode = json.optLong("latestVersionCode", 0L)
            if (latestCode <= currentVersionCode) return null

            val latestName = json.optString("latestVersionName", "1.0.$latestCode")
            val downloadUrl = json.optString(
                "downloadUrl",
                "https://github.com/gorengkentang2026-cmyk/artha-/releases/latest"
            )
            val arr = json.optJSONArray("changelog")
            val notes = mutableListOf<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    notes.add(arr.optString(i))
                }
            }
            UpdateInfo(latestCode, latestName, downloadUrl, notes)
        } catch (_: Exception) {
            null
        }
    }
}
