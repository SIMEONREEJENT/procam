package com.example.procam.camera

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.camera.video.*
import androidx.core.content.ContextCompat
import androidx.camera.video.Recording as ActiveRecording

class VideoRecorder(private val context: Context) {
    private var active: ActiveRecording? = null

    @SuppressLint("MissingPermission") // caller confirms audio permission
    fun start(
        capture: VideoCapture<Recorder>,
        audio: Boolean,
        slate: SlateInfo? = null,
        onEvent: (VideoRecordEvent) -> Unit,
    ) {
        val options = MediaStoreOutputOptions.Builder(
            context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        ).setContentValues(mediaValues("VID", "video/mp4", "Movies", slate = slate)).build()
        active = capture.output.prepareRecording(context, options)
            .apply { if (audio) withAudioEnabled() }
            .start(ContextCompat.getMainExecutor(context)) {
                if (it is VideoRecordEvent.Finalize) active = null
                onEvent(it)
            }
    }

    fun setMuted(muted: Boolean): Boolean {
        val rec = active ?: return false
        return runCatching {
            rec.mute(muted)
            true
        }.getOrDefault(false)
    }

    fun pause() {
        active?.pause()
    }

    fun resume() {
        active?.resume()
    }

    fun stop() {
        active?.stop()
    }

    companion object {
        /** The saved file, or null if the recording produced nothing usable. */
        fun savedUri(e: VideoRecordEvent.Finalize): String? {
            val usable = CaptureOutcomeMapper.isUsableVideo(e.hasError(), e.error)
            return e.outputResults.outputUri.takeIf { usable && it != Uri.EMPTY }?.toString()
        }
    }
}
