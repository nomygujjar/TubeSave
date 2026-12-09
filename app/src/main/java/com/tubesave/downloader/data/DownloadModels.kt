package com.tubesave.downloader.data

import android.net.Uri
import java.util.Locale

enum class DownloadPreset(
    val label: String,
    val shortLabel: String,
    val isAudioOnly: Boolean
) {
    BEST_VIDEO("Best Quality (MP4)", "Best MP4", false),
    HD_1080P("1080p HD (MP4)", "1080p", false),
    HD_720P("720p HD (MP4)", "720p", false),
    SD_480P("480p SD (MP4)", "480p", false),
    AUDIO_MP3("Audio Only (MP3)", "MP3 Audio", true)
}

data class VideoMetadata(
    val url: String,
    val title: String,
    val uploader: String,
    val durationSeconds: Int,
    val thumbnailUrl: String?
)

data class DownloadedFile(
    val id: String,
    val title: String,
    val fileName: String,
    val presetLabel: String,
    val sizeBytes: Long,
    val contentUri: Uri,
    val mimeType: String,
    val savedLocation: String
)

private val YOUTUBE_URL_REGEX = Regex(
    pattern = """https?://(?:(?:www|m|music)\.)?(?:youtube\.com/(?:watch\?[^\s]+|shorts/[^\s]+|live/[^\s]+|embed/[^\s]+)|youtu\.be/[^\s]+)""",
    option = RegexOption.IGNORE_CASE
)

fun extractYouTubeUrl(rawInput: String): String? {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) return null
    val match = YOUTUBE_URL_REGEX.find(trimmed) ?: return null
    return match.value.trimEnd('.', ',', ')', ']', '"', '\'')
}

fun formatDuration(totalSeconds: Int): String {
    if (totalSeconds <= 0) return "--:--"
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}
