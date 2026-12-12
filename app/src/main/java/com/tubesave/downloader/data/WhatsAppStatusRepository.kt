package com.tubesave.downloader.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class WhatsAppStatusRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSavedTreeUri(app: WhatsAppApp): Uri? {
        val raw = prefs.getString(prefKey(app), null) ?: return null
        val uri = Uri.parse(raw)
        val hasPermission = context.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri == uri && perm.isReadPermission
        }
        return if (hasPermission) uri else null
    }

    fun persistTreeUri(app: WhatsAppApp, treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        prefs.edit().putString(prefKey(app), treeUri.toString()).apply()
    }

    fun clearTreeUri(app: WhatsAppApp) {
        prefs.edit().remove(prefKey(app)).apply()
    }

    fun buildOpenDocumentTreeIntent(app: WhatsAppApp): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val initialDocUri = DocumentsContract.buildDocumentUri(
                    EXTERNAL_STORAGE_AUTHORITY,
                    "primary:${app.relativeStatusPath}"
                )
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialDocUri)
            }
        }
    }

    fun hasStatusAccess(app: WhatsAppApp): Boolean {
        if (getSavedTreeUri(app) != null) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            val legacyDir = File(Environment.getExternalStorageDirectory(), app.legacyStatusPath)
            return legacyDir.exists() && legacyDir.canRead()
        }
        return false
    }

    suspend fun loadStatuses(
        app: WhatsAppApp,
        savedFileNames: Set<String>
    ): List<WhatsAppStatusItem> = withContext(Dispatchers.IO) {
        val treeUri = getSavedTreeUri(app)
        if (treeUri != null) {
            return@withContext loadFromTreeUri(treeUri, savedFileNames)
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext loadFromLegacyFolder(app, savedFileNames)
        }

        emptyList()
    }

    suspend fun saveStatusToDownloads(item: WhatsAppStatusItem): DownloadedFile =
        withContext(Dispatchers.IO) {
            val prefixedName = statusSavedFileName(item.name)
            val saved = MediaStorageHelper.saveContentUriToDownloads(
                context = context,
                sourceUri = item.uri,
                preferredFileName = prefixedName,
                preferredMimeType = item.mimeType
            )
            DownloadedFile(
                id = saved.uri.toString(),
                title = saved.fileName.substringBeforeLast('.').replace('_', ' '),
                fileName = saved.fileName,
                presetLabel = if (item.isVideo) "WA Status" else "WA Photo",
                sizeBytes = saved.sizeBytes,
                contentUri = saved.uri,
                mimeType = saved.mimeType,
                savedLocation = saved.savedLocation
            )
        }

    private fun loadFromTreeUri(
        treeUri: Uri,
        savedFileNames: Set<String>
    ): List<WhatsAppStatusItem> {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        val files = root.listFiles()
        return files.mapNotNull { doc ->
            if (!doc.isFile) return@mapNotNull null
            val name = doc.name ?: return@mapNotNull null
            if (name.startsWith(".") || name.equals(".nomedia", ignoreCase = true)) {
                return@mapNotNull null
            }
            val mimeType = doc.type?.takeIf { it.isNotBlank() }
                ?: MediaStorageHelper.resolveMimeType(name)
            val isVideo = mimeType.startsWith("video/")
            val isImage = mimeType.startsWith("image/")
            if (!isVideo && !isImage) return@mapNotNull null

            val savedKey = statusSavedFileName(name)
            WhatsAppStatusItem(
                uri = doc.uri,
                name = name,
                mimeType = mimeType,
                isVideo = isVideo,
                sizeBytes = doc.length(),
                lastModified = doc.lastModified(),
                isSaved = savedFileNames.contains(savedKey) || savedFileNames.contains(name)
            )
        }.sortedByDescending { it.lastModified }
    }

    @Suppress("DEPRECATION")
    private fun loadFromLegacyFolder(
        app: WhatsAppApp,
        savedFileNames: Set<String>
    ): List<WhatsAppStatusItem> {
        val dir = File(Environment.getExternalStorageDirectory(), app.legacyStatusPath)
        if (!dir.exists() || !dir.isDirectory) return emptyList()

        return dir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") && it.length() > 0L }
            ?.mapNotNull { file ->
                val mimeType = MediaStorageHelper.resolveMimeType(file.name)
                val isVideo = mimeType.startsWith("video/")
                val isImage = mimeType.startsWith("image/")
                if (!isVideo && !isImage) return@mapNotNull null

                val uri = runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrElse { Uri.fromFile(file) }
                val savedKey = statusSavedFileName(file.name)
                WhatsAppStatusItem(
                    uri = uri,
                    name = file.name,
                    mimeType = mimeType,
                    isVideo = isVideo,
                    sizeBytes = file.length(),
                    lastModified = file.lastModified(),
                    isSaved = savedFileNames.contains(savedKey) || savedFileNames.contains(file.name)
                )
            }
            ?.sortedByDescending { it.lastModified }
            .orEmpty()
    }

    private fun statusSavedFileName(originalName: String): String {
        return if (originalName.startsWith("WA_Status_", ignoreCase = true)) {
            originalName
        } else {
            "WA_Status_$originalName"
        }
    }

    private fun prefKey(app: WhatsAppApp): String = "wa_tree_uri_${app.name.lowercase()}"

    companion object {
        private const val PREFS_NAME = "tubesave_prefs"
        private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    }
}
