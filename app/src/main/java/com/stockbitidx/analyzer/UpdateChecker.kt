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
    private const val VERSION_JSON_URL =
        "https://raw.githubusercontent.com/gorengkentang2026-cmyk/artha-/main/version.json"

    suspend fun checkForUpdate(currentVersionCode: Long): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(VERSION_JSON_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (conn.responseCode != 200) return@withContext null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)

            val latestCode = json.optLong("latestVersionCode", 0L)
            if (latestCode <= currentVersionCode) return@withContext null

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
