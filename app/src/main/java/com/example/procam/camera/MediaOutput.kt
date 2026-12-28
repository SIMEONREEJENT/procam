package com.example.procam.camera

import android.content.ContentValues
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun mediaValues(
    prefix: String,
    mime: String,
    folder: String,
    customBaseName: String? = null,
    slate: SlateInfo? = null,
) = ContentValues().apply {
    val time = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
    val name = customBaseName ?: slate?.baseFilename(prefix, time) ?: "${prefix}_$time"
    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
    put(MediaStore.MediaColumns.MIME_TYPE, mime)
    put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/${CameraConfig.ALBUM}")
}
