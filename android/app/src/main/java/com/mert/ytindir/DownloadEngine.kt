package com.mert.ytindir

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.UUID

object DownloadEngine {
    @Volatile
    private var initialized = false

    fun init(appContext: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            YoutubeDL.getInstance().init(appContext)
            FFmpeg.getInstance().init(appContext)
            initialized = true
        }
    }

    fun updateEngine(appContext: Context): String {
        val status = YoutubeDL.getInstance().updateYoutubeDL(appContext)
        return when (status) {
            YoutubeDL.UpdateStatus.DONE -> "İndirme motoru güncellendi."
            YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "İndirme motoru zaten güncel."
            else -> "Güncelleme tamamlandı."
        }
    }

    fun analyzeUrl(url: String): VideoPreviewInfo {
        val req = YoutubeDLRequest(url).apply {
            addOption("--no-playlist")
            addOption("--no-warnings")
        }
        val info = YoutubeDL.getInstance().getInfo(req)
        val duration = info.duration
        val formats = info.formats.orEmpty()
        val estimates = computeEstimates(formats, duration)

        return VideoPreviewInfo(
            url = url,
            title = info.title?.takeIf { it.isNotBlank() } ?: info.fulltitle ?: "Başlıksız medya",
            uploader = info.uploader?.takeIf { it.isNotBlank() } ?: "",
            durationSec = duration,
            durationText = formatDurationSeconds(duration),
            thumbnailUrl = info.thumbnail?.takeIf { it.isNotBlank() } ?: "",
            estimatedBytes = estimates
        )
    }

    private fun streamSizeBytes(f: VideoFormat, durationSec: Int): Long {
        if (f.fileSize > 0L) return f.fileSize
        if (f.fileSizeApproximate > 0L) return f.fileSizeApproximate
        if (durationSec > 0) {
            val brKbps = when {
                f.tbr > 0 -> f.tbr
                f.abr > 0 -> f.abr
                else -> 0
            }
            if (brKbps > 0) {
                return (brKbps.toLong() * 1000L / 8L) * durationSec.toLong()
            }
        }
        return 0L
    }

    private fun computeEstimates(formats: List<VideoFormat>, durationSec: Int): Map<String, Long> {
        val map = mutableMapOf<String, Long>()
        val audioOnly = formats.filter {
            (it.vcodec == null || it.vcodec == "none") && it.acodec != null && it.acodec != "none"
        }
        val videoStreams = formats.filter {
            it.vcodec != null && it.vcodec != "none" && it.height > 0
        }

        val bestAudio = audioOnly.maxByOrNull { maxOf(it.abr, it.tbr) }
        val bestAudioBytes = bestAudio?.let { streamSizeBytes(it, durationSec) } ?: 0L

        val bestAac = audioOnly
            .filter { (it.acodec ?: "").lowercase().let { c -> c.startsWith("mp4a") || c.startsWith("aac") } }
            .maxByOrNull { maxOf(it.abr, it.tbr) }
        val aacBytes = bestAac?.let { streamSizeBytes(it, durationSec) } ?: 0L

        if (durationSec > 0) {
            map[DownloadFormat.MP3.id] = (245_000L / 8L) * durationSec.toLong()
            map[DownloadFormat.M4A.id] = if (aacBytes > 0L) aacBytes else (192_000L / 8L) * durationSec.toLong()
        } else {
            if (bestAudioBytes > 0L) map[DownloadFormat.MP3.id] = bestAudioBytes
            if (aacBytes > 0L) map[DownloadFormat.M4A.id] = aacBytes
        }

        for (q in VideoQuality.entries) {
            val cands = videoStreams.filter { it.height <= q.maxHeight }
            val bestVideo = cands.maxWithOrNull(
                compareBy<VideoFormat>(
                    { it.height },
                    { if ((it.vcodec ?: "").lowercase().startsWith("avc1")) 1 else 0 },
                    { it.fps },
                    { it.tbr }
                )
            )
            if (bestVideo != null) {
                val vBytes = streamSizeBytes(bestVideo, durationSec)
                val videoOnly = bestVideo.acodec == null || bestVideo.acodec == "none"
                val total = if (videoOnly) vBytes + bestAudioBytes else vBytes
                if (total > 0L) {
                    map[estimateKey(DownloadFormat.MP4, q)] = total
                }
            }
        }
        return map
    }

    fun downloadAndSave(
        appContext: Context,
        url: String,
        titleHint: String,
        format: DownloadFormat,
        quality: VideoQuality,
        processId: String,
        onProgress: (Float, Long, String) -> Unit
    ): SavedMediaItem {
        val tempDir = File(appContext.cacheDir, "yt_tmp/${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val req = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("-o", "${tempDir.absolutePath}/%(title).120B.%(ext)s")
                if (format.isAudio) {
                    addOption("-x")
                    addOption("--audio-format", format.id)
                    addOption("--audio-quality", "0")
                } else {
                    val q = quality.maxHeight
                    addOption(
                        "-f",
                        "bv*[height<=$q][vcodec^=avc1]+ba[acodec^=mp4a]/bv*[height<=$q]+ba/b[height<=$q]/b"
                    )
                    addOption("--merge-output-format", "mp4")
                }
                addOption("--embed-metadata")
            }

            YoutubeDL.getInstance().execute(req, processId) { progress, etaInSeconds, line ->
                onProgress(progress, etaInSeconds, line)
            }

            val outputFile = tempDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.maxByOrNull { it.length() }
                ?: throw IllegalStateException("İndirilen dosya bulunamadı.")

            val savedUri = saveToDownloads(appContext, outputFile, format.mimeType)
            val displayName = outputFile.name
            val finalSize = outputFile.length()
            val fmtLabel = if (format.isAudio) format.shortLabel else "${format.shortLabel} · ${quality.label}"

            return SavedMediaItem(
                id = UUID.randomUUID().toString(),
                title = titleHint.takeIf { it.isNotBlank() } ?: outputFile.nameWithoutExtension,
                fileName = displayName,
                uriString = savedUri.toString(),
                mimeType = format.mimeType,
                sizeBytes = finalSize,
                formatLabel = fmtLabel,
                savedAtEpoch = System.currentTimeMillis() / 1000L
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    fun cancel(processId: String) {
        try {
            YoutubeDL.getInstance().destroyProcessById(processId)
        } catch (_: Exception) {
        }
    }

    private fun saveToDownloads(context: Context, file: File, mimeType: String): Uri {
        val safeName = file.name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/YT-Indir")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("İndirilenler klasörüne kayıt oluşturulamadı.")
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { input ->
                    input.copyTo(out)
                }
            } ?: throw IllegalStateException("Dosya yazılamadı.")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return uri
        } else {
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "YT-Indir"
            ).apply { mkdirs() }
            val dest = File(dir, safeName)
            file.copyTo(dest, overwrite = true)
            MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(mimeType), null)
            return Uri.fromFile(dest)
        }
    }
}

class HistoryStore(context: Context) {
    private val file = File(context.filesDir, "downloads_history.json")

    fun load(): List<SavedMediaItem> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        SavedMediaItem(
                            id = o.optString("id"),
                            title = o.optString("title"),
                            fileName = o.optString("fileName"),
                            uriString = o.optString("uriString"),
                            mimeType = o.optString("mimeType", "video/mp4"),
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            formatLabel = o.optString("formatLabel"),
                            savedAtEpoch = o.optLong("savedAtEpoch", 0L)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(items: List<SavedMediaItem>) {
        try {
            val arr = JSONArray()
            for (item in items.take(40)) {
                val o = JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("fileName", item.fileName)
                    put("uriString", item.uriString)
                    put("mimeType", item.mimeType)
                    put("sizeBytes", item.sizeBytes)
                    put("formatLabel", item.formatLabel)
                    put("savedAtEpoch", item.savedAtEpoch)
                }
                arr.put(o)
            }
            file.writeText(arr.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }
}
