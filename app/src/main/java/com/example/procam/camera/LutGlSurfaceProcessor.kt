package com.example.procam.camera

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicReference

/**
 * Zero-dependency OpenGL ES 2.0 SurfaceProcessor for CameraX [CameraEffect] applying a parsed
 * Adobe .cube 3D LUT (packed as a 2D tiled RGBA texture for universal GLES 2.0 compatibility).
 *
 * By default attaches to PREVIEW only; pass includeVideo = true only when the user explicitly
 * chooses to bake the LUT into recorded video.
 */
class LutGlSurfaceProcessor : SurfaceProcessor {
    private val glThread = HandlerThread("ProCam-LutGL").apply { start() }
    private val glHandler = Handler(glThread.looper)
    val glExecutor: Executor = Executor { cmd -> glHandler.post(cmd) }

    private data class GpuGrading(val contrast: Float = 0f, val vibrance: Float = 0f) {
        val isActive: Boolean get() = contrast > 0.01f || vibrance > 0.01f
    }

    private val lutRef = AtomicReference<LutConfig?>(null)
    private val blurRef = AtomicReference(DepthBlurConfig())
    private val maskRef = AtomicReference<SegmentationMaskData?>(null)
    private val gradingRef = AtomicReference(GpuGrading())
    private var lutDirty = false
    private var maskDirty = false
    private var released = false

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurfaceDummy: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program = 0
    private var inputTexId = 0
    private var lutTexId = 0
    private var maskTexId = 0
    private var lutSizeUniform = 0f
    private var hasMaskUniform = 0f

    // Cached attribute/uniform locations avoid per-frame string lookups on the GL thread.
    private var aPositionLoc = -1
    private var aTexCoordLoc = -1
    private var uTexMatrixLoc = -1
    private var uTextureLoc = -1
    private var uLutLoc = -1
    private var uUseLutLoc = -1
    private var uLutSizeLoc = -1
    private var uMaskTexLoc = -1
    private var uHasMaskLoc = -1
    private var uBlurStrengthLoc = -1
    private var uFocalPointLoc = -1
    private var uFocusRadiusLoc = -1
    private var uEdgeSoftnessLoc = -1
    private var uAspectLoc = -1
    private var uAnamorphicLoc = -1
    private var uHighlightBoostLoc = -1
    private var uEllipticalScaleLoc = -1
    private var uBlurStepLoc = -1
    private var uContrastLoc = -1
    private var uVibranceLoc = -1

    private var inputSurfaceTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private val outputs = mutableMapOf<SurfaceOutput, OutputTarget>()
    private val texMatrix = FloatArray(16)
    private val outputMatrix = FloatArray(16)

    private data class OutputTarget(val surface: Surface, val eglSurface: EGLSurface)

    fun setLut(lut: LutConfig?) {
        lutRef.set(lut)
        glHandler.post { lutDirty = true }
    }

    fun setBlur(config: DepthBlurConfig) {
        blurRef.set(config.sanitized())
    }

    fun setGrading(contrast: Float, vibrance: Float) {
        gradingRef.set(GpuGrading(contrast.coerceIn(0f, 1f), vibrance.coerceIn(0f, 1f)))
    }

    fun setSegmentationMask(mask: SegmentationMaskData?) {
        maskRef.set(mask)
        glHandler.post { maskDirty = true }
    }

    fun createCameraEffect(bakeIntoVideo: Boolean, onError: (Throwable) -> Unit): CameraEffect {
        val targets = if (bakeIntoVideo) {
            CameraEffect.PREVIEW or CameraEffect.VIDEO_CAPTURE
        } else {
            CameraEffect.PREVIEW
        }
        return object : CameraEffect(targets, glExecutor, this, onError) {}
    }

