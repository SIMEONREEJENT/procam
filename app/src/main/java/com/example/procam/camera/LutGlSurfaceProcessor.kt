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

    private val lutRef = AtomicReference<LutConfig?>(null)
    private var lutDirty = false
    private var released = false

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurfaceDummy: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program = 0
    private var inputTexId = 0
    private var lutTexId = 0
    private var lutSizeUniform = 0f

    private var inputSurfaceTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private val outputs = mutableMapOf<SurfaceOutput, OutputTarget>()
    private val texMatrix = FloatArray(16)

    private data class OutputTarget(val surface: Surface, val eglSurface: EGLSurface)

    fun setLut(lut: LutConfig?) {
        lutRef.set(lut)
        glHandler.post { lutDirty = true }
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
            if (inputTexId != 0 || lutTexId != 0) {
                GLES20.glDeleteTextures(2, intArrayOf(inputTexId, lutTexId), 0)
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

    private fun drawFrame() {
        if (released) return
        val st = inputSurfaceTexture ?: return
        EGL14.eglMakeCurrent(eglDisplay, eglSurfaceDummy, eglSurfaceDummy, eglContext)
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)
        if (lutDirty) {
            uploadLutTexture(lutRef.get())
            lutDirty = false
        }
        val activeLut = lutRef.get()
        outputs.forEach { (output, target) ->
            EGL14.eglMakeCurrent(eglDisplay, target.eglSurface, target.eglSurface, eglContext)
            GLES20.glViewport(0, 0, output.size.width, output.size.height)
            GLES20.glUseProgram(program)

            val posLoc = GLES20.glGetAttribLocation(program, "aPosition")
            val texLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, QUAD_VERTICES)
            GLES20.glEnableVertexAttribArray(texLoc)
            GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, QUAD_TEXCOORDS)

            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uTexMatrix"), 1, false, texMatrix, 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uUseLut"), if (activeLut != null && lutSizeUniform >= 2f) 1f else 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uLutSize"), lutSizeUniform)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, inputTexId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTexture"), 0)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uLut"), 1)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            EGL14.eglSwapBuffers(eglDisplay, target.eglSurface)
        }
        EGL14.eglMakeCurrent(eglDisplay, eglSurfaceDummy, eglSurfaceDummy, eglContext)
    }

    private fun uploadLutTexture(lut: LutConfig?) {
        if (lut == null) {
            lutSizeUniform = 0f
            return
        }
        val n = lut.size
        val width = n * n
        val height = n
        val rgba = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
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
        rgba.position(0)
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
        val tex = IntArray(2)
        GLES20.glGenTextures(2, tex, 0)
        inputTexId = tex[0]
        lutTexId = tex[1]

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
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            uniform sampler2D uLut;
            uniform float uUseLut;
            uniform float uLutSize;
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
            void main() {
                vec4 src = texture2D(uTexture, vTexCoord);
                vec3 outColor = uUseLut > 0.5 ? applyLut3D(clamp(src.rgb, 0.0, 1.0)) : src.rgb;
                gl_FragColor = vec4(outColor, src.a);
            }
        """
    }
}
