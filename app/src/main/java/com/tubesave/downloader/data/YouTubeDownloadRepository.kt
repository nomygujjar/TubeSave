package com.tubesave.downloader.data

import android.content.Context
import com.tubesave.downloader.TubeSaveApp
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDL.UpdateChannel
import com.yausername.youtubedl_android.YoutubeDL.UpdateStatus
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

class YouTubeDownloadRepository(private val context: Context) {

    private val app: TubeSaveApp
        get() = context.applicationContext as TubeSaveApp

    suspend fun fetchVideoInfo(url: String): VideoMetadata = withContext(Dispatchers.IO) {
        ensureEngineReady()
        val request = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
        }
        val info = YoutubeDL.getInstance().getInfo(request)
        VideoMetadata(
            url = url,
            title = info.title?.takeIf { it.isNotBlank() } ?: "YouTube Video",
            uploader = info.uploader?.takeIf { it.isNotBlank() } ?: "Unknown channel",
            durationSeconds = info.duration.toInt(),
            thumbnailUrl = info.thumbnail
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

        val tempDir = File(context.cacheDir, "yt_temp/$processId").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }

        try {
            val outputTemplate = File(tempDir, "%(title).80s.%(ext)s").absolutePath
            val request = YoutubeDLRequest(url).apply {
                addOption("--no-mtime")
                addOption("--no-playlist")
                addOption("--restrict-filenames")
                addOption("-o", outputTemplate)

                when (preset) {
                    DownloadPreset.BEST_VIDEO -> {
                        addOption("-f", "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best")
                        addOption("--merge-output-format", "mp4")
                    }
                    DownloadPreset.HD_1080P -> {
                        addOption(
                            "-f",
                            "bestvideo[height<=1080][ext=mp4]+bestaudio[ext=m4a]/best[height<=1080][ext=mp4]/best"
                        )
                        addOption("--merge-output-format", "mp4")
                    }
                    DownloadPreset.HD_720P -> {
                        addOption(
                            "-f",
                            "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/best[height<=720][ext=mp4]/best"
                        )
                        addOption("--merge-output-format", "mp4")
                    }
                    DownloadPreset.SD_480P -> {
                        addOption(
                            "-f",
                            "bestvideo[height<=480][ext=mp4]+bestaudio[ext=m4a]/best[height<=480][ext=mp4]/best"
                        )
                        addOption("--merge-output-format", "mp4")
                    }
                    DownloadPreset.AUDIO_MP3 -> {
                        addOption("-x")
                        addOption("--audio-format", "mp3")
                        addOption("--audio-quality", "0")
                    }
                }
            }

            YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                onProgress(progress, etaInSeconds, line.orEmpty())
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
                sizeBytes = downloadedFile.length(),
                contentUri = saved.uri,
                mimeType = saved.mimeType,
                savedLocation = saved.savedLocation
            )
        } finally {
            tempDir.deleteRecursively()
        }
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
        YoutubeDL.getInstance().updateYoutubeDL(context, UpdateChannel.STABLE)
    }

    private suspend fun ensureEngineReady() {
        val initResult = app.awaitEngineReady()
        initResult.getOrElse { error ->
            throw IOException("Downloader engine failed to initialize: ${error.message}", error)
        }
    }
}