    override fun onInputSurface(request: SurfaceRequest) {
        if (released) {
            request.willNotProvideSurface()
            return
        }
        ensureGlInitialized()
        val size = request.resolution
        val st = SurfaceTexture(inputTexId).apply {
            setDefaultBufferSize(size.width, size.height)
            setOnFrameAvailableListener({ drawFrame() }, glHandler)
        }
        val surface = Surface(st)
        inputSurfaceTexture = st
        inputSurface = surface
        request.provideSurface(surface, glExecutor) {
            st.setOnFrameAvailableListener(null)
            st.release()
            surface.release()
            if (inputSurfaceTexture === st) inputSurfaceTexture = null
            if (inputSurface === surface) inputSurface = null
        }
    }

    override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
        if (released) {
            surfaceOutput.close()
            return
        }
        ensureGlInitialized()
        val surface = surfaceOutput.getSurface(glExecutor) {
            outputs.remove(surfaceOutput)?.let {
                EGL14.eglDestroySurface(eglDisplay, it.eglSurface)
            }
            surfaceOutput.close()
        }
        val eglSurf = EGL14.eglCreateWindowSurface(
            eglDisplay,
            chooseConfig(),
            surface,
            intArrayOf(EGL14.EGL_NONE),
            0,
        )
        outputs[surfaceOutput] = OutputTarget(surface, eglSurf)
    }

    fun release() {
        glHandler.post {
            if (released) return@post
            released = true
            outputs.values.forEach { EGL14.eglDestroySurface(eglDisplay, it.eglSurface) }
            outputs.clear()
            inputSurfaceTexture?.release()
            inputSurface?.release()
            if (program != 0) GLES20.glDeleteProgram(program)
            if (inputTexId != 0 || lutTexId != 0 || maskTexId != 0) {
                GLES20.glDeleteTextures(3, intArrayOf(inputTexId, lutTexId, maskTexId), 0)
            }
            if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurfaceDummy !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurfaceDummy)
                if (eglContext !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            glThread.quitSafely()
        }
    }

    private var maskUploadBuffer: ByteBuffer? = null
    private var lutUploadBuffer: ByteBuffer? = null

    private fun drawFrame() {
        if (released) return
        val st = inputSurfaceTexture ?: return
        if (outputs.isEmpty()) {
            // Still drain incoming frame timestamp without running shaders or EGL swaps.
            EGL14.eglMakeCurrent(eglDisplay, eglSurfaceDummy, eglSurfaceDummy, eglContext)
            st.updateTexImage()
            return
        }
        EGL14.eglMakeCurrent(eglDisplay, eglSurfaceDummy, eglSurfaceDummy, eglContext)
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        if (lutDirty) {
            uploadLutTexture(lutRef.get())
            lutDirty = false
        }
        if (maskDirty) {
            uploadMaskTexture(maskRef.get())
            maskDirty = false
        }
        val activeLut = lutRef.get()
        val blur = blurRef.get()
        val grading = gradingRef.get()
        val blurStrength = if (blur.isRealTimeGpuActive) blur.strength else 0f
        val useMask = if (blur.isRealTimeGpuActive && blur.useMlSegmentation && hasMaskUniform > 0.5f) 1f else 0f

        outputs.forEach { (output, target) ->
            val w = output.size.width.coerceAtLeast(1)
            val h = output.size.height.coerceAtLeast(1)
            output.updateTransformMatrix(outputMatrix, texMatrix)

            EGL14.eglMakeCurrent(eglDisplay, target.eglSurface, target.eglSurface, eglContext)
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(program)

            GLES20.glEnableVertexAttribArray(aPositionLoc)
            GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, QUAD_VERTICES)
            GLES20.glEnableVertexAttribArray(aTexCoordLoc)
            GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, QUAD_TEXCOORDS)

            GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, outputMatrix, 0)
            GLES20.glUniform1f(uUseLutLoc, if (activeLut != null && lutSizeUniform >= 2f) 1f else 0f)
            GLES20.glUniform1f(uLutSizeLoc, lutSizeUniform)
            GLES20.glUniform1f(uHasMaskLoc, useMask)
            GLES20.glUniform1f(uContrastLoc, grading.contrast)
            GLES20.glUniform1f(uVibranceLoc, grading.vibrance)

            GLES20.glUniform1f(uBlurStrengthLoc, blurStrength)
            GLES20.glUniform2f(uFocalPointLoc, blur.focalX, 1f - blur.focalY)
            GLES20.glUniform1f(uFocusRadiusLoc, blur.focusRadius)
            GLES20.glUniform1f(uEdgeSoftnessLoc, blur.edgeSoftness)
            GLES20.glUniform1f(uAspectLoc, w.toFloat() / h.toFloat())
            GLES20.glUniform1f(uAnamorphicLoc, blur.anamorphicAspect)
            GLES20.glUniform1f(uHighlightBoostLoc, blur.highlightBoost)
            if (blur.mode == BlurMode.CINEMATIC) {
                GLES20.glUniform2f(uEllipticalScaleLoc, 0.85f, 1.12f)
            } else {
                GLES20.glUniform2f(uEllipticalScaleLoc, 1.15f, 0.78f)
            }
            val minDim = minOf(w, h).toFloat()
            val maxPxRadius = (minDim * 0.024f * blurStrength).coerceAtMost(28f)
            GLES20.glUniform2f(uBlurStepLoc, maxPxRadius / w.toFloat(), maxPxRadius / h.toFloat())

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, inputTexId)
            GLES20.glUniform1i(uTextureLoc, 0)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
            GLES20.glUniform1i(uLutLoc, 1)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTexId)
            GLES20.glUniform1i(uMaskTexLoc, 2)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            EGL14.eglSwapBuffers(eglDisplay, target.eglSurface)
        }
        EGL14.eglMakeCurrent(eglDisplay, eglSurfaceDummy, eglSurfaceDummy, eglContext)
    }

    private fun uploadMaskTexture(mask: SegmentationMaskData?) {
        if (mask == null || mask.width <= 1 || mask.height <= 1) {
            hasMaskUniform = 0f
            return
        }
        val count = mask.width * mask.height
        val buf = maskUploadBuffer?.takeIf { it.capacity() >= count }
            ?: ByteBuffer.allocateDirect(count).order(ByteOrder.nativeOrder()).also { maskUploadBuffer = it }
        buf.clear()
        for (i in 0 until count) {
            val v = (mask.probabilities[i].coerceIn(0f, 1f) * 255f).toInt().coerceIn(0, 255)
            buf.put(v.toByte())
        }
        buf.flip()
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTexId)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_LUMINANCE,
            mask.width,
            mask.height,
            0,
            GLES20.GL_LUMINANCE,
            GLES20.GL_UNSIGNED_BYTE,
            buf,
        )
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 4)
        hasMaskUniform = 1f
    }

    private fun uploadLutTexture(lut: LutConfig?) {
        if (lut == null) {
            lutSizeUniform = 0f
            return
        }
        val n = lut.size
        val width = n * n
        val height = n
        val needed = width * height * 4
        val rgba = lutUploadBuffer?.takeIf { it.capacity() >= needed }
            ?: ByteBuffer.allocateDirect(needed).order(ByteOrder.nativeOrder()).also { lutUploadBuffer = it }
        rgba.clear()
        for (g in 0 until n) {
            for (b in 0 until n) {
                for (r in 0 until n) {
                    val src = ((b * n + g) * n + r) * 3
                    rgba.put((lut.data[src].coerceIn(0f, 1f) * 255f).toInt().toByte())
                    rgba.put((lut.data[src + 1].coerceIn(0f, 1f) * 255f).toInt().toByte())
                    rgba.put((lut.data[src + 2].coerceIn(0f, 1f) * 255f).toInt().toByte())
                    rgba.put(255.toByte())
                }
            }
        }
        rgba.flip()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, rgba)
        lutSizeUniform = n.toFloat()
    }

    private fun ensureGlInitialized() {
        if (eglDisplay !== EGL14.EGL_NO_DISPLAY) return
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)
        val config = chooseConfig()
        eglContext = EGL14.eglCreateContext(
            eglDisplay,
            config,
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
            0,
        )
        eglSurfaceDummy = EGL14.eglCreatePbufferSurface(
            eglDisplay,
            config,
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
            0,
        )
        EGL14.eglMakeCurrent(eglDisplay, eglSurfaceDummy, eglSurfaceDummy, eglContext)

        program = compileProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        aPositionLoc = GLES20.glGetAttribLocation(program, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
        uTextureLoc = GLES20.glGetUniformLocation(program, "uTexture")
        uLutLoc = GLES20.glGetUniformLocation(program, "uLut")
        uUseLutLoc = GLES20.glGetUniformLocation(program, "uUseLut")
        uLutSizeLoc = GLES20.glGetUniformLocation(program, "uLutSize")
        uMaskTexLoc = GLES20.glGetUniformLocation(program, "uMaskTex")
        uHasMaskLoc = GLES20.glGetUniformLocation(program, "uHasMask")
        uBlurStrengthLoc = GLES20.glGetUniformLocation(program, "uBlurStrength")
        uFocalPointLoc = GLES20.glGetUniformLocation(program, "uFocalPoint")
        uFocusRadiusLoc = GLES20.glGetUniformLocation(program, "uFocusRadius")
        uEdgeSoftnessLoc = GLES20.glGetUniformLocation(program, "uEdgeSoftness")
        uAspectLoc = GLES20.glGetUniformLocation(program, "uAspect")
        uAnamorphicLoc = GLES20.glGetUniformLocation(program, "uAnamorphic")
        uHighlightBoostLoc = GLES20.glGetUniformLocation(program, "uHighlightBoost")
        uEllipticalScaleLoc = GLES20.glGetUniformLocation(program, "uEllipticalScale")
        uBlurStepLoc = GLES20.glGetUniformLocation(program, "uBlurStep")
        uContrastLoc = GLES20.glGetUniformLocation(program, "uContrast")
        uVibranceLoc = GLES20.glGetUniformLocation(program, "uVibrance")

        val tex = IntArray(3)
        GLES20.glGenTextures(3, tex, 0)
        inputTexId = tex[0]
        lutTexId = tex[1]
        maskTexId = tex[2]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, inputTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTexId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun chooseConfig(): EGLConfig {
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        val attrs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE,
        )
        EGL14.eglChooseConfig(eglDisplay, attrs, 0, configs, 0, 1, num, 0)
        return checkNotNull(configs[0]) { "No EGLConfig available for GLES 2.0" }
    }

    private fun compileProgram(vs: String, fs: String): Int {
        val v = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val f = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, v)
            GLES20.glAttachShader(it, f)
            GLES20.glLinkProgram(it)
            val status = IntArray(1)
            GLES20.glGetProgramiv(it, GLES20.GL_LINK_STATUS, status, 0)
            GLES20.glDeleteShader(v)
            GLES20.glDeleteShader(f)
            check(status[0] != 0) { "GL program link failed: ${GLES20.glGetProgramInfoLog(it)}" }
        }
    }

    private fun compileShader(type: Int, src: String): Int = GLES20.glCreateShader(type).also {
        GLES20.glShaderSource(it, src)
        GLES20.glCompileShader(it)
        val status = IntArray(1)
        GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { "GL shader compile failed: ${GLES20.glGetShaderInfoLog(it)}" }
    }

    companion object {
        private val QUAD_VERTICES: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }
        private val QUAD_TEXCOORDS: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply { put(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)); position(0) }

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            varying vec2 vScreenCoord;
            void main() {
                gl_Position = aPosition;
                vScreenCoord = aTexCoord.xy;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            varying vec2 vScreenCoord;
            uniform samplerExternalOES uTexture;
            uniform sampler2D uLut;
            uniform float uUseLut;
            uniform float uLutSize;
            uniform sampler2D uMaskTex;
            uniform float uHasMask;
            uniform float uBlurStrength;
            uniform vec2 uFocalPoint;
            uniform float uFocusRadius;
            uniform float uEdgeSoftness;
            uniform float uAspect;
            uniform float uAnamorphic;
            uniform float uHighlightBoost;
            uniform vec2 uEllipticalScale;
            uniform vec2 uBlurStep;
            uniform float uContrast;
            uniform float uVibrance;

            vec3 applyLut3D(vec3 color) {
                float n = uLutSize;
                float slice = color.b * (n - 1.0);
                float slice0 = floor(slice);
                float slice1 = min(slice0 + 1.0, n - 1.0);
                float f = slice - slice0;
                float invW = 1.0 / (n * n);
                float u0 = (slice0 * n + 0.5 + color.r * (n - 1.0)) * invW;
                float u1 = (slice1 * n + 0.5 + color.r * (n - 1.0)) * invW;
                float v = (0.5 + color.g * (n - 1.0)) / n;
                vec3 c0 = texture2D(uLut, vec2(u0, v)).rgb;
                vec3 c1 = texture2D(uLut, vec2(u1, v)).rgb;
                return mix(c0, c1, f);
            }

            vec3 applyLiveGrading(vec3 c) {
                if (uContrast > 0.01) {
                    vec3 s = c * c * (3.0 - 2.0 * c);
                    c = mix(c, s, uContrast * 0.45);
                }
                if (uVibrance > 0.01) {
                    float luma = dot(c, vec3(0.299, 0.587, 0.114));
                    float mx = max(c.r, max(c.g, c.b));
                    float mn = min(c.r, min(c.g, c.b));
                    float sat = mx - mn;
                    float boost = uVibrance * 0.48 * (1.0 - sat);
                    c = mix(vec3(luma), c, 1.0 + boost);
                }
                return clamp(c, 0.0, 1.0);
            }

            vec3 sampleBokeh(vec2 uv, vec3 center, float coc) {
                // 12-tap golden-angle Vogel disk: creamy cinema bokeh with minimal ALU & texture fetches.
                float rMax = coc;
                vec3 acc = center;
                float wSum = 1.0;
                float goldenAngle = 2.3999632;
                for (int i = 1; i <= 12; i++) {
                    float fi = float(i);
                    float normR = sqrt(fi / 12.0) * rMax;
                    float theta = fi * goldenAngle;
                    vec2 offset = vec2(cos(theta), sin(theta) * uAnamorphic) * uBlurStep * normR;
                    vec2 sampleUv = clamp(uv + offset, vec2(0.001), vec2(0.999));
                    vec3 s = texture2D(uTexture, sampleUv).rgb;
                    float lum = dot(s, vec3(0.299, 0.587, 0.114));
                    float w = 1.0 + uHighlightBoost * (lum * lum * lum) * 3.0;
                    acc += s * w;
                    wSum += w;
                }
                return acc / wSum;
            }

            void main() {
                vec4 src = texture2D(uTexture, vTexCoord);
                vec3 color = src.rgb;
                if (uBlurStrength > 0.01) {
                    float coc;
                    if (uHasMask > 0.5) {
                        // Mask originates from Bitmap row 0 = top; flip Y to match vScreenCoord (0 = bottom).
                        float personProb = texture2D(uMaskTex, vec2(vScreenCoord.x, 1.0 - vScreenCoord.y)).r;
                        coc = (1.0 - smoothstep(0.28, 0.72, personProb)) * uBlurStrength;
                    } else {
                        vec2 d = (vScreenCoord - uFocalPoint) * vec2(uAspect * uEllipticalScale.x, uEllipticalScale.y);
                        float dist = length(d);
                        coc = smoothstep(uFocusRadius, uFocusRadius + uEdgeSoftness, dist) * uBlurStrength;
                    }
                    // Early-out keeps the sharp subject zone at 1 texture fetch (cool GPU & fast FPS).
                    if (coc > 0.02) {
                        vec3 blurred = sampleBokeh(vTexCoord, src.rgb, coc);
                        color = mix(src.rgb, blurred, coc);
                    }
                }
                if (uContrast > 0.01 || uVibrance > 0.01) {
                    color = applyLiveGrading(color);
                }
                vec3 outColor = uUseLut > 0.5 ? applyLut3D(clamp(color, 0.0, 1.0)) : color;
                gl_FragColor = vec4(outColor, src.a);
            }
        """
    }
}
