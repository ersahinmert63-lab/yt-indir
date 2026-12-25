package com.mert.ytindir

import java.util.Locale

enum class DownloadFormat(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
    val compatBadge: String,
    val isAudio: Boolean,
    val mimeType: String
) {
    MP4(
        id = "mp4",
        label = "MP4 Video (Önerilen)",
        shortLabel = "MP4 Video",
        description = "H.264 + AAC · Telefon, bilgisayar ve TV'de doğrudan açılır",
        compatBadge = "Her cihazda uyumlu",
        isAudio = false,
        mimeType = "video/mp4"
    ),
    MP3(
        id = "mp3",
        label = "MP3 Ses",
        shortLabel = "MP3 Ses",
        description = "Evrensel VBR ses (~245 kbps) · Her müzik çalarda çalışır",
        compatBadge = "Evrensel ses",
        isAudio = true,
        mimeType = "audio/mpeg"
    ),
    M4A(
        id = "m4a",
        label = "M4A Ses",
        shortLabel = "M4A Ses",
        description = "Verimli yüksek kaliteli AAC ses · Daha küçük dosya boyutu",
        compatBadge = "Modern AAC ses",
        isAudio = true,
        mimeType = "audio/mp4"
    )
}

enum class VideoQuality(
    val id: String,
    val label: String,
    val maxHeight: Int
) {
    BEST("best", "En İyi", 4320),
    Q1080("1080", "1080p", 1080),
    Q720("720", "720p", 720),
    Q480("480", "480p", 480)
}

data class VideoPreviewInfo(
    val url: String,
    val title: String,
    val uploader: String,
    val durationSec: Int,
    val durationText: String,
    val thumbnailUrl: String,
    val estimatedBytes: Map<String, Long>
)

data class SavedMediaItem(
    val id: String,
    val title: String,
    val fileName: String,
    val uriString: String,
    val mimeType: String,
    val sizeBytes: Long,
    val formatLabel: String,
    val savedAtEpoch: Long
)

data class UiState(
    val engineReady: Boolean = false,
    val engineStatus: String = "İndirme motoru hazırlanıyor...",
    val updatingEngine: Boolean = false,
    val urlInput: String = "",
    val analyzing: Boolean = false,
    val preview: VideoPreviewInfo? = null,
    val selectedFormat: DownloadFormat = DownloadFormat.MP4,
    val selectedQuality: VideoQuality = VideoQuality.Q1080,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadLine: String = "",
    val etaSeconds: Long = -1L,
    val errorMessage: String? = null,
    val infoBanner: String? = null,
    val savedItems: List<SavedMediaItem> = emptyList()
)

fun estimateKey(format: DownloadFormat, quality: VideoQuality): String {
    return if (format.isAudio) format.id else "${format.id}_${quality.id}"
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "Tahmin edilemedi"
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale("tr", "TR"), "%.2f GB", mb / 1024.0)
    } else if (mb >= 10.0) {
        String.format(Locale("tr", "TR"), "%.0f MB", mb)
    } else {
        String.format(Locale("tr", "TR"), "%.1f MB", mb)
    }
}

fun formatDurationSeconds(totalSec: Int): String {
    if (totalSec <= 0) return ""
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

fun formatEta(etaSeconds: Long): String {
    if (etaSeconds <= 0L) return ""
    val m = etaSeconds / 60L
    val s = etaSeconds % 60L
    return if (m > 0L) "${m} dk ${s} sn kaldı" else "${s} sn kaldı"
}

fun extractFirstUrl(raw: String): String? {
    val regex = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    return regex.find(raw)?.value?.trimEnd('.', ',', ')', ']')
}
