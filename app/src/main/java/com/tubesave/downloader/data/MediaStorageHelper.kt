package com.tubesave.downloader.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

data class SavedMediaResult(
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    val savedLocation: String
)

object MediaStorageHelper {

    private const val SUBFOLDER = "TubeSave"

    fun saveToDownloads(context: Context, sourceFile: File): SavedMediaResult {
        val cleanName = sourceFile.name.ifBlank { "youtube_download_${System.currentTimeMillis()}.mp4" }
        val mimeType = resolveMimeType(cleanName)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveWithMediaStore(context, sourceFile, cleanName, mimeType)
        } else {
            saveLegacyExternalStorage(context, sourceFile, cleanName, mimeType)
        }
    }

    fun deleteFromDownloads(context: Context, file: DownloadedFile): Boolean {
        val resolver = context.contentResolver
        val deletedRows = runCatching {
            resolver.delete(file.contentUri, null, null)
        }.getOrDefault(0)

        if (deletedRows > 0) {
            return true
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val targetFile = File(File(downloadsDir, SUBFOLDER), file.fileName)
            if (targetFile.exists() && targetFile.delete()) {
                MediaScannerConnection.scanFile(context, arrayOf(targetFile.absolutePath), null, null)
                return true
            }
        }

        // Treat as deleted if the file was already removed externally.
        val stillExists = runCatching {
            resolver.openFileDescriptor(file.contentUri, "r")?.use { true } ?: false
        }.getOrDefault(false)

        return !stillExists
    }

    fun loadSavedDownloads(context: Context): List<DownloadedFile> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            loadWithMediaStore(context)
        } else {
            loadLegacyExternalStorage(context)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun loadWithMediaStore(context: Context): List<DownloadedFile> {
        val resolver = context.contentResolver
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("%$SUBFOLDER%")
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"

        val results = mutableListOf<DownloadedFile>()
        runCatching {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val pathCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val fileName = cursor.getString(nameCol) ?: continue
                    val sizeBytes = cursor.getLong(sizeCol)
                    if (sizeBytes <= 0L) continue
                    val mimeType = cursor.getString(mimeCol)?.takeIf { it.isNotBlank() }
                        ?: resolveMimeType(fileName)
                    val relPath = cursor.getString(pathCol)?.trimEnd('/')
                        ?: "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER"
                    val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)

                    results += DownloadedFile(
                        id = uri.toString(),
                        title = fileName.substringBeforeLast('.').replace('_', ' '),
                        fileName = fileName,
                        presetLabel = labelFromMimeOrExt(fileName, mimeType),
                        sizeBytes = sizeBytes,
                        contentUri = uri,
                        mimeType = mimeType,
                        savedLocation = "$relPath/$fileName"
                    )
                }
            }
        }
        return results
    }

    @Suppress("DEPRECATION")
    private fun loadLegacyExternalStorage(context: Context): List<DownloadedFile> {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val targetDir = File(downloadsDir, SUBFOLDER)
        if (!targetDir.exists() || !targetDir.isDirectory) return emptyList()

        return targetDir.listFiles()
            ?.filter { it.isFile && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?.mapNotNull { file ->
                val uri = runCatching {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull() ?: return@mapNotNull null
                val mimeType = resolveMimeType(file.name)
                DownloadedFile(
                    id = uri.toString(),
                    title = file.name.substringBeforeLast('.').replace('_', ' '),
                    fileName = file.name,
                    presetLabel = labelFromMimeOrExt(file.name, mimeType),
                    sizeBytes = file.length(),
                    contentUri = uri,
                    mimeType = mimeType,
                    savedLocation = "Downloads/$SUBFOLDER/${file.name}"
                )
            }
            .orEmpty()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveWithMediaStore(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String
    ): SavedMediaResult {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create destination entry in Downloads.")

        try {
            resolver.openOutputStream(itemUri)?.use { output ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            } ?: throw IOException("Could not open output stream for destination file.")

            val completedValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(itemUri, completedValues, null, null)
        } catch (error: Exception) {
            resolver.delete(itemUri, null, null)
            throw error
        }

        return SavedMediaResult(
            uri = itemUri,
            fileName = fileName,
            mimeType = mimeType,
            savedLocation = "$relativePath/$fileName"
        )
    }

    @Suppress("DEPRECATION")
    private fun saveLegacyExternalStorage(
        context: Context,
        sourceFile: File,
        fileName: String,
        mimeType: String
    ): SavedMediaResult {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val targetDir = File(downloadsDir, SUBFOLDER).apply {
            if (!exists() && !mkdirs()) {
                throw IOException("Unable to create folder: $absolutePath")
            }
        }

        val targetFile = resolveUniqueFile(targetDir, fileName)
        sourceFile.copyTo(targetFile, overwrite = true)

        MediaScannerConnection.scanFile(
            context,
            arrayOf(targetFile.absolutePath),
            arrayOf(mimeType),
            null
        )

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            targetFile
        )

        return SavedMediaResult(
            uri = uri,
            fileName = targetFile.name,
            mimeType = mimeType,
            savedLocation = "Downloads/$SUBFOLDER/${targetFile.name}"
        )
    }

    private fun resolveUniqueFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate

        val baseName = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var index = 1
        while (candidate.exists()) {
            val nextName = if (ext.isNotEmpty()) "${baseName}_$index.$ext" else "${baseName}_$index"
            candidate = File(dir, nextName)
            index++
        }
        return candidate
    }

    private fun labelFromMimeOrExt(fileName: String, mimeType: String): String {
        val ext = fileName.substringAfterLast('.', "").uppercase()
        return when {
            mimeType.startsWith("audio/") -> if (ext.isNotEmpty()) "$ext Audio" else "Audio"
            ext.isNotEmpty() -> ext
            else -> "Video"
        }
    }

    private fun resolveMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            else -> "application/octet-stream"
        }
    }
}
