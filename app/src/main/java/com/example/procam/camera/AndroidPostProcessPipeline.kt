package com.example.procam.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executor

data class PostProcessRequest(
    val applySingleFrameHdr: Boolean = false,
    val isPreFusedHdr: Boolean = false,
    val enhanceConfig: ImageEnhanceConfig = ImageEnhanceConfig(),
    val blurConfig: DepthBlurConfig = DepthBlurConfig(),
    val detectedFaces: List<DetectedFace> = emptyList(),
    val cropSquare: Boolean = false,
    val slate: SlateInfo? = null,
    val outputPrefix: String = "PRO",
) {
    val hasAnyStage: Boolean
        get() = applySingleFrameHdr || isPreFusedHdr || enhanceConfig.isActive || cropSquare ||
            (blurConfig.mode == BlurMode.PORTRAIT && blurConfig.isActive)
}

/**
 * Combined single-pass post-capture image pipeline:
 * - Decodes source JPEG (or aligned multi-frame stack) ONCE into a single ARGB buffer.
 * - Executes enabled stages strictly in-place in optimal photographic order:
 *   1. Single-frame HDR tone mapping (dynamic range recovery)
 *   2. ImageEnhancer (chroma/bilateral denoise -> micro-clarity -> halo-safe face-aware sharpen)
 *   3. ML Subject Segmentation (optional pixel-accurate person mask) + Portrait Bokeh blur
 * - Encodes and saves ONE final JPEG to MediaStore (no intermediate gallery clutter!).
 * - Always dispatches completion callbacks on the main thread.
 */
