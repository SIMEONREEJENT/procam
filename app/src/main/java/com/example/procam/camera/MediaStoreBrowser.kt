package com.example.procam.camera

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore

/** Queries ProCam's MediaStore photo & video collections off the main thread. */
class MediaStoreBrowser(private val context: Context) {
    fun listRecent(limit: Int = 60): List<MediaItemMetadata> {
        val items = mutableListOf<MediaItemMetadata>()
        items += queryImages(limit)
        items += queryVideos(limit)
        return items.sortedByDescending { it.dateTakenMs ?: 0L }.take(limit)
    }

    fun delete(uriString: String): Boolean = runCatching {
        val uri = android.net.Uri.parse(uriString)
        context.contentResolver.delete(uri, null, null) > 0
    }.getOrDefault(false)

    private fun queryImages(limit: Int): List<MediaItemMetadata> {
        val result = mutableListOf<MediaItemMetadata>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.ORIENTATION,
        )
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("Pictures/${CameraConfig.ALBUM}/%")
        val sort = "${MediaStore.Images.Media.DATE_TAKEN} DESC"
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                sort,
            )?.use { c ->
                while (c.moveToNext() && result.size < limit) {
                    val id = c.getLong(0)
                    val mime = c.getString(2) ?: "image/jpeg"
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id).toString()
                    result += MediaItemMetadata(
                        uri = uri,
                        displayName = c.getString(1) ?: "IMG",
                        mimeType = mime,
                        width = c.getIntOrNull(3),
                        height = c.getIntOrNull(4),
                        durationMs = null,
                        fps = null,
                        bitrateBps = null,
                        sizeBytes = c.getLongOrNull(5),
                        dateTakenMs = c.getLongOrNull(6),
                        orientationDegrees = c.getIntOrNull(7),
                        isVideo = false,
                        isRaw = mime.contains("dng", ignoreCase = true) || mime.contains("raw", ignoreCase = true),
                        isHdr = false,
                    )
                }
            }
        }
        return result
    }

    private fun queryVideos(limit: Int): List<MediaItemMetadata> {
        val result = mutableListOf<MediaItemMetadata>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_TAKEN,
        )
        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("Movies/${CameraConfig.ALBUM}/%")
        val sort = "${MediaStore.Video.Media.DATE_TAKEN} DESC"
        runCatching {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                sort,
            )?.use { c ->
                while (c.moveToNext() && result.size < limit) {
                    val id = c.getLong(0)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString()
                    result += MediaItemMetadata(
                        uri = uri,
                        displayName = c.getString(1) ?: "VID",
                        mimeType = c.getString(2) ?: "video/mp4",
                        width = c.getIntOrNull(3),
                        height = c.getIntOrNull(4),
                        durationMs = c.getLongOrNull(5),
                        fps = null,
                        bitrateBps = null,
                        sizeBytes = c.getLongOrNull(6),
                        dateTakenMs = c.getLongOrNull(7),
                        orientationDegrees = null,
                        isVideo = true,
                        isRaw = false,
                        isHdr = false,
                    )
                }
            }
        }
        return result
    }

    private fun android.database.Cursor.getIntOrNull(index: Int): Int? =
        if (isNull(index)) null else getInt(index)

    private fun android.database.Cursor.getLongOrNull(index: Int): Long? =
        if (isNull(index)) null else getLong(index)
}
