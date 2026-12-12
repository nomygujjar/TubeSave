package com.tubesave.downloader.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.InputStream

data class SavedMediaResult(
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val savedLocation: String
)

object MediaStorageHelper {

    private const val SUBFOLDER = "TubeSave"

    fun saveToDownloads(context: Context, sourceFile: File): SavedMediaResult {
        val cleanName = sourceFile.name.ifBlank { "tubesave_${System.currentTimeMillis()}.mp4" }
        val mimeType = resolveMimeType(cleanName)
        return sourceFile.inputStream().use { input ->
            saveStreamToDownloads(context, input, cleanName, mimeType)
        }
    }

    fun saveContentUriToDownloads(
        context: Context,
        sourceUri: Uri,
        preferredFileName: String? = null,
        preferredMimeType: String? = null
    ): SavedMediaResult {
        val resolver = context.contentResolver
        val queriedName = queryDisplayName(context, sourceUri)
        val rawName = preferredFileName?.takeIf { it.isNotBlank() }
            ?: queriedName?.takeIf { it.isNotBlank() }
            ?: "tubesave_media_${System.currentTimeMillis()}"
        val mimeType = preferredMimeType?.takeIf { it.isNotBlank() && it != "*/*" }
            ?: resolver.getType(sourceUri)?.takeIf { it.isNotBlank() && it != "*/*" }
            ?: resolveMimeType(rawName)
        val finalName = ensureExtension(sanitizeFileName(rawName), mimeType)

        val input = resolver.openInputStream(sourceUri)
            ?: throw IOException("Unable to read selected media file.")
        return input.use { stream ->
            saveStreamToDownloads(context, stream, finalName, mimeType)
        }
    }

    private fun saveStreamToDownloads(
        context: Context,
        inputStream: InputStream,
        fileName: String,
        mimeType: String
    ): SavedMediaResult {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveWithMediaStore(context, inputStream, fileName, mimeType)
        } else {
            saveLegacyExternalStorage(context, inputStream, fileName, mimeType)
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
        inputStream: InputStream,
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

        var writtenBytes = 0L
        try {
            resolver.openOutputStream(itemUri)?.use { output ->
                writtenBytes = inputStream.copyTo(output)
            } ?: throw IOException("Could not open output stream for destination file.")

            val completedValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(itemUri, completedValues, null, null)
        } catch (error: Exception) {
            resolver.delete(itemUri, null, null)
            throw error
        }

        val finalDisplayName = queryDisplayName(context, itemUri) ?: fileName

        return SavedMediaResult(
            uri = itemUri,
            fileName = finalDisplayName,
            mimeType = mimeType,
            sizeBytes = writtenBytes,
            savedLocation = "$relativePath/$finalDisplayName"
        )
    }

    @Suppress("DEPRECATION")
    private fun saveLegacyExternalStorage(
        context: Context,
        inputStream: InputStream,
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
        val writtenBytes = targetFile.outputStream().use { output ->
            inputStream.copyTo(output)
        }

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
            sizeBytes = writtenBytes,
            savedLocation = "Downloads/$SUBFOLDER/${targetFile.name}"
        )
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifBlank {
            "tubesave_${System.currentTimeMillis()}"
        }
    }

    private fun ensureExtension(name: String, mimeType: String): String {
        if (name.contains('.') && name.substringAfterLast('.').length in 2..5) {
            return name
        }
        val ext = when (mimeType.lowercase()) {
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "video/x-matroska" -> "mkv"
            "video/3gpp" -> "3gp"
            "audio/mpeg" -> "mp3"
            "audio/mp4" -> "m4a"
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "mp4"
        }
        return "$name.$ext"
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
            fileName.startsWith("WA_Status_", ignoreCase = true) ->
                if (mimeType.startsWith("image/")) "WA Photo" else "WA Status"
            mimeType.startsWith("audio/") -> if (ext.isNotEmpty()) "$ext Audio" else "Audio"
            mimeType.startsWith("image/") -> if (ext.isNotEmpty()) "$ext Photo" else "Photo"
            ext.isNotEmpty() -> ext
            else -> "Video"
        }
    }

    fun resolveMimeType(fileName: String): String {
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            else -> "application/octet-stream"
        }
    }
}
