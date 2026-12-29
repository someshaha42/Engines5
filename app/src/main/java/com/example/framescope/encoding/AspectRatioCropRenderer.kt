package com.example.framescope.encoding

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware GLES2 surface relay that strictly center-crops incoming VirtualDisplay frames
 * to the configured output aspect ratio (no fill, no fit/letterbox, no stretch) and paces
 * output submissions to the configured frame interval (ms/frame).
 */
class AspectRatioCropRenderer(
    private val outputSurface: Surface,
    private val outputWidth: Int,
    private val outputHeight: Int,
    initialSourceWidth: Int,
    initialSourceHeight: Int,
    initialRotationQuarterTurns: Int = 0,
    frameIntervalMs: Float,
    private val onFatalError: (Throwable) -> Unit
) {
    private val frameIntervalNs: Long = (frameIntervalMs.toDouble() * 1_000_000.0)
        .toLong()
        .coerceAtLeast(1_000_000L)

    private val paused = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)
    private val errorReported = AtomicBoolean(false)

    @Volatile
    private var sourceWidth: Int = initialSourceWidth.coerceAtLeast(16)

    @Volatile
    private var sourceHeight: Int = initialSourceHeight.coerceAtLeast(16)

    @Volatile
    private var rotationQuarterTurns: Int = ((initialRotationQuarterTurns % 4) + 4) % 4

    @Volatile
    private var cropDirty: Boolean = true

    private var renderThread: HandlerThread? = null
    private var renderHandler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var textureId: Int = 0
    private var surfaceTexture: SurfaceTexture? = null
    lateinit var inputSurface: Surface
        private set

    private var programId: Int = 0
    private var aPositionLoc: Int = -1
    private var aTexCoordLoc: Int = -1
    private var uTexMatrixLoc: Int = -1

    private val stMatrix = FloatArray(16)
    private var lastSubmittedTimestampNs: Long = Long.MIN_VALUE

    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_VERTICES.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_VERTICES)
            position(0)
        }

    private val texCoordArray = FloatArray(8)
    private val texCoordBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(texCoordArray.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    fun start() {
        val thread = HandlerThread(
            "CropRenderThread",
            Process.THREAD_PRIORITY_DISPLAY
        ).apply { start() }
        renderThread = thread
        val handler = Handler(thread.looper)
        renderHandler = handler

        val initLatch = CountDownLatch(1)
        var initError: Throwable? = null

        handler.post {
            try {
                initEgl()
                initGlResources()
                updateCropTexCoords(sourceWidth, sourceHeight, rotationQuarterTurns)

                val st = SurfaceTexture(textureId).apply {
                    setDefaultBufferSize(sourceWidth, sourceHeight)
                    setOnFrameAvailableListener({ renderNextFrame() }, handler)
                }
                surfaceTexture = st
                inputSurface = Surface(st)
            } catch (t: Throwable) {
                initError = t
            } finally {
                initLatch.countDown()
            }
        }

        val completed = runCatching { initLatch.await(3_000L, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!completed || initError != null) {
            stop()
            throw (initError ?: IllegalStateException("Crop renderer initialization timed out."))
        }
    }

    fun updateSourceAndRotation(width: Int, height: Int, rotationQuarterTurns: Int) {
        val safeW = if (width >= 16) width else sourceWidth
        val safeH = if (height >= 16) height else sourceHeight
        val normalizedTurns = ((rotationQuarterTurns % 4) + 4) % 4
        if (sourceWidth == safeW && sourceHeight == safeH && this.rotationQuarterTurns == normalizedTurns) {
            return
        }
        val sizeChanged = sourceWidth != safeW || sourceHeight != safeH
        sourceWidth = safeW
        sourceHeight = safeH
        this.rotationQuarterTurns = normalizedTurns
        cropDirty = true
        if (sizeChanged) {
            renderHandler?.post {
                if (!stopped.get()) {
                    runCatching { surfaceTexture?.setDefaultBufferSize(safeW, safeH) }
                }
            }
        }
    }

    fun updateRotation(rotationQuarterTurns: Int) {
        updateSourceAndRotation(sourceWidth, sourceHeight, rotationQuarterTurns)
    }

    fun setPaused(isPaused: Boolean) {
        paused.set(isPaused)
    }

    private fun renderNextFrame() {
        if (stopped.get()) return
        val st = surfaceTexture ?: return
        try {
            st.updateTexImage()
            if (paused.get()) return

            val timestampNs = st.timestamp
            if (lastSubmittedTimestampNs != Long.MIN_VALUE &&
                timestampNs > lastSubmittedTimestampNs &&
                (timestampNs - lastSubmittedTimestampNs) < frameIntervalNs
            ) {
                return
            }

            if (cropDirty) {
                cropDirty = false
                updateCropTexCoords(sourceWidth, sourceHeight, rotationQuarterTurns)
            }

            st.getTransformMatrix(stMatrix)

            GLES20.glViewport(0, 0, outputWidth, outputHeight)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            GLES20.glUseProgram(programId)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)

            vertexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(aPositionLoc)
            GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

            texCoordBuffer.position(0)
            GLES20.glEnableVertexAttribArray(aTexCoordLoc)
            GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

            GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, stMatrix, 0)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(aPositionLoc)
            GLES20.glDisableVertexAttribArray(aTexCoordLoc)

            if (timestampNs > 0L) {
                EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, timestampNs)
                lastSubmittedTimestampNs = timestampNs
            }
            EGL14.eglSwapBuffers(eglDisplay, eglSurface)
        } catch (t: Throwable) {
            if (!stopped.get() && errorReported.compareAndSet(false, true)) {
                onFatalError(t)
            }
        }
    }

    /**
     * Pure center-crop UV calculation with counter-rotation to keep the recorded video
     * strictly locked to the target orientation without following the system sensor,
     * and without filling, fitting, or stretching.
     */
    private fun updateCropTexCoords(srcW: Int, srcH: Int, quarterTurns: Int) {
        val swapAxes = (quarterTurns and 1) == 1
        val effSrcW = if (swapAxes) srcH else srcW
        val effSrcH = if (swapAxes) srcW else srcH

        val srcRatio = effSrcW.toFloat() / effSrcH.toFloat()
        val dstRatio = outputWidth.toFloat() / outputHeight.toFloat()

        val scaleX: Float
        val scaleY: Float
        if (srcRatio > dstRatio) {
            // Source is wider than target -> crop left & right evenly.
            scaleX = (dstRatio / srcRatio).coerceIn(0f, 1f)
            scaleY = 1f
        } else {
            // Source is taller than target -> crop top & bottom evenly.
            scaleX = 1f
            scaleY = (srcRatio / dstRatio).coerceIn(0f, 1f)
        }

        val lxMin = (1f - scaleX) * 0.5f
        val lxMax = lxMin + scaleX
        val lyMin = (1f - scaleY) * 0.5f
        val lyMax = lyMin + scaleY

        fun mapRotated(lx: Float, ly: Float): Pair<Float, Float> = when (quarterTurns) {
            1 -> (1f - ly) to lx
            2 -> (1f - lx) to (1f - ly)
            3 -> ly to (1f - lx)
            else -> lx to ly
        }

        // Matches GL_TRIANGLE_STRIP vertex order: BL, BR, TL, TR
        val (blU, blV) = mapRotated(lxMin, lyMin)
        val (brU, brV) = mapRotated(lxMax, lyMin)
        val (tlU, tlV) = mapRotated(lxMin, lyMax)
        val (trU, trV) = mapRotated(lxMax, lyMax)

        texCoordArray[0] = blU; texCoordArray[1] = blV
        texCoordArray[2] = brU; texCoordArray[3] = brV
        texCoordArray[4] = tlU; texCoordArray[5] = tlV
        texCoordArray[6] = trU; texCoordArray[7] = trV

        texCoordBuffer.position(0)
        texCoordBuffer.put(texCoordArray)
        texCoordBuffer.position(0)
    }

    private fun initEgl() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display." }

        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) {
            "Unable to initialize EGL14."
        }
        eglDisplay = display

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribList, 0, configs, 0, 1, numConfigs, 0) && numConfigs[0] > 0) {
            "Unable to find recordable EGLConfig."
        }
        val config = configs[0] ?: error("EGLConfig was null.")

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        val context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "Unable to create EGL context." }
        eglContext = context

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        val windowSurface = EGL14.eglCreateWindowSurface(display, config, outputSurface, surfaceAttribs, 0)
        check(windowSurface != EGL14.EGL_NO_SURFACE) { "Unable to create EGL window surface." }
        eglSurface = windowSurface

        check(EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)) {
            "Unable to make EGL context current."
        }
    }

    private fun initGlResources() {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)

        val program = GLES20.glCreateProgram()
        check(program != 0) { "glCreateProgram failed." }
        GLES20.glAttachShader(program, vertexShader)
        GLES20.glAttachShader(program, fragmentShader)
        GLES20.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] != GLES20.GL_TRUE) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            error("GL program link failed: $log")
        }

        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)

        programId = program
        aPositionLoc = GLES20.glGetAttribLocation(program, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")

        val textures = IntArray(1)
        GLES20.glGenTextures(1, textures, 0)
        textureId = textures[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR.toFloat())
        GLES20.glTexParameterf(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR.toFloat())
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        check(shader != 0) { "glCreateShader failed for type $type." }
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("GL shader compile failed: $log")
        }
        return shader
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        val handler = renderHandler
        val thread = renderThread
        if (handler != null && thread?.isAlive == true) {
            val latch = CountDownLatch(1)
            val posted = handler.post {
                releaseResources()
                latch.countDown()
            }
            if (posted) {
                runCatching { latch.await(1_500L, TimeUnit.MILLISECONDS) }
            } else {
                releaseResources()
            }
        } else {
            releaseResources()
        }
        thread?.quitSafely()
        renderHandler = null
        renderThread = null
    }

    private fun releaseResources() {
        runCatching { surfaceTexture?.setOnFrameAvailableListener(null) }
        if (::inputSurface.isInitialized) {
            runCatching { inputSurface.release() }
        }
        runCatching { surfaceTexture?.release() }
        surfaceTexture = null

        if (textureId != 0) {
            runCatching { GLES20.glDeleteTextures(1, intArrayOf(textureId), 0) }
            textureId = 0
        }
        if (programId != 0) {
            runCatching { GLES20.glDeleteProgram(programId) }
            programId = 0
        }
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
            }
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(eglDisplay, eglSurface) }
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            runCatching { EGL14.eglReleaseThread() }
            runCatching { EGL14.eglTerminate(eglDisplay) }
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142

        val QUAD_VERTICES = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )

        const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """
    }
}
