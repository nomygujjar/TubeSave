package com.tubesave.downloader.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tubesave.downloader.BuildConfig
import com.tubesave.downloader.data.AppUpdateInfo
import com.tubesave.downloader.data.AppUpdater
import com.tubesave.downloader.data.DownloadPreset
import com.tubesave.downloader.data.DownloadedFile
import com.tubesave.downloader.data.VideoMetadata
import com.tubesave.downloader.data.YouTubeDownloadRepository
import com.tubesave.downloader.data.extractYouTubeUrl
import com.yausername.youtubedl_android.YoutubeDL.UpdateStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class DownloaderUiState(
    val urlInput: String = "",
    val selectedPreset: DownloadPreset = DownloadPreset.BEST_VIDEO,
    val isFetchingInfo: Boolean = false,
    val videoMetadata: VideoMetadata? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = -1f,
    val etaSeconds: Long = -1L,
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val snackbarMessage: String? = null,
    val isUpdatingExtractor: Boolean = false,
    val isCheckingAppUpdate: Boolean = false,
    val availableAppUpdate: AppUpdateInfo? = null,
    val isDownloadingAppUpdate: Boolean = false,
    val appUpdateDownloadProgress: Float = -1f,
    val pendingInstallApkUri: Uri? = null,
    val recentDownloads: List<DownloadedFile> = emptyList()
)

class DownloaderViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = YouTubeDownloadRepository(application)

    private val _uiState = MutableStateFlow(DownloaderUiState())
    val uiState: StateFlow<DownloaderUiState> = _uiState.asStateFlow()

    private var activeProcessId: String? = null
    private var downloadJob: Job? = null
    private var fetchJob: Job? = null
    @Volatile
    private var cancelRequested: Boolean = false

    init {
        refreshSavedDownloads()
    }

    fun refreshSavedDownloads() {
        viewModelScope.launch {
            val saved = repository.loadSavedDownloads()
            _uiState.update { it.copy(recentDownloads = saved) }
        }
    }

    fun onUrlChange(newUrl: String) {
        _uiState.update { state ->
            val metadataMatches = state.videoMetadata?.url == extractYouTubeUrl(newUrl)
            state.copy(
                urlInput = newUrl,
                errorMessage = null,
                videoMetadata = if (metadataMatches) state.videoMetadata else null
            )
        }
    }

    fun onSharedTextReceived(sharedText: String) {
        val extracted = extractYouTubeUrl(sharedText) ?: return
        _uiState.update {
            it.copy(
                urlInput = extracted,
                errorMessage = null,
                videoMetadata = null
            )
        }
        fetchVideoInfo()
    }

    fun onPresetSelected(preset: DownloadPreset) {
        _uiState.update { it.copy(selectedPreset = preset) }
    }

    fun fetchVideoInfo() {
        val validUrl = extractYouTubeUrl(_uiState.value.urlInput)
        if (validUrl == null) {
            _uiState.update {
                it.copy(errorMessage = "Please enter a valid YouTube link (youtube.com or youtu.be).")
            }
            return
        }

        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    urlInput = validUrl,
                    isFetchingInfo = true,
                    errorMessage = null
                )
            }
            runCatching {
                repository.fetchVideoInfo(validUrl)
            }.onSuccess { metadata ->
                _uiState.update {
                    it.copy(
                        isFetchingInfo = false,
                        videoMetadata = metadata
                    )
                }
            }.onFailure { error ->
                if (error is CancellationException) return@onFailure
                _uiState.update {
                    it.copy(
                        isFetchingInfo = false,
                        errorMessage = friendlyErrorMessage("Could not load video details", error)
                    )
                }
            }
        }
    }

    fun startDownload() {
        if (_uiState.value.isDownloading) return

        val validUrl = extractYouTubeUrl(_uiState.value.urlInput)
        if (validUrl == null) {
            _uiState.update {
                it.copy(errorMessage = "Please enter a valid YouTube link before downloading.")
            }
            return
        }

        val preset = _uiState.value.selectedPreset
        val knownTitle = _uiState.value.videoMetadata
            ?.takeIf { it.url == validUrl }
            ?.title
        val processId = "tubesave_${UUID.randomUUID()}"
        activeProcessId = processId
        cancelRequested = false

        downloadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    urlInput = validUrl,
                    isDownloading = true,
                    downloadProgress = -1f,
                    etaSeconds = -1L,
                    statusMessage = "Preparing download...",
                    errorMessage = null
                )
            }

            try {
                val downloaded = repository.downloadVideo(
                    url = validUrl,
                    preset = preset,
                    processId = processId,
                    knownTitle = knownTitle
                ) { progressPercent, etaSeconds, rawLine ->
                    val normalizedProgress = if (progressPercent in 0f..100f) {
                        (progressPercent / 100f).coerceIn(0f, 1f)
                    } else {
                        -1f
                    }
                    _uiState.update { state ->
                        if (!state.isDownloading) {
                            state
                        } else {
                            state.copy(
                                downloadProgress = if (normalizedProgress >= 0f) {
                                    normalizedProgress
                                } else {
                                    state.downloadProgress
                                },
                                etaSeconds = etaSeconds,
                                statusMessage = formatStatusLine(rawLine, state.statusMessage)
                            )
                        }
                    }
                }

                _uiState.update { state ->
                    state.copy(
                        isDownloading = false,
                        downloadProgress = 1f,
                        etaSeconds = -1L,
                        statusMessage = "",
                        recentDownloads = listOf(downloaded) +
                            state.recentDownloads.filterNot { it.contentUri == downloaded.contentUri },
                        snackbarMessage = "Saved to ${downloaded.savedLocation}"
                    )
                }
            } catch (error: Exception) {
                if (cancelRequested || error is CancellationException) {
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = -1f,
                            etaSeconds = -1L,
                            statusMessage = "",
                            snackbarMessage = "Download canceled"
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = -1f,
                            etaSeconds = -1L,
                            statusMessage = "",
                            errorMessage = friendlyErrorMessage("Download failed", error)
                        )
                    }
                }
            } finally {
                if (activeProcessId == processId) {
                    activeProcessId = null
                }
            }
        }
    }

    fun cancelDownload() {
        cancelRequested = true
        activeProcessId?.let { repository.cancelDownload(it) }
        downloadJob?.cancel()
    }

    fun updateExtractor() {
        if (_uiState.value.isUpdatingExtractor || _uiState.value.isDownloading) return

        viewModelScope.launch {
            _uiState.update { it.copy(isUpdatingExtractor = true, errorMessage = null) }
            runCatching {
                repository.updateExtractor()
            }.onSuccess { status ->
                val message = when (status) {
                    UpdateStatus.DONE -> "yt-dlp updated to the latest version."
                    UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp is already up to date."
                    null -> "Update check completed."
                }
                _uiState.update {
                    it.copy(isUpdatingExtractor = false, snackbarMessage = message)
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isUpdatingExtractor = false,
                        errorMessage = friendlyErrorMessage("Could not update yt-dlp", error)
                    )
                }
            }
        }
    }

    fun deleteDownload(file: DownloadedFile) {
        viewModelScope.launch {
            runCatching {
                repository.deleteDownload(file)
            }.onSuccess { deleted ->
                if (deleted) {
                    _uiState.update { state ->
                        state.copy(
                            recentDownloads = state.recentDownloads.filterNot {
                                it.contentUri == file.contentUri
                            },
                            snackbarMessage = "Deleted \"${file.title}\" from device storage."
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(errorMessage = "Could not delete \"${file.title}\" from storage.")
                    }
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(errorMessage = friendlyErrorMessage("Delete failed", error))
                }
            }
        }
    }

    fun checkForAppUpdate() {
        if (_uiState.value.isCheckingAppUpdate || _uiState.value.isDownloadingAppUpdate) return

        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingAppUpdate = true, errorMessage = null) }
            runCatching {
                AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
            }.onSuccess { update ->
                if (update != null) {
                    _uiState.update {
                        it.copy(
                            isCheckingAppUpdate = false,
                            availableAppUpdate = update
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isCheckingAppUpdate = false,
                            snackbarMessage = "TubeSave v${BuildConfig.VERSION_NAME} is already up to date."
                        )
                    }
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isCheckingAppUpdate = false,
                        errorMessage = friendlyErrorMessage("Could not check for app updates", error)
                    )
                }
            }
        }
    }

    fun dismissAppUpdate() {
        _uiState.update { it.copy(availableAppUpdate = null) }
    }

    fun downloadAndInstallAppUpdate() {
        val update = _uiState.value.availableAppUpdate ?: return
        if (_uiState.value.isDownloadingAppUpdate) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    availableAppUpdate = null,
                    isDownloadingAppUpdate = true,
                    appUpdateDownloadProgress = 0f,
                    errorMessage = null
                )
            }
            runCatching {
                AppUpdater.downloadUpdateApk(getApplication(), update) { progress ->
                    _uiState.update { it.copy(appUpdateDownloadProgress = progress) }
                }
            }.onSuccess { apkUri ->
                _uiState.update {
                    it.copy(
                        isDownloadingAppUpdate = false,
                        appUpdateDownloadProgress = -1f,
                        pendingInstallApkUri = apkUri
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isDownloadingAppUpdate = false,
                        appUpdateDownloadProgress = -1f,
                        errorMessage = friendlyErrorMessage("Could not download app update", error)
                    )
                }
            }
        }
    }

    fun consumePendingInstallApk() {
        _uiState.update { it.copy(pendingInstallApkUri = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun formatStatusLine(rawLine: String, fallback: String): String {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) return fallback
        return when {
            trimmed.contains("Saving to Downloads", ignoreCase = true) -> trimmed
            trimmed.contains("[Merger]", ignoreCase = true) -> "Merging video and audio..."
            trimmed.contains("[ExtractAudio]", ignoreCase = true) -> "Converting audio to MP3..."
            trimmed.contains("[youtube]", ignoreCase = true) -> "Fetching stream details..."
            trimmed.contains("[download]", ignoreCase = true) -> "Downloading media..."
            else -> fallback
        }
    }

    private fun friendlyErrorMessage(prefix: String, error: Throwable): String {
        val lines = error.message
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.toList()
            .orEmpty()
        val detail = lines.firstOrNull { it.startsWith("ERROR:", ignoreCase = true) }
            ?: lines.lastOrNull()
        return if (detail.isNullOrBlank()) {
            "$prefix. Please check your connection and try again."
        } else {
            "$prefix: $detail"
        }
    }
}
