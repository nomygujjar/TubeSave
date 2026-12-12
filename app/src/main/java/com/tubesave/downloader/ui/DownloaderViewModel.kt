package com.tubesave.downloader.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tubesave.downloader.BuildConfig
import com.tubesave.downloader.data.AppUpdateInfo
import com.tubesave.downloader.data.AppUpdater
import com.tubesave.downloader.data.DetailedDownloadException
import com.tubesave.downloader.data.DownloadPreset
import com.tubesave.downloader.data.DownloadedFile
import com.tubesave.downloader.data.StatusMediaFilter
import com.tubesave.downloader.data.VideoMetadata
import com.tubesave.downloader.data.VideoPlatform
import com.tubesave.downloader.data.WhatsAppApp
import com.tubesave.downloader.data.WhatsAppStatusItem
import com.tubesave.downloader.data.WhatsAppStatusRepository
import com.tubesave.downloader.data.YouTubeDownloadRepository
import com.tubesave.downloader.data.detectPlatform
import com.tubesave.downloader.data.extractVideoUrl
import com.yausername.youtubedl_android.YoutubeDL.UpdateStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class AppTab(val label: String) {
    LINKS("Links"),
    WHATSAPP_STATUS("WA Status"),
    SAVED("Saved")
}

data class DownloaderUiState(
    val selectedTab: AppTab = AppTab.LINKS,
    val urlInput: String = "",
    val detectedPlatform: VideoPlatform? = null,
    val selectedPreset: DownloadPreset = DownloadPreset.BEST_VIDEO,
    val isFetchingInfo: Boolean = false,
    val videoMetadata: VideoMetadata? = null,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = -1f,
    val etaSeconds: Long = -1L,
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val errorDetails: String? = null,
    val snackbarMessage: String? = null,
    val isUpdatingExtractor: Boolean = false,
    val ytDlpVersion: String? = null,
    val isCheckingAppUpdate: Boolean = false,
    val availableAppUpdate: AppUpdateInfo? = null,
    val isDownloadingAppUpdate: Boolean = false,
    val appUpdateDownloadProgress: Float = -1f,
    val pendingInstallApkUri: Uri? = null,
    val recentDownloads: List<DownloadedFile> = emptyList(),
    // WhatsApp Status Saver
    val selectedWhatsAppApp: WhatsAppApp = WhatsAppApp.WHATSAPP,
    val statusFilter: StatusMediaFilter = StatusMediaFilter.ALL,
    val hasWhatsAppAccess: Boolean = false,
    val isLoadingStatuses: Boolean = false,
    val whatsappStatuses: List<WhatsAppStatusItem> = emptyList(),
    val savingStatusUri: Uri? = null
)

class DownloaderViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = YouTubeDownloadRepository(application)
    private val statusRepository = WhatsAppStatusRepository(application)

    private val _uiState = MutableStateFlow(DownloaderUiState())
    val uiState: StateFlow<DownloaderUiState> = _uiState.asStateFlow()

    private var activeProcessId: String? = null
    private var downloadJob: Job? = null
    private var fetchJob: Job? = null
    @Volatile
    private var cancelRequested: Boolean = false

    init {
        refreshSavedDownloads()
        refreshWhatsAppStatuses()
        loadYtDlpVersion()
    }

    private fun loadYtDlpVersion() {
        viewModelScope.launch {
            val version = repository.getYtDlpVersion()
            _uiState.update { it.copy(ytDlpVersion = version) }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(selectedTab = tab, errorMessage = null) }
        when (tab) {
            AppTab.WHATSAPP_STATUS -> refreshWhatsAppStatuses()
            AppTab.SAVED -> refreshSavedDownloads()
            AppTab.LINKS -> Unit
        }
    }

    fun refreshSavedDownloads() {
        viewModelScope.launch {
            val saved = repository.loadSavedDownloads()
            _uiState.update { it.copy(recentDownloads = saved) }
        }
    }

    fun onUrlChange(newUrl: String) {
        val extracted = extractVideoUrl(newUrl)
        _uiState.update { state ->
            val metadataMatches = extracted != null && state.videoMetadata?.url == extracted
            state.copy(
                urlInput = newUrl,
                detectedPlatform = extracted?.let { detectPlatform(it) },
                errorMessage = null,
                videoMetadata = if (metadataMatches) state.videoMetadata else null
            )
        }
    }

    fun onSharedTextReceived(sharedText: String) {
        val extracted = extractVideoUrl(sharedText) ?: return
        _uiState.update {
            it.copy(
                selectedTab = AppTab.LINKS,
                urlInput = extracted,
                detectedPlatform = detectPlatform(extracted),
                errorMessage = null,
                videoMetadata = null
            )
        }
        fetchVideoInfo()
    }

    fun onSharedMediaReceived(uri: Uri, mimeType: String?) {
        viewModelScope.launch {
            runCatching {
                repository.saveSharedMedia(uri, mimeType)
            }.onSuccess { savedFile ->
                _uiState.update { state ->
                    state.copy(
                        selectedTab = AppTab.SAVED,
                        recentDownloads = listOf(savedFile) +
                            state.recentDownloads.filterNot { it.contentUri == savedFile.contentUri },
                        snackbarMessage = "Saved shared media to ${savedFile.savedLocation}"
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(errorMessage = friendlyErrorMessage("Could not save shared media", error))
                }
            }
        }
    }

    fun onPresetSelected(preset: DownloadPreset) {
        _uiState.update { it.copy(selectedPreset = preset) }
    }

    fun fetchVideoInfo() {
        val validUrl = extractVideoUrl(_uiState.value.urlInput)
        if (validUrl == null) {
            _uiState.update {
                it.copy(
                    errorMessage = "Please enter a valid video link (YouTube, Facebook, Instagram, TikTok, X, etc.)."
                )
            }
            return
        }

        fetchJob?.cancel()
        fetchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    urlInput = validUrl,
                    detectedPlatform = detectPlatform(validUrl),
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

        val validUrl = extractVideoUrl(_uiState.value.urlInput)
        if (validUrl == null) {
            _uiState.update {
                it.copy(errorMessage = "Please enter a valid video link before downloading.")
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
                    detectedPlatform = detectPlatform(validUrl),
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
                    val details = (error as? DetailedDownloadException)?.details
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = -1f,
                            etaSeconds = -1L,
                            statusMessage = "",
                            errorMessage = friendlyErrorMessage("Download failed", error),
                            errorDetails = details
                        )
                    }
                    loadYtDlpVersion()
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

    // --- WhatsApp Status Saver ---

    fun selectWhatsAppApp(app: WhatsAppApp) {
        _uiState.update { it.copy(selectedWhatsAppApp = app, errorMessage = null) }
        refreshWhatsAppStatuses()
    }

    fun selectStatusFilter(filter: StatusMediaFilter) {
        _uiState.update { it.copy(statusFilter = filter) }
    }

    fun buildWhatsAppFolderPickerIntent(): Intent {
        return statusRepository.buildOpenDocumentTreeIntent(_uiState.value.selectedWhatsAppApp)
    }

    fun onWhatsAppFolderGranted(treeUri: Uri) {
        val app = _uiState.value.selectedWhatsAppApp
        statusRepository.persistTreeUri(app, treeUri)
        refreshWhatsAppStatuses()
    }

    fun refreshWhatsAppStatuses() {
        val app = _uiState.value.selectedWhatsAppApp
        val hasAccess = statusRepository.hasStatusAccess(app)
        _uiState.update { it.copy(hasWhatsAppAccess = hasAccess) }
        if (!hasAccess) {
            _uiState.update { it.copy(whatsappStatuses = emptyList(), isLoadingStatuses = false) }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingStatuses = true) }
            val savedNames = repository.loadSavedDownloads().map { it.fileName }.toSet()
            runCatching {
                statusRepository.loadStatuses(app, savedNames)
            }.onSuccess { items ->
                _uiState.update {
                    it.copy(
                        isLoadingStatuses = false,
                        whatsappStatuses = items
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isLoadingStatuses = false,
                        errorMessage = friendlyErrorMessage("Could not read WhatsApp statuses", error)
                    )
                }
            }
        }
    }

    fun saveWhatsAppStatus(item: WhatsAppStatusItem) {
        if (_uiState.value.savingStatusUri != null) return

        viewModelScope.launch {
            _uiState.update { it.copy(savingStatusUri = item.uri, errorMessage = null) }
            runCatching {
                statusRepository.saveStatusToDownloads(item)
            }.onSuccess { savedFile ->
                _uiState.update { state ->
                    state.copy(
                        savingStatusUri = null,
                        whatsappStatuses = state.whatsappStatuses.map { current ->
                            if (current.uri == item.uri) current.copy(isSaved = true) else current
                        },
                        recentDownloads = listOf(savedFile) +
                            state.recentDownloads.filterNot { it.contentUri == savedFile.contentUri },
                        snackbarMessage = "Status saved to ${savedFile.savedLocation}"
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        savingStatusUri = null,
                        errorMessage = friendlyErrorMessage("Could not save status", error)
                    )
                }
            }
        }
    }

    // --- Saved Files & Updates ---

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
                    refreshWhatsAppStatuses()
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
                val newVersion = repository.getYtDlpVersion()
                _uiState.update {
                    it.copy(
                        isUpdatingExtractor = false,
                        ytDlpVersion = newVersion ?: it.ytDlpVersion,
                        snackbarMessage = message
                    )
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
        _uiState.update { it.copy(errorMessage = null, errorDetails = null) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun formatStatusLine(rawLine: String, fallback: String): String {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) return fallback
        return when {
            trimmed.startsWith("Retrying with", ignoreCase = true) -> trimmed
            trimmed.startsWith("Updating yt-dlp", ignoreCase = true) -> trimmed
            trimmed.contains("Saving to Downloads", ignoreCase = true) -> trimmed
            trimmed.contains("[Merger]", ignoreCase = true) -> "Merging video and audio..."
            trimmed.contains("[ExtractAudio]", ignoreCase = true) -> "Converting audio to MP3..."
            trimmed.contains("[facebook", ignoreCase = true) -> "Fetching Facebook video..."
            trimmed.contains("[instagram", ignoreCase = true) -> "Fetching Instagram media..."
            trimmed.contains("[tiktok", ignoreCase = true) -> "Fetching TikTok video..."
            trimmed.contains("[twitter", ignoreCase = true) -> "Fetching X / Twitter video..."
            trimmed.contains("[youtube", ignoreCase = true) -> "Fetching YouTube stream..."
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
        return when {
            detail.isNullOrBlank() -> "$prefix. Please check your connection and try again."
            detail.contains("login required", ignoreCase = true) ||
                detail.contains("cookies", ignoreCase = true) ||
                detail.contains("private", ignoreCase = true) ->
                "$prefix: This post appears to be private or requires login."
            else -> "$prefix: $detail"
        }
    }
}
