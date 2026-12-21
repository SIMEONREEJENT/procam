package com.example.procam.camera

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build

/**
 * Reads actual encoded properties from a saved video file so the app never assumes
 * the hardware delivered the exact resolution, frame rate, or bitrate requested.
 * Call off the main thread.
 */
class VideoMetadataReader(private val context: Context) {
    fun read(uriString: String): RecordedVideoMetadata? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val retriever = MediaMetadataRetriever()
        var width: Int? = null
        var height: Int? = null
        var bitrate: Long? = null
        var durationMs: Long? = null
        var mime: String? = null
        var rotation: Int? = null
        var hasAudio = false
        var isHdr = false
        var fps: Float? = null

        try {
            retriever.setDataSource(context, uri)
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
            hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val transfer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull()
                isHdr = transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && durationMs != null && durationMs > 0) {
                val frameCount = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull()
                if (frameCount != null && frameCount > 0) {
                    fps = frameCount * 1000f / durationMs.toFloat()
                }
            }
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { retriever.release() }
        }

        // MediaExtractor provides authoritative track frame rate and HDR color transfer when available.
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val trackMime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (trackMime.startsWith("video/")) {
                    if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        runCatching {
                            fps = format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                        }.onFailure {
                            runCatching { fps = format.getFloat(MediaFormat.KEY_FRAME_RATE) }
                        }
                    }
                    if (!isHdr && format.containsKey(MediaFormat.KEY_COLOR_TRANSFER)) {
                        val transfer = format.getInteger(MediaFormat.KEY_COLOR_TRANSFER)
                        isHdr = transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084
                    }
                    break
                }
            }
        } catch (_: Exception) {
            // Keep retriever-derived metadata if extractor fails.
        } finally {
            runCatching { extractor.release() }
        }

        return RecordedVideoMetadata(
            uri = uriString,
            width = width,
            height = height,
            fps = fps,
            bitrateBps = bitrate,
            durationMs = durationMs,
            mimeType = mime,
            rotationDegrees = rotation,
            isHdr = isHdr,
            hasAudio = hasAudio,
        )
    }
}
