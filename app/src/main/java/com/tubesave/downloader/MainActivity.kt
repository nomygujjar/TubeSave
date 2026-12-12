package com.tubesave.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tubesave.downloader.data.DownloadedFile
import com.tubesave.downloader.data.WhatsAppStatusItem
import com.tubesave.downloader.ui.DownloaderScreen
import com.tubesave.downloader.ui.DownloaderViewModel
import com.tubesave.downloader.ui.theme.TubeSaveTheme

class MainActivity : ComponentActivity() {

    private val viewModel: DownloaderViewModel by viewModels()
    private var pendingInstallUri: Uri? = null
    private var pendingStorageAction: (() -> Unit)? = null

    private val legacyStoragePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingStorageAction
        pendingStorageAction = null
        if (granted) {
            action?.invoke()
        } else {
            Toast.makeText(
                this,
                "Storage permission is required on Android 9 and below to save downloads.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val unknownSourcesSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val uri = pendingInstallUri
        if (uri != null && packageManager.canRequestPackageInstalls()) {
            pendingInstallUri = null
            launchApkInstaller(uri)
        }
    }

    private val whatsAppFolderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val treeUri = result.data?.data
        if (result.resultCode == RESULT_OK && treeUri != null) {
            viewModel.onWhatsAppFolderGranted(treeUri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            TubeSaveTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(uiState.pendingInstallApkUri) {
                    val apkUri = uiState.pendingInstallApkUri ?: return@LaunchedEffect
                    viewModel.consumePendingInstallApk()
                    installUpdateApk(apkUri)
                }

                DownloaderScreen(
                    uiState = uiState,
                    onTabSelected = viewModel::selectTab,
                    onUrlChange = viewModel::onUrlChange,
                    onPresetSelected = viewModel::onPresetSelected,
                    onFetchInfo = viewModel::fetchVideoInfo,
                    onDownloadClick = { runWithLegacyStorageCheck(viewModel::startDownload) },
                    onCancelDownload = viewModel::cancelDownload,
                    onUpdateExtractor = viewModel::updateExtractor,
                    onCheckAppUpdate = viewModel::checkForAppUpdate,
                    onDismissAppUpdate = viewModel::dismissAppUpdate,
                    onDownloadAppUpdate = viewModel::downloadAndInstallAppUpdate,
                    onDismissError = viewModel::clearError,
                    onSnackbarShown = viewModel::clearSnackbar,
                    onOpenFile = ::openDownloadedFile,
                    onShareFile = ::shareDownloadedFile,
                    onDeleteFile = viewModel::deleteDownload,
                    onRefreshSaved = viewModel::refreshSavedDownloads,
                    onSelectWhatsAppApp = viewModel::selectWhatsAppApp,
                    onSelectStatusFilter = viewModel::selectStatusFilter,
                    onGrantWhatsAppAccess = ::launchWhatsAppFolderPicker,
                    onRefreshWhatsAppStatuses = viewModel::refreshWhatsAppStatuses,
                    onSaveWhatsAppStatus = { status ->
                        runWithLegacyStorageCheck { viewModel.saveWhatsAppStatus(status) }
                    },
                    onOpenStatus = ::openWhatsAppStatus,
                    onShareStatus = ::shareWhatsAppStatus
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val type = intent.type ?: return

        when {
            type == "text/plain" -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!sharedText.isNullOrBlank()) {
                    viewModel.onSharedTextReceived(sharedText)
                }
            }
            type.startsWith("video/") || type.startsWith("image/") -> {
                val streamUri = getParcelableStreamUri(intent)
                if (streamUri != null) {
                    runWithLegacyStorageCheck {
                        viewModel.onSharedMediaReceived(streamUri, type)
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableStreamUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
    }

    private fun launchWhatsAppFolderPicker() {
        runCatching {
            whatsAppFolderPickerLauncher.launch(viewModel.buildWhatsAppFolderPickerIntent())
        }.onFailure {
            Toast.makeText(this, "Could not open system folder picker.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun runWithLegacyStorageCheck(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            action()
            return
        }

        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pendingStorageAction = action
            legacyStoragePermissionLauncher.launch(permission)
        }
    }

    private fun installUpdateApk(apkUri: Uri) {
        if (!packageManager.canRequestPackageInstalls()) {
            pendingInstallUri = apkUri
            Toast.makeText(
                this,
                "Allow TubeSave to install updates, then press Back to continue.",
                Toast.LENGTH_LONG
            ).show()
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            unknownSourcesSettingsLauncher.launch(settingsIntent)
            return
        }
        launchApkInstaller(apkUri)
    }

    private fun launchApkInstaller(apkUri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching {
            startActivity(intent)
        }.onFailure {
            Toast.makeText(this, "Could not open Android package installer.", Toast.LENGTH_SHORT)
                .show()
        }
    }

    private fun openDownloadedFile(file: DownloadedFile) {
        openUri(file.contentUri, file.mimeType)
    }

    private fun shareDownloadedFile(file: DownloadedFile) {
        shareUri(file.contentUri, file.mimeType, "Share ${file.title}")
    }

    private fun openWhatsAppStatus(item: WhatsAppStatusItem) {
        openUri(item.uri, item.mimeType)
    }

    private fun shareWhatsAppStatus(item: WhatsAppStatusItem) {
        shareUri(item.uri, item.mimeType, "Share Status")
    }

    private fun openUri(uri: Uri, mimeType: String) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, "Open with"))
        }.onFailure {
            Toast.makeText(this, "No app found to open this file.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareUri(uri: Uri, mimeType: String, chooserTitle: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, chooserTitle))
        }.onFailure {
            Toast.makeText(this, "Unable to share this file.", Toast.LENGTH_SHORT).show()
        }
    }
}
