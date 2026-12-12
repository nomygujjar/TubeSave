package com.tubesave.downloader.data

import android.content.Context
import android.net.Uri
import com.tubesave.downloader.TubeSaveApp
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDL.UpdateChannel
import com.yausername.youtubedl_android.YoutubeDL.UpdateStatus
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class YouTubeDownloadRepository(private val context: Context) {

    private val app: TubeSaveApp
        get() = context.applicationContext as TubeSaveApp

    private val ytdlpCacheDir: File
        get() = File(context.cacheDir, "ytdlp_cache").apply { mkdirs() }

    private fun applyCommonJsAndCacheOptions(request: YoutubeDLRequest) {
        request.addOption("--cache-dir", ytdlpCacheDir.absolutePath)
        val qjsBinary = File(context.applicationInfo.nativeLibraryDir, "libqjs.so")
        if (qjsBinary.exists()) {
            request.addOption("--js-runtimes", "quickjs:${qjsBinary.absolutePath}")
        }
        request.addOption("--remote-components", "ejs:github")
    }

    suspend fun getYtDlpVersion(): String? = withContext(Dispatchers.IO) {
        runCatching {
            ensureEngineReady()
            YoutubeDL.getInstance().version(context)
        }.getOrNull()
    }

    suspend fun fetchVideoInfo(url: String): VideoMetadata = withContext(Dispatchers.IO) {
        ensureEngineReady()
        val platform = detectPlatform(url)
        val info = runWithYouTubeFallback(platform) { extraArgs ->
            val request = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                applyCommonJsAndCacheOptions(this)
                extraArgs.forEach { (k, v) ->
                    if (v != null) addOption(k, v) else addOption(k)
                }
            }
            YoutubeDL.getInstance().getInfo(request)
        }
        VideoMetadata(
            url = url,
            title = info.title?.takeIf { it.isNotBlank() } ?: "${platform.displayName} Video",
            uploader = info.uploader?.takeIf { it.isNotBlank() } ?: platform.displayName,
            durationSeconds = info.duration.toInt(),
            thumbnailUrl = info.thumbnail,
            platform = platform
        )
    }

    suspend fun downloadVideo(
        url: String,
        preset: DownloadPreset,
        processId: String,
        knownTitle: String?,
        onProgress: (progressPercent: Float, etaSeconds: Long, statusLine: String) -> Unit
    ): DownloadedFile = withContext(Dispatchers.IO) {
        ensureEngineReady()
        val platform = detectPlatform(url)

        val tempDir = File(context.cacheDir, "yt_temp/$processId").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }

        try {
            val strategies = if (platform == VideoPlatform.YOUTUBE) {
                YOUTUBE_DOWNLOAD_STRATEGIES
            } else {
                listOf(DownloadStrategy("Default", emptyList(), usePresetFormat = true))
            }

            var lastError: Exception? = null
            var succeeded = false

            for ((index, strategy) in strategies.withIndex()) {
                if (index > 0) {
                    tempDir.listFiles()?.forEach { it.deleteRecursively() }
                    if (index == 1) {
                        clearYouTubePlayerCache()
                    }
                    onProgress(-1f, -1L, "Retrying with ${strategy.label}...")
                }

                val request = buildDownloadRequest(
                    url = url,
                    preset = preset,
                    tempDir = tempDir,
                    extraArgs = strategy.extraArgs,
                    usePresetFormat = strategy.usePresetFormat,
                    overrideFormat = strategy.overrideFormat
                )
                try {
                    YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                        onProgress(progress, etaInSeconds, line.orEmpty())
                    }
                    succeeded = true
                    break
                } catch (error: Exception) {
                    lastError = error
                    val isRetryable = isYouTube403OrClientError(error)
                    if (!isRetryable || index == strategies.lastIndex) {
                        throw error
                    }
                }
            }

            if (!succeeded && lastError != null) {
                throw lastError
            }

            val downloadedFile = tempDir.listFiles()
                ?.filter { file ->
                    file.isFile &&
                        !file.name.endsWith(".part") &&
                        !file.name.endsWith(".ytdl") &&
                        !file.name.endsWith(".temp")
                }
                ?.maxByOrNull { it.length() }
                ?: throw IOException("Download finished, but no media file was produced.")

            onProgress(100f, 0L, "Saving to Downloads/TubeSave...")
            val saved = MediaStorageHelper.saveToDownloads(context, downloadedFile)

            DownloadedFile(
                id = saved.uri.toString(),
                title = knownTitle?.takeIf { it.isNotBlank() }
                    ?: saved.fileName.substringBeforeLast('.').replace('_', ' '),
                fileName = saved.fileName,
                presetLabel = preset.shortLabel,
                sizeBytes = saved.sizeBytes,
                contentUri = saved.uri,
                mimeType = saved.mimeType,
                savedLocation = saved.savedLocation
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun clearYouTubePlayerCache() {
        runCatching {
            val cache = ytdlpCacheDir
            cache.listFiles()
                ?.filter { it.name.contains("youtube", ignoreCase = true) }
                ?.forEach { it.deleteRecursively() }
        }
    }

    private fun buildDownloadRequest(
        url: String,
        preset: DownloadPreset,
        tempDir: File,
        extraArgs: List<Pair<String, String?>>,
        usePresetFormat: Boolean,
        overrideFormat: String? = null
    ): YoutubeDLRequest {
        val outputTemplate = File(tempDir, "%(title).80s.%(ext)s").absolutePath
        return YoutubeDLRequest(url).apply {
            addOption("--no-mtime")
            addOption("--no-playlist")
            addOption("--restrict-filenames")
            addOption("--retries", "3")
            addOption("--fragment-retries", "3")
            addOption("--extractor-retries", "3")
            applyCommonJsAndCacheOptions(this)
            addOption("-o", outputTemplate)

            if (preset == DownloadPreset.AUDIO_MP3) {
                addOption("-x")
                addOption("--audio-format", "mp3")
                addOption("--audio-quality", "0")
            } else if (!overrideFormat.isNullOrBlank()) {
                addOption("-f", overrideFormat)
                addOption("--merge-output-format", "mp4")
            } else if (usePresetFormat) {
                when (preset) {
                    DownloadPreset.BEST_VIDEO -> {
                        addOption(
                            "-f",
                            "bestvideo[ext=mp4]+bestaudio[ext=m4a]/bestvideo+bestaudio/best[ext=mp4]/best"
                        )
                    }
                    DownloadPreset.HD_1080P -> {
                        addOption(
                            "-f",
                            "bestvideo[height<=1080][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=1080]+bestaudio/best[height<=1080]/best"
                        )
                    }
                    DownloadPreset.HD_720P -> {
                        addOption(
                            "-f",
                            "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=720]+bestaudio/best[height<=720]/best"
                        )
                    }
                    DownloadPreset.SD_480P -> {
                        addOption(
                            "-f",
                            "bestvideo[height<=480][ext=mp4]+bestaudio[ext=m4a]/bestvideo[height<=480]+bestaudio/best[height<=480]/best"
                        )
                    }
                    DownloadPreset.AUDIO_MP3 -> Unit
                }
                addOption("--merge-output-format", "mp4")
            } else {
                addOption("--merge-output-format", "mp4")
            }

            extraArgs.forEach { (k, v) ->
                if (v != null) addOption(k, v) else addOption(k)
            }
        }
    }

    private inline fun <T> runWithYouTubeFallback(
        platform: VideoPlatform,
        block: (List<Pair<String, String?>>) -> T
    ): T {
        val strategies = if (platform == VideoPlatform.YOUTUBE) {
            YOUTUBE_DOWNLOAD_STRATEGIES
        } else {
            listOf(DownloadStrategy("Default", emptyList(), usePresetFormat = true))
        }
        var lastError: Exception? = null
        for ((index, strategy) in strategies.withIndex()) {
            try {
                return block(strategy.extraArgs)
            } catch (error: Exception) {
                lastError = error
                if (!isYouTube403OrClientError(error) || index == strategies.lastIndex) {
                    throw error
                }
            }
        }
        throw lastError ?: IOException("Unknown extraction error.")
    }

    private fun isYouTube403OrClientError(error: Throwable): Boolean {
        val msg = error.message.orEmpty()
        return msg.contains("403", ignoreCase = true) ||
            msg.contains("Forbidden", ignoreCase = true) ||
            msg.contains("Requested format is not available", ignoreCase = true) ||
            msg.contains("Signature extraction failed", ignoreCase = true) ||
            msg.contains("unable to download video data", ignoreCase = true) ||
            msg.contains("challenge", ignoreCase = true)
    }

    suspend fun saveSharedMedia(uri: Uri, mimeType: String?): DownloadedFile =
        withContext(Dispatchers.IO) {
            val saved = MediaStorageHelper.saveContentUriToDownloads(
                context = context,
                sourceUri = uri,
                preferredMimeType = mimeType
            )
            DownloadedFile(
                id = saved.uri.toString(),
                title = saved.fileName.substringBeforeLast('.').replace('_', ' '),
                fileName = saved.fileName,
                presetLabel = if (saved.mimeType.startsWith("image/")) "Saved Photo" else "Saved Video",
                sizeBytes = saved.sizeBytes,
                contentUri = saved.uri,
                mimeType = saved.mimeType,
                savedLocation = saved.savedLocation
            )
        }

    suspend fun loadSavedDownloads(): List<DownloadedFile> = withContext(Dispatchers.IO) {
        MediaStorageHelper.loadSavedDownloads(context)
    }

    suspend fun deleteDownload(file: DownloadedFile): Boolean = withContext(Dispatchers.IO) {
        MediaStorageHelper.deleteFromDownloads(context, file)
    }

    fun cancelDownload(processId: String) {
        runCatching {
            YoutubeDL.getInstance().destroyProcessById(processId)
        }
    }

    suspend fun updateExtractor(): UpdateStatus? = withContext(Dispatchers.IO) {
        ensureEngineReady()
        runCatching {
            YoutubeDL.getInstance().updateYoutubeDL(context, UpdateChannel.NIGHTLY)
        }.getOrElse {
            YoutubeDL.getInstance().updateYoutubeDL(context, UpdateChannel.STABLE)
        }
    }

    private suspend fun ensureEngineReady() {
        val initResult = app.awaitEngineReady()
        initResult.getOrElse { error ->
            throw IOException("Downloader engine failed to initialize: ${error.message}", error)
        }
    }

    private data class DownloadStrategy(
        val label: String,
        val extraArgs: List<Pair<String, String?>>,
        val usePresetFormat: Boolean,
        val overrideFormat: String? = null
    )

    companion object {
        private val YOUTUBE_DOWNLOAD_STRATEGIES = listOf(
            DownloadStrategy(
                label = "Default + QuickJS",
                extraArgs = emptyList(),
                usePresetFormat = true
            ),
            DownloadStrategy(
                label = "TV client",
                extraArgs = listOf(
                    "--extractor-args" to "youtube:player_client=tv",
                    "--force-ipv4" to null
                ),
                usePresetFormat = true
            ),
            DownloadStrategy(
                label = "Web Embedded client",
                extraArgs = listOf(
                    "--extractor-args" to "youtube:player_client=web_embedded",
                    "--force-ipv4" to null
                ),
                usePresetFormat = true
            ),
            DownloadStrategy(
                label = "Web HLS fallback",
                extraArgs = listOf(
                    "--extractor-args" to "youtube:player_client=web",
                    "--force-ipv4" to null
                ),
                usePresetFormat = false,
                overrideFormat = "best[protocol^=m3u8]/best[ext=mp4]/best"
            ),
            DownloadStrategy(
                label = "iOS / Android fallback",
                extraArgs = listOf(
                    "--extractor-args" to "youtube:player_client=ios,android",
                    "--force-ipv4" to null
                ),
                usePresetFormat = false,
                overrideFormat = "best[ext=mp4]/best"
            )
        )
    }
}
