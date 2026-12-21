package com.example.procam.camera

import android.content.Context
import android.media.ExifInterface
import android.net.Uri
import android.os.Handler
import android.os.Looper

data class PhotoExifMetadata(
    val iso: Int?,
    val exposureTimeSeconds: String?,
    val fNumber: Float?,
    val focalLengthMm: Float?,
    val whiteBalanceAuto: Boolean?,
    val width: Int?,
    val height: Int?,
    val orientation: Int?,
)

/** Reads real EXIF metadata from a saved photo using platform [ExifInterface] (zero new deps). */
class PhotoExifReader(private val context: Context) {
    fun read(uriString: String): PhotoExifMetadata? {
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val iso = exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)?.toIntOrNull()
                    ?: exif.getAttribute("PhotographicSensitivity")?.toIntOrNull()
                val exp = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
                val fNum = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, -1.0).takeIf { it > 0 }?.toFloat()
                val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, -1.0).takeIf { it > 0 }?.toFloat()
                val wb = exif.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1).takeIf { it >= 0 }?.let { it == ExifInterface.WHITEBALANCE_AUTO }
                val w = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0).takeIf { it > 0 }
                val h = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0).takeIf { it > 0 }
                val ori = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, -1).takeIf { it >= 0 }
                PhotoExifMetadata(iso, exp, fNum, focal, wb, w, h, ori)
            }
        }.getOrNull()
    }
}

/** Main-thread Handler runner executing self-timer countdown + burst capture sequences. */
class PhotoSequenceRunner(
    private val takeSingleShot: (onDone: () -> Unit) -> Unit,
    private val onCountdownTick: (secondsLeft: Int) -> Unit = {},
    private val onFinished: () -> Unit = {},
) {
    private val handler = Handler(Looper.getMainLooper())
    private val coordinator = CaptureSequenceCoordinator()

    val isActive: Boolean get() = coordinator.active

    fun start(timer: PhotoTimer, burst: BurstConfig) {
        if (!coordinator.start(timer.seconds, burst.count)) return
        if (timer.seconds > 0) {
            onCountdownTick(timer.seconds)
            scheduleTimerTick(burst.intervalMs)
        } else {
            fireShot(burst.intervalMs)
        }
    }

    fun cancel() {
        handler.removeCallbacksAndMessages(null)
        coordinator.cancel()
        onCountdownTick(0)
        onFinished()
    }

    private fun scheduleTimerTick(intervalMs: Long) {
        handler.postDelayed({
            if (!coordinator.active) return@postDelayed
            val hitZero = coordinator.tickTimerSecond()
            onCountdownTick(coordinator.timerRemainingSeconds)
            if (hitZero) {
                fireShot(intervalMs)
            } else {
                scheduleTimerTick(intervalMs)
            }
        }, 1000L)
    }

    private fun fireShot(intervalMs: Long) {
        if (!coordinator.active) return
        takeSingleShot {
            if (!coordinator.active) return@takeSingleShot
            val more = coordinator.onShotCompleted()
            if (more) {
                handler.postDelayed({ fireShot(intervalMs) }, intervalMs)
            } else {
                onFinished()
            }
        }
    }
}
