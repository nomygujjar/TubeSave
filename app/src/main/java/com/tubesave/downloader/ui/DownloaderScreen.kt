package com.tubesave.downloader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.tubesave.downloader.BuildConfig
import com.tubesave.downloader.data.DownloadPreset
import com.tubesave.downloader.data.DownloadedFile
import com.tubesave.downloader.data.VideoMetadata
import com.tubesave.downloader.data.extractYouTubeUrl
import com.tubesave.downloader.data.formatDuration
import com.tubesave.downloader.data.formatFileSize
import com.tubesave.downloader.ui.theme.TubeSaveTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderScreen(
    uiState: DownloaderUiState,
    onUrlChange: (String) -> Unit,
    onPresetSelected: (DownloadPreset) -> Unit,
    onFetchInfo: () -> Unit,
    onDownloadClick: () -> Unit,
    onCancelDownload: () -> Unit,
    onUpdateExtractor: () -> Unit,
    onCheckAppUpdate: () -> Unit,
    onDismissAppUpdate: () -> Unit,
    onDownloadAppUpdate: () -> Unit,
    onDismissError: () -> Unit,
    onSnackbarShown: () -> Unit,
    onOpenFile: (DownloadedFile) -> Unit,
    onShareFile: (DownloadedFile) -> Unit,
    onDeleteFile: (DownloadedFile) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var pendingDeleteFile by remember { mutableStateOf<DownloadedFile?>(null) }
    var showUpdateMenu by remember { mutableStateOf(false) }

    uiState.availableAppUpdate?.let { update ->
        AlertDialog(
            onDismissRequest = onDismissAppUpdate,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdateAlt,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text("Update Available (${update.tagName})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "A new version of TubeSave is ready (${formatFileSize(update.sizeBytes)}).",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (update.releaseNotes.isNotBlank()) {
                        Text(
                            text = update.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 8,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDownloadAppUpdate) {
                    Text("Download & Install", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissAppUpdate) {
                    Text("Later")
                }
            }
        )
    }

    if (uiState.isDownloadingAppUpdate) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading Update...") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val percent = (uiState.appUpdateDownloadProgress * 100f)
                        .roundToInt()
                        .coerceIn(0, 100)
                    Text(
                        text = if (uiState.appUpdateDownloadProgress >= 0f) {
                            "Downloading APK from GitHub... $percent%"
                        } else {
                            "Downloading APK from GitHub..."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (uiState.appUpdateDownloadProgress >= 0f) {
                        LinearProgressIndicator(
                            progress = { uiState.appUpdateDownloadProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                            strokeCap = StrokeCap.Round
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                            strokeCap = StrokeCap.Round
                        )
                    }
                }
            },
            confirmButton = {}
        )
    }

    pendingDeleteFile?.let { fileToDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteFile = null },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("Delete from device?") },
            text = {
                Text(
                    "Remove \"${fileToDelete.title}\" from ${fileToDelete.savedLocation}? This cannot be undone."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteFile = null
                        onDeleteFile(fileToDelete)
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("Delete", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFile = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val message = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        onSnackbarShown()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "TubeSave",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "YouTube Video Downloader",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    if (uiState.isUpdatingExtractor || uiState.isCheckingAppUpdate) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 16.dp)
                                .size(22.dp),
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        Box {
                            IconButton(
                                onClick = { showUpdateMenu = true },
                                enabled = !uiState.isDownloading && !uiState.isDownloadingAppUpdate
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdateAlt,
                                    contentDescription = "Updates menu"
                                )
                            }
                            DropdownMenu(
                                expanded = showUpdateMenu,
                                onDismissRequest = { showUpdateMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text("Check for App Update")
                                            Text(
                                                text = "Current: v${BuildConfig.VERSION_NAME}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.SystemUpdateAlt,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showUpdateMenu = false
                                        onCheckAppUpdate()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Update yt-dlp Engine") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Download,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showUpdateMenu = false
                                        onUpdateExtractor()
                                    }
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            LinkInputCard(
                urlInput = uiState.urlInput,
                isBusy = uiState.isDownloading || uiState.isFetchingInfo,
                isFetchingInfo = uiState.isFetchingInfo,
                onUrlChange = onUrlChange,
                onPasteClick = {
                    val clipText = readClipboardText(context, clipboardManager.getText()?.text)
                    if (clipText.isNotEmpty()) {
                        onUrlChange(extractYouTubeUrl(clipText) ?: clipText)
                    } else {
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(
                                "Clipboard is empty. Copy inside Android or use Ctrl+V in the box."
                            )
                        }
                    }
                },
                onPreviewClick = {
                    focusManager.clearFocus()
                    onFetchInfo()
                }
            )

            AnimatedVisibility(
                visible = uiState.errorMessage != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                uiState.errorMessage?.let { error ->
                    ErrorBannerCard(message = error, onDismiss = onDismissError)
                }
            }

            AnimatedVisibility(
                visible = uiState.videoMetadata != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                uiState.videoMetadata?.let { metadata ->
                    VideoPreviewCard(metadata = metadata)
                }
            }

            FormatSelectorSection(
                selectedPreset = uiState.selectedPreset,
                enabled = !uiState.isDownloading,
                onPresetSelected = onPresetSelected
            )

            if (uiState.isDownloading) {
                DownloadProgressCard(
                    progress = uiState.downloadProgress,
                    etaSeconds = uiState.etaSeconds,
                    statusMessage = uiState.statusMessage,
                    onCancelClick = onCancelDownload
                )
            } else {
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        onDownloadClick()
                    },
                    enabled = uiState.urlInput.isNotBlank() && !uiState.isFetchingInfo,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (uiState.selectedPreset.isAudioOnly) {
                            "Download Audio (MP3)"
                        } else {
                            "Download Video (${uiState.selectedPreset.shortLabel})"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (uiState.recentDownloads.isNotEmpty()) {
                RecentDownloadsSection(
                    downloads = uiState.recentDownloads,
                    onOpenFile = onOpenFile,
                    onShareFile = onShareFile,
                    onDeleteFile = { pendingDeleteFile = it }
                )
            } else {
                HintFooterCard()
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun LinkInputCard(
    urlInput: String,
    isBusy: Boolean,
    isFetchingInfo: Boolean,
    onUrlChange: (String) -> Unit,
    onPasteClick: () -> Unit,
    onPreviewClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "YouTube Link",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = urlInput,
                onValueChange = onUrlChange,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        text = "https://youtube.com/watch?v=...",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null
                    )
                },
                trailingIcon = {
                    if (urlInput.isNotEmpty()) {
                        IconButton(onClick = { onUrlChange("") }, enabled = !isBusy) {
                            Icon(
                                imageVector = Icons.Rounded.Clear,
                                contentDescription = "Clear link"
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Search
                ),
                keyboardActions = KeyboardActions(onSearch = { onPreviewClick() })
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onPasteClick,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Paste")
                }

                FilledTonalButton(
                    onClick = onPreviewClick,
                    enabled = urlInput.isNotBlank() && !isBusy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isFetchingInfo) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Loading...")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Fetch Info")
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoPreviewCard(metadata: VideoMetadata) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (!metadata.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = metadata.thumbnailUrl,
                        contentDescription = metadata.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Videocam,
                        contentDescription = null,
                        modifier = Modifier
                            .size(48.dp)
                            .align(Alignment.Center),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (metadata.durationSeconds > 0) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.78f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(10.dp)
                    ) {
                        Text(
                            text = formatDuration(metadata.durationSeconds),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = metadata.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = metadata.uploader,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatSelectorSection(
    selectedPreset: DownloadPreset,
    enabled: Boolean,
    onPresetSelected: (DownloadPreset) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "Quality & Format",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp)
        ) {
            items(DownloadPreset.entries) { preset ->
                FilterChip(
                    selected = preset == selectedPreset,
                    onClick = { onPresetSelected(preset) },
                    enabled = enabled,
                    label = { Text(preset.shortLabel) },
                    leadingIcon = {
                        Icon(
                            imageVector = if (preset.isAudioOnly) {
                                Icons.Rounded.MusicNote
                            } else {
                                Icons.Rounded.Videocam
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun DownloadProgressCard(
    progress: Float,
    etaSeconds: Long,
    statusMessage: String,
    onCancelClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = statusMessage.ifBlank { "Downloading..." },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (progress >= 0f) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${(progress * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (progress >= 0f) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    strokeCap = StrokeCap.Round
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp),
                    strokeCap = StrokeCap.Round
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (etaSeconds > 0L) "ETA: ${etaSeconds}s" else "Working...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedButton(
                    onClick = onCancelClick,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Cancel")
                }
            }
        }
    }
}

@Composable
private fun ErrorBannerCard(
    message: String,
    onDismiss: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss error",
                    tint = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

@Composable
private fun RecentDownloadsSection(
    downloads: List<DownloadedFile>,
    onOpenFile: (DownloadedFile) -> Unit,
    onShareFile: (DownloadedFile) -> Unit,
    onDeleteFile: (DownloadedFile) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Saved Downloads",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        downloads.forEach { file ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (file.mimeType.startsWith("audio/")) {
                                Icons.Rounded.AudioFile
                            } else {
                                Icons.Rounded.VideoFile
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = file.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "${file.presetLabel} • ${formatFileSize(file.sizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(onClick = { onOpenFile(file) }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open file"
                        )
                    }

                    IconButton(onClick = { onShareFile(file) }) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = "Share file"
                        )
                    }

                    IconButton(onClick = { onDeleteFile(file) }) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete file",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HintFooterCard() {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Quick Tip",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "You can also tap Share inside the YouTube app and select TubeSave to fill the link automatically. Downloads are saved in Downloads/TubeSave.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun readClipboardText(context: Context, composeFallback: String?): String {
    val systemClipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clip = systemClipboard?.primaryClip
    if (clip != null && clip.itemCount > 0) {
        val item = clip.getItemAt(0)
        val coerced = item.coerceToText(context)?.toString()?.trim().orEmpty()
        if (coerced.isNotEmpty()) return coerced
        val uriText = item.uri?.toString()?.trim().orEmpty()
        if (uriText.isNotEmpty()) return uriText
    }
    return composeFallback?.trim().orEmpty()
}

@Preview(showBackground = true)
@Composable
fun DownloaderScreenIdlePreview() {
    TubeSaveTheme {
        DownloaderScreen(
            uiState = DownloaderUiState(
                urlInput = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                videoMetadata = VideoMetadata(
                    url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    title = "Sample YouTube Video — 4K Nature Documentary",
                    uploader = "Nature Channel",
                    durationSeconds = 213,
                    thumbnailUrl = null
                )
            ),
            onUrlChange = {},
            onPresetSelected = {},
            onFetchInfo = {},
            onDownloadClick = {},
            onCancelDownload = {},
            onUpdateExtractor = {},
            onCheckAppUpdate = {},
            onDismissAppUpdate = {},
            onDownloadAppUpdate = {},
            onDismissError = {},
            onSnackbarShown = {},
            onOpenFile = {},
            onShareFile = {},
            onDeleteFile = {}
        )
    }
}
