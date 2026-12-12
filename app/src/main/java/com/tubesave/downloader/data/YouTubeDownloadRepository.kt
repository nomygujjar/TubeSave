package com.tubesave.downloader.data

import android.content.Context
import android.net.Uri
import android.os.Build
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

    @Volatile
    private var autoUpdatedExtractorThisSession: Boolean = false

    private val ytdlpCacheDir: File
        get() = File(context.cacheDir, "ytdlp_cache").apply { mkdirs() }

    private fun applyCommonOptions(request: YoutubeDLRequest, isYouTube: Boolean) {
        request.addOption("--cache-dir", ytdlpCacheDir.absolutePath)
        request.addOption("--remote-components", "ejs:github")
        if (isYouTube) {
            request.addOption("--force-ipv4")
        }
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
        val isYouTube = platform == VideoPlatform.YOUTUBE
        val info = runWithYouTubeFallback(platform) { extraArgs ->
            val request = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                applyCommonOptions(this, isYouTube)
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
        val isYouTube = platform == VideoPlatform.YOUTUBE

        val tempDir = File(context.cacheDir, "yt_temp/$processId").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }

        val diagnosticLogs = mutableListOf<String>()
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        val qjsExists = File(context.applicationInfo.nativeLibraryDir, "libqjs.so").exists()
        val initialVersion = runCatching { YoutubeDL.getInstance().version(context) }.getOrNull()
        diagnosticLogs += "Device: ${Build.MODEL} (API ${Build.VERSION.SDK_INT}, ABI=$abi, qjs=$qjsExists)"
        diagnosticLogs += "yt-dlp version: ${initialVersion ?: "unknown"}"

        try {
            val strategies = if (isYouTube) {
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
                        if (isYouTube && !autoUpdatedExtractorThisSession) {
                            autoUpdatedExtractorThisSession = true
                            onProgress(-1f, -1L, "Updating yt-dlp engine before retrying...")
                            val updateResult = runCatching { updateExtractor() }
                            val updatedVer = runCatching { YoutubeDL.getInstance().version(context) }.getOrNull()
                            diagnosticLogs += "Auto-update yt-dlp: ${updateResult.getOrNull() ?: updateResult.exceptionOrNull()?.message} (now=$updatedVer)"
                        }
                    }
                    onProgress(-1f, -1L, "Retrying with ${strategy.label}...")
                }

                diagnosticLogs += "--- Attempt ${index + 1}: ${strategy.label} ---"
                val request = buildDownloadRequest(
                    url = url,
                    preset = preset,
                    tempDir = tempDir,
                    isYouTube = isYouTube,
                    extraArgs = strategy.extraArgs,
                    usePresetFormat = strategy.usePresetFormat,
                    overrideFormat = strategy.overrideFormat
                )
                try {
                    YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                        if (!line.isNullOrBlank() &&
                            (line.contains("WARNING", ignoreCase = true) ||
                                line.contains("ERROR", ignoreCase = true) ||
                                line.contains("[youtube]", ignoreCase = true))
                        ) {
                            if (diagnosticLogs.size < 60) {
                                diagnosticLogs += line.trim()
                            }
                        }
                        onProgress(progress, etaInSeconds, line.orEmpty())
                    }
                    succeeded = true
                    break
                } catch (error: Exception) {
                    lastError = error
                    error.message?.lineSequence()
                        ?.map { it.trim() }
                        ?.filter { it.isNotBlank() }
                        ?.take(6)
                        ?.forEach { diagnosticLogs += it }
                    val isRetryable = isYouTube403OrClientError(error)
                    if (!isRetryable || index == strategies.lastIndex) {
                        throw DetailedDownloadException(
                            summary = extractPrimaryErrorLine(error),
                            details = diagnosticLogs.joinToString("\n"),
                            cause = error
                        )
                    }
                }
            }

            if (!succeeded && lastError != null) {
                throw DetailedDownloadException(
                    summary = extractPrimaryErrorLine(lastError),
                    details = diagnosticLogs.joinToString("\n"),
                    cause = lastError
                )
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

    private fun extractPrimaryErrorLine(error: Throwable): String {
        val lines = error.message
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.toList()
            .orEmpty()
        return lines.firstOrNull { it.startsWith("ERROR:", ignoreCase = true) }
            ?: lines.lastOrNull()
            ?: "Download failed"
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
        isYouTube: Boolean,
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
            applyCommonOptions(this, isYouTube)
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
        autoUpdatedExtractorThisSession = true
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
                label = "Default (IPv4 + QuickJS)",
                extraArgs = emptyList(),
                usePresetFormat = true
            ),
            DownloadStrategy(
                label = "TV client",
                extraArgs = listOf(
                    "--extractor-args" to "youtube:player_client=tv"
                ),
                usePresetFormat = true
            ),
            DownloadStrategy(
                label = "Web Embedded client",
                extraArgs = listOf(
                    "--extractor-args" to "youtube:player_client=web_embedded"
                ),
                usePresetFormat = true
            ),
            DownloadStrategy(
                label = "Web HLS stream",
                extraArgs = listOf(
                    "--extractor-args" to "youtube:player_client=web"
                ),
                usePresetFormat = false,
                overrideFormat = "best[protocol^=m3u8]/best[ext=mp4]/best"
            ),
            DownloadStrategy(
                label = "Android VR client",
                extraArgs = listOf(
                    "--extractor-args" to "youtube:player_client=android_vr"
                ),
                usePresetFormat = false,
                overrideFormat = "best[ext=mp4]/best"
            ),
            DownloadStrategy(
                label = "Progressive MP4 fallback",
                extraArgs = listOf(
                    "--extractor-args" to "youtube:player_client=default,-web_safari"
                ),
                usePresetFormat = false,
                overrideFormat = "18/best[ext=mp4]/best"
            )
        )
    }
}

class DetailedDownloadException(
    val summary: String,
    val details: String,
    cause: Throwable? = null
) : IOException(summary, cause)
