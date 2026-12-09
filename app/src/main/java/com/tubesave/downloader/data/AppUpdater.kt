package com.tubesave.downloader.data

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val latestVersion: String,
    val tagName: String,
    val releaseNotes: String,
    val downloadUrl: String,
    val assetName: String,
    val sizeBytes: Long
)

object AppUpdater {

    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/nomygujjar/TubeSave/releases/latest"
    private const val USER_AGENT = "TubeSave-Android"

    suspend fun checkForUpdate(currentVersion: String): AppUpdateInfo? = withContext(Dispatchers.IO) {
        val connection = openConnection(LATEST_RELEASE_API) {
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                throw IOException("GitHub returned HTTP $statusCode while checking updates.")
            }

            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tagName = json.optString("tag_name").trim()
            val latestVersion = tagName.removePrefix("v").removePrefix("V").trim()
            if (latestVersion.isEmpty() || !isNewerVersion(latestVersion, currentVersion)) {
                return@withContext null
            }

            val assets = json.optJSONArray("assets")
                ?: throw IOException("Latest release has no downloadable APK files.")

            val assetList = buildList {
                for (i in 0 until assets.length()) {
                    val obj = assets.optJSONObject(i) ?: continue
                    val name = obj.optString("name")
                    val url = obj.optString("browser_download_url")
                    val size = obj.optLong("size", 0L)
                    if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                        add(Triple(name, url, size))
                    }
                }
            }

            val chosen = selectBestApkAsset(assetList)
                ?: throw IOException("No compatible APK found in release $tagName.")

            AppUpdateInfo(
                latestVersion = latestVersion,
                tagName = tagName,
                releaseNotes = json.optString("body").trim(),
                downloadUrl = chosen.second,
                assetName = chosen.first,
                sizeBytes = chosen.third
            )
        } finally {
            connection.disconnect()
        }
    }

    suspend fun downloadUpdateApk(
        context: Context,
        update: AppUpdateInfo,
        onProgress: (Float) -> Unit
    ): Uri = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply {
            if (exists()) listFiles()?.forEach { it.delete() }
            mkdirs()
        }
        val targetFile = File(updatesDir, "TubeSave-${update.latestVersion}.apk")

        val connection = openConnection(update.downloadUrl) {
            setRequestProperty("Accept", "application/octet-stream")
        }
        try {
            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                throw IOException("Download failed with HTTP $statusCode.")
            }

            val totalBytes = connection.contentLengthLong.takeIf { it > 0L } ?: update.sizeBytes
            var downloadedBytes = 0L
            var lastReported = -1f

            connection.inputStream.use { input ->
                targetFile.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read
                        if (totalBytes > 0L) {
                            val fraction = (downloadedBytes.toFloat() / totalBytes.toFloat())
                                .coerceIn(0f, 1f)
                            if (fraction - lastReported >= 0.01f || fraction >= 1f) {
                                lastReported = fraction
                                onProgress(fraction)
                            }
                        }
                    }
                }
            }
        } catch (error: Exception) {
            targetFile.delete()
            throw error
        } finally {
            connection.disconnect()
        }

        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            targetFile
        )
    }

    private fun openConnection(
        initialUrl: String,
        configure: HttpURLConnection.() -> Unit = {}
    ): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(5) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", USER_AGENT)
                configure()
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect without Location header.")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IOException("Too many redirects while contacting GitHub.")
    }

    private fun selectBestApkAsset(
        assets: List<Triple<String, String, Long>>
    ): Triple<String, String, Long>? {
        for (abi in Build.SUPPORTED_ABIS) {
            val match = assets.firstOrNull { (name, _, _) ->
                name.contains(abi, ignoreCase = true)
            }
            if (match != null) return match
        }
        return assets.firstOrNull { (name, _, _) ->
            name.contains("universal", ignoreCase = true)
        } ?: assets.firstOrNull()
    }

    internal fun isNewerVersion(candidate: String, current: String): Boolean {
        val candidateParts = parseVersionParts(candidate)
        val currentParts = parseVersionParts(current)
        val maxLen = maxOf(candidateParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val c = candidateParts.getOrElse(i) { 0 }
            val cur = currentParts.getOrElse(i) { 0 }
            if (c != cur) return c > cur
        }
        return false
    }

    private fun parseVersionParts(version: String): List<Int> {
        return version
            .substringBefore('-')
            .split('.')
            .map { part -> part.filter { it.isDigit() }.toIntOrNull() ?: 0 }
    }
}
