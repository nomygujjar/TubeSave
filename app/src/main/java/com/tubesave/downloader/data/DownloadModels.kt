package com.tubesave.downloader.data

import android.net.Uri
import java.util.Locale

enum class VideoPlatform(val displayName: String) {
    YOUTUBE("YouTube"),
    FACEBOOK("Facebook"),
    INSTAGRAM("Instagram"),
    TIKTOK("TikTok"),
    TWITTER("X / Twitter"),
    REDDIT("Reddit"),
    VIMEO("Vimeo"),
    OTHER("Web Video")
}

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
    val thumbnailUrl: String?,
    val platform: VideoPlatform = detectPlatform(url)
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

enum class WhatsAppApp(
    val label: String,
    val relativeStatusPath: String,
    val legacyStatusPath: String
) {
    WHATSAPP(
        label = "WhatsApp",
        relativeStatusPath = "Android/media/com.whatsapp/WhatsApp/Media/.Statuses",
        legacyStatusPath = "WhatsApp/Media/.Statuses"
    ),
    WHATSAPP_BUSINESS(
        label = "WhatsApp Business",
        relativeStatusPath = "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/.Statuses",
        legacyStatusPath = "WhatsApp Business/Media/.Statuses"
    )
}

enum class StatusMediaFilter(val label: String) {
    ALL("All"),
    VIDEOS("Videos"),
    IMAGES("Photos")
}

data class WhatsAppStatusItem(
    val uri: Uri,
    val name: String,
    val mimeType: String,
    val isVideo: Boolean,
    val sizeBytes: Long,
    val lastModified: Long,
    val isSaved: Boolean = false
)

private val GENERIC_HTTP_URL_REGEX = Regex(
    pattern = """https?://[^\s<>"']+""",
    option = RegexOption.IGNORE_CASE
)

fun extractVideoUrl(rawInput: String): String? {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) return null
    val match = GENERIC_HTTP_URL_REGEX.find(trimmed) ?: return null
    val cleaned = match.value.trimEnd('.', ',', ')', ']', '}', '"', '\'', '!', '?')
    val host = runCatching { Uri.parse(cleaned).host }.getOrNull()
    return if (!host.isNullOrBlank() && host.contains('.')) cleaned else null
}

fun detectPlatform(url: String): VideoPlatform {
    val host = runCatching { Uri.parse(url).host.orEmpty().lowercase(Locale.US) }
        .getOrDefault("")
    return when {
        host.contains("youtube.com") || host.contains("youtu.be") -> VideoPlatform.YOUTUBE
        host.contains("facebook.com") || host.contains("fb.watch") || host.contains("fb.com") ->
            VideoPlatform.FACEBOOK
        host.contains("instagram.com") || host.contains("instagr.am") -> VideoPlatform.INSTAGRAM
        host.contains("tiktok.com") -> VideoPlatform.TIKTOK
        host.contains("twitter.com") || host.contains("x.com") || host.contains("t.co") ->
            VideoPlatform.TWITTER
        host.contains("reddit.com") || host.contains("redd.it") -> VideoPlatform.REDDIT
        host.contains("vimeo.com") -> VideoPlatform.VIMEO
        else -> VideoPlatform.OTHER
    }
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