class AndroidPostProcessPipeline(
    private val context: Context,
    private val ioExecutor: Executor,
    private val segmenter: MlSubjectSegmenter,
    private val log: DiagnosticLog,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun processUri(
        uriString: String,
        request: PostProcessRequest,
        onDone: (newUri: String?, note: String) -> Unit,
    ) {
        ioExecutor.execute {
            val result = runCatching {
                val bmp = decodeScaledWithExif(Uri.parse(uriString), MAX_PROCESS_DIM)
                    ?: error("Could not decode captured photo")
                val w = bmp.width
                val h = bmp.height
                val pixels = IntArray(w * h)
                bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                val mask = maybeSegment(bmp, request.blurConfig)
                bmp.recycle()
                runStagesAndSave(pixels, w, h, request, mask)
            }.getOrElse { e ->
                log.log("PIPE", "Single-pass processing failed: ${e.message}")
                null to "Processing failed: ${e.message}"
            }
            mainHandler.post { onDone(result.first, result.second) }
        }
    }

    /**
     * Aligns & ghost-reject-stacks multiple temporary capture files in cache, runs all enabled
     * post-process stages in the same buffer, saves ONE JPEG to MediaStore, and deletes temp files.
     */
    fun stackFilesAndProcess(
        tempFiles: List<File>,
        request: PostProcessRequest,
        onDone: (newUri: String?, note: String) -> Unit,
    ) {
        ioExecutor.execute {
            val result = runCatching {
                val bitmaps = tempFiles.mapNotNull { file ->
                    if (!file.exists()) null else decodeScaledWithExif(Uri.fromFile(file), MAX_PROCESS_DIM)
                }
                if (bitmaps.isEmpty()) error("No burst stack frames decoded")
                val w = bitmaps[0].width
                val h = bitmaps[0].height
                val arrays = bitmaps.map { bmp ->
                    val scaled = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
                    val arr = IntArray(w * h)
                    scaled.getPixels(arr, 0, w, 0, 0, w, h)
                    if (scaled !== bmp) scaled.recycle()
                    bmp.recycle()
                    arr
                }
                val stacked = MultiFrameStacker.stackFrames(arrays, w, h)
                val mask = if (request.blurConfig.mode == BlurMode.PORTRAIT && request.blurConfig.isActive && request.blurConfig.useMlSegmentation) {
                    val tmpBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    tmpBmp.setPixels(stacked, 0, w, 0, 0, w, h)
                    val m = segmenter.segmentBitmapBlocking(tmpBmp)
                    tmpBmp.recycle()
                    m
                } else null

                val stackReq = request.copy(outputPrefix = "STK")
                val (uri, note) = runStagesAndSave(stacked, w, h, stackReq, mask)
                log.log("STACK", "Stacked ${arrays.size} frames ($w×$h) -> $uri")
                uri to "Stacked ${arrays.size} frames · $note"
            }.getOrElse { e ->
                log.log("STACK", "Multi-frame stack failed: ${e.message}")
                null to "Stack failed: ${e.message}"
            }.also {
                tempFiles.forEach { runCatching { it.delete() } }
            }
            mainHandler.post { onDone(result.first, result.second) }
        }
    }

    /** Processes an already-fused ARGB buffer (e.g. 3-frame HDR) in place with zero extra JPEG decode. */
    fun processArgbAndSave(
        pixels: IntArray,
        width: Int,
        height: Int,
        request: PostProcessRequest,
        onDone: (newUri: String?, note: String) -> Unit,
    ) {
        ioExecutor.execute {
            val result = runCatching {
                val mask = if (request.blurConfig.mode == BlurMode.PORTRAIT && request.blurConfig.isActive && request.blurConfig.useMlSegmentation) {
                    val tmpBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    tmpBmp.setPixels(pixels, 0, width, 0, 0, width, height)
                    val m = segmenter.segmentBitmapBlocking(tmpBmp)
                    tmpBmp.recycle()
                    m
                } else null
                runStagesAndSave(pixels, width, height, request, mask)
            }.getOrElse { e ->
                log.log("PIPE", "Buffer processing failed: ${e.message}")
                null to "Processing failed: ${e.message}"
            }
            mainHandler.post { onDone(result.first, result.second) }
        }
    }

    private fun maybeSegment(bmp: Bitmap, blur: DepthBlurConfig): SegmentationMaskData? {
        if (blur.mode != BlurMode.PORTRAIT || !blur.isActive || !blur.useMlSegmentation) return null
        return segmenter.segmentBitmapBlocking(bmp)
    }

    private fun runStagesAndSave(
        pixels: IntArray,
        w: Int,
        h: Int,
        request: PostProcessRequest,
        mask: SegmentationMaskData?,
    ): Pair<String, String> {
        val stages = mutableListOf<String>()
        if (request.isPreFusedHdr) {
            HdrImageProcessor.finishAfterFusion(pixels)
            stages += "HDR3"
        } else if (request.applySingleFrameHdr) {
            val range = HdrImageProcessor.analyzeScene(pixels)
            HdrImageProcessor.applyToneMap(pixels, HdrImageProcessor.autoParams(range))
            stages += "HDR"
        }
        if (request.enhanceConfig.isActive) {
            ImageEnhancer.enhance(pixels, w, h, request.enhanceConfig, request.detectedFaces)
            stages += "Enhance"
        }
        if (request.blurConfig.mode == BlurMode.PORTRAIT && request.blurConfig.isActive) {
            DepthBlurMath.applyPortraitBokehCpu(
                pixels, w, h, request.blurConfig,
                subjectMask = mask?.probabilities,
                maskWidth = mask?.width ?: 0,
                maskHeight = mask?.height ?: 0,
                faces = request.detectedFaces,
            )
            stages += when {
                mask != null -> "ML Portrait (${request.blurConfig.fStopLabel()})"
                request.detectedFaces.isNotEmpty() -> "Face Portrait (${request.blurConfig.fStopLabel()})"
                else -> "Portrait (${request.blurConfig.fStopLabel()})"
            }
        }
        val rawBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        rawBmp.setPixels(pixels, 0, w, 0, 0, w, h)
        val outBmp = if (request.cropSquare && w != h) {
            val side = minOf(w, h)
            val x0 = (w - side) / 2
            val y0 = (h - side) / 2
            stages += "1:1"
            Bitmap.createBitmap(rawBmp, x0, y0, side, side).also {
                if (it !== rawBmp) rawBmp.recycle()
            }
        } else {
            rawBmp
        }
        val savedUri = saveJpegToMediaStore(outBmp, request.outputPrefix, request.slate)
        outBmp.recycle()
        val summary = stages.joinToString("+").ifEmpty { "Processed" }
        log.log("PIPE", "Single-pass saved (${if (request.cropSquare) minOf(w, h) else w}×${if (request.cropSquare) minOf(w, h) else h}, stages=$summary)")
        return savedUri to "$summary photo saved"
    }

    private fun decodeScaledWithExif(uri: Uri, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        val rotation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)
        if (rotation == 0f) return decoded
        val matrix = Matrix().apply { postRotate(rotation) }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
    }

    private fun saveJpegToMediaStore(bitmap: Bitmap, prefix: String, slate: SlateInfo?): String {
        val values = mediaValues(prefix, "image/jpeg", "Pictures", slate = slate)
        val uri = checkNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)) {
            "MediaStore insert failed"
        }
        val bytes = ByteArrayOutputStream().use { bos ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 94, bos)
            bos.toByteArray()
        }
        checkNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(bytes) }
        return uri.toString()
    }

    companion object {
        private const val MAX_PROCESS_DIM = 2048
    }
}
