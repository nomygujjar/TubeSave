package com.tubesave.downloader

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tubesave.downloader.data.DownloadedFile
import com.tubesave.downloader.ui.DownloaderScreen
import com.tubesave.downloader.ui.DownloaderViewModel
import com.tubesave.downloader.ui.theme.TubeSaveTheme

class MainActivity : ComponentActivity() {

    private val viewModel: DownloaderViewModel by viewModels()

    private val legacyStoragePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startDownload()
        } else {
            Toast.makeText(
                this,
                "Storage permission is required on Android 9 and below to save downloads.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            TubeSaveTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()

                DownloaderScreen(
                    uiState = uiState,
                    onUrlChange = viewModel::onUrlChange,
                    onPresetSelected = viewModel::onPresetSelected,
                    onFetchInfo = viewModel::fetchVideoInfo,
                    onDownloadClick = ::requestDownload,
                    onCancelDownload = viewModel::cancelDownload,
                    onUpdateExtractor = viewModel::updateExtractor,
                    onDismissError = viewModel::clearError,
                    onSnackbarShown = viewModel::clearSnackbar,
                    onOpenFile = ::openDownloadedFile,
                    onShareFile = ::shareDownloadedFile,
                    onDeleteFile = viewModel::deleteDownload
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!sharedText.isNullOrBlank()) {
                viewModel.onSharedTextReceived(sharedText)
            }
        }
    }

    private fun requestDownload() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            viewModel.startDownload()
            return
        }

        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            viewModel.startDownload()
        } else {
            legacyStoragePermissionLauncher.launch(permission)
        }
    }

    private fun openDownloadedFile(file: DownloadedFile) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(file.contentUri, file.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, "Open with"))
        }.onFailure {
            Toast.makeText(this, "No app found to open this file.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareDownloadedFile(file: DownloadedFile) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = file.mimeType
            putExtra(Intent.EXTRA_STREAM, file.contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(Intent.createChooser(intent, "Share ${file.title}"))
        }.onFailure {
            Toast.makeText(this, "Unable to share this file.", Toast.LENGTH_SHORT).show()
        }
    }
}
