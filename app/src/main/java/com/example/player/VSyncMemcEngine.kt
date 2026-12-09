package com.example.player

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/**
 * Hardware VSync-Locked MEMC / SVP Swap-Chain Video Engine.
 *
 * Replaces Media3's push-based GlEffect pipeline (whose back-dated intermediate PTS timestamps
 * get dropped or collapsed into a single VSync by VideoFrameReleaseControl + TextureView) with a
 * dedicated high-priority EGL14 + Choreographer render thread driving a hardware SurfaceView directly:
 *
 * - ExoPlayer decodes raw hardware frames into an OES SurfaceTexture at native cadence (24/30/60p).
 * - Our urgent-display render thread captures each decoded frame into a 3-slot GPU texture ring
 *   and computes a 2-stage SVP/MVTools-style Coarse Block-Matching (+-48px) + Fine Sub-Pixel
 *   Structure Tensor + Occlusion flow field ONCE per source frame.
 * - Native hardware Choreographer wakes the EGL thread on EVERY 60 / 90 / 120 / 144 Hz VSync,
 *   renders the exact continuous-phase motion-compensated frame + fused DLSS 4K / FSR Edge / HDR /
 *   Bloom / Motion Blur directly to the SurfaceView EGLSurface, stamps EGLExt.eglPresentationTimeANDROID,
 *   locks LTPO panels via Surface.setFrameRate(CHANGE_FRAME_RATE_ALWAYS), and swaps buffers!
 */
internal class VSyncMemcRenderer(
    private val onDecoderSurfaceReady: (Surface) -> Unit,
    private val onFallbackRequired: (String) -> Unit
) : Choreographer.FrameCallback {

    private data class GlFboSlot(
        val texId: Int,
        val fboId: Int,
        val width: Int,
        val height: Int
    ) {
        fun release() {
            runCatching { GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0) }
            runCatching { GLES20.glDeleteTextures(1, intArrayOf(texId), 0) }
        }
    }

    private class CompiledProgram(
        val programId: Int,
        val posHandle: Int
    ) {
        private val uniformCache = HashMap<String, Int>(24)

        fun uniform(name: String): Int = uniformCache.getOrPut(name) {
            GLES20.glGetUniformLocation(programId, name)
        }

        fun delete() {
            runCatching { GLES20.glDeleteProgram(programId) }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val renderThread = HandlerThread(
        "VSyncMemcRenderThread",
        Process.THREAD_PRIORITY_URGENT_DISPLAY
    )
    private lateinit var renderHandler: Handler

    private val pacer = VSyncPhasePacer()
    private val texMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_COORDS)
            position(0)
        }

    // EGL state (owned exclusively by renderThread)
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var eglPbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglWindowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var activeDisplaySurface: Surface? = null
    private var choreographer: Choreographer? = null
    private var choreographerPosted = false

    // GL programs & textures (owned exclusively by renderThread)
    private var oesCaptureProgram: CompiledProgram? = null
    private var coarseFlowProgram: CompiledProgram? = null
    private var fineFlowProgram: CompiledProgram? = null
    private var presentProgram: CompiledProgram? = null

    private var oesTexId = 0
    private var dummyFlowTexId = 0
    private var oesSurfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null

    private var slotPrev: GlFboSlot? = null
    private var slotCurr: GlFboSlot? = null
    private var slotQueued: GlFboSlot? = null
    private var coarseFlowFbo: GlFboSlot? = null
    private var fineFlowFbo: GlFboSlot? = null
    private var prevFineFlowFbo: GlFboSlot? = null

    private var allocatedVideoW = 0
    private var allocatedVideoH = 0
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var capturedFrameCount = 0
    private var hasPair = false
    private var hasQueuedSlot = false
    private var hasFlowReady = false
    private var hasPrevFlow = false
    private var lastAppliedSurfaceHz = 0f
    private var lastRenderedSnapshot: LiveVideoEnhancementSnapshot? = null
    private var maxGlTextureSize = 4096

    // Live FPS telemetry window (updated every 500ms)
    private var fpsWindowStartNs = 0L
    private var fpsWindowSwapCount = 0
    private var lastPublishedOutputFps = 0
    private var lastChoreographerNs = 0L
    private var smoothedVsyncPeriodNs = 0.0

    // Volatile cross-thread metadata from ExoPlayer / Compose UI
    @Volatile private var videoWidth = 1280
    @Volatile private var videoHeight = 720
    @Volatile private var pixelWidthHeightRatio = 1.0f
    @Volatile private var declaredSourceFps = 24.0f
    /** Refresco REAL medido por Choreographer (lo que el panel está dando ahora). */
    @Volatile private var displayRefreshHz = 60.0f
    /**
     * Máximo refresco físico del panel (Display.supportedModes). Es la capacidad
     * real: el modo activo suele arrancar en 60 Hz aunque el panel sea de 120 Hz.
     * El objetivo de Hz se calcula contra este valor y se pide explícitamente con
     * Surface.setFrameRate + preferredDisplayModeId; sin esto, "120 Hz" nunca
     * cambiaba el modo del panel y todo seguía a 60 Hz.
     */
    @Volatile private var panelMaxRefreshHz = 60.0f
    @Volatile private var isPlaybackPlaying = true
    @Volatile private var isReleased = false

    // Flujo diferido: nunca calcular el campo de movimiento ANTES del swap de un
    // vsync (bloqueaba el tick y tiraba frames a 120 Hz). Se promueve el par,
    // se renderiza/swappea con el flujo anterior y se calcula justo después.
    private var pendingFlowCompute = false
    private var flowComputeEmaMs = 0.0
    private var useCoarseAsFlow = false
    private var lastFrameRateReapplyNs = 0L
    private var transientErrorCount = 0

    fun start() {
        renderThread.start()
        renderHandler = Handler(renderThread.looper)
        renderHandler.post { initEglAndDecoderSurface() }
    }

    fun attachDisplaySurface(surface: Surface, width: Int, height: Int, refreshHz: Float) {
        if (isReleased) return
        // refreshHz = capacidad máxima del panel (supportedModes), no el modo activo.
        panelMaxRefreshHz = refreshHz.coerceIn(30f, 240f)
        if (displayRefreshHz <= 0f) displayRefreshHz = panelMaxRefreshHz
        renderHandler.post {
            if (isReleased) return@post
            surfaceWidth = width.coerceAtLeast(1)
            surfaceHeight = height.coerceAtLeast(1)
            activeDisplaySurface = surface
            recreateWindowSurface(surface)
            applyHardwareSurfaceFrameRate(surface, force = true)
            pacer.requestRedraw()
            ensureChoreographerRunning()
        }
    }

    fun updateSurfaceSize(width: Int, height: Int, refreshHz: Float) {
        if (isReleased) return
        panelMaxRefreshHz = refreshHz.coerceIn(30f, 240f)
        renderHandler.post {
            if (isReleased) return@post
            surfaceWidth = width.coerceAtLeast(1)
            surfaceHeight = height.coerceAtLeast(1)
            // Auto-reparación de la carrera de attach: si el EGL surface aún no
            // existía cuando llegó el primer attach, créalo aquí en vez de
            // quedarse en negro hasta la próxima rotación.
            if (eglWindowSurface == EGL14.EGL_NO_SURFACE) {
                activeDisplaySurface?.let { recreateWindowSurface(it) }
            }
            activeDisplaySurface?.let { applyHardwareSurfaceFrameRate(it, force = false) }
            pacer.requestRedraw()
            ensureChoreographerRunning()
        }
    }

    fun detachDisplaySurface() {
        if (isReleased) return
        renderHandler.post {
            stopChoreographer()
            destroyWindowSurface()
            activeDisplaySurface = null
            lastAppliedSurfaceHz = 0f
        }
    }

    fun updateVideoMetadata(
        width: Int,
        height: Int,
        pixelRatio: Float,
        frameRate: Float
    ) {
        if (width > 0 && height > 0) {
            videoWidth = width
            videoHeight = height
            pixelWidthHeightRatio = if (pixelRatio > 0.1f) pixelRatio else 1.0f
        }
        if (frameRate in 10f..120f) {
            declaredSourceFps = frameRate
        }
        if (isReleased) return
        renderHandler.post {
            if (isReleased) return@post
            oesSurfaceTexture?.setDefaultBufferSize(videoWidth.coerceAtLeast(2), videoHeight.coerceAtLeast(2))
            pacer.setDeclaredSourceFps(declaredSourceFps, LiveVideoEnhancementManager.currentSnapshot().playbackSpeed)
            pacer.requestRedraw()
            ensureChoreographerRunning()
        }
    }

    fun updatePlaybackState(playing: Boolean) {
        isPlaybackPlaying = playing
        if (isReleased) return
        renderHandler.post {
            if (isReleased) return@post
            pacer.requestRedraw()
            ensureChoreographerRunning()
        }
    }

    fun notifyConfigChanged() {
        if (isReleased) return
        renderHandler.post {
            if (isReleased) return@post
            activeDisplaySurface?.let { applyHardwareSurfaceFrameRate(it, force = false) }
            pacer.requestRedraw()
            ensureChoreographerRunning()
        }
    }

    fun release() {
        if (isReleased) return
        isReleased = true
        VSyncMemcTelemetryBus.reset()
        if (::renderHandler.isInitialized) {
            renderHandler.post {
                teardownGlAndEgl()
                renderThread.quitSafely()
            }
        }
    }

    private fun initEglAndDecoderSurface() {
        try {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
                triggerFallback("No se pudo abrir EGLDisplay")
                return
            }
            val version = IntArray(2)
            if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
                triggerFallback("Fallo al inicializar EGL14")
                return
            }
            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 || configs[0] == null
            ) {
                triggerFallback("Sin configuración EGL RGBA8 compatible")
                return
            }
            eglConfig = configs[0]

            val ctxAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                EGL14.EGL_NONE
            )
            eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (eglContext == EGL14.EGL_NO_CONTEXT) {
                triggerFallback("No se pudo crear contexto OpenGL ES")
                return
            }

            val pbufAttribs = intArrayOf(
                EGL14.EGL_WIDTH, 1,
                EGL14.EGL_HEIGHT, 1,
                EGL14.EGL_NONE
            )
            eglPbufferSurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, pbufAttribs, 0)
            if (eglPbufferSurface == EGL14.EGL_NO_SURFACE ||
                !EGL14.eglMakeCurrent(eglDisplay, eglPbufferSurface, eglPbufferSurface, eglContext)
            ) {
                triggerFallback("No se pudo activar superficie EGL base")
                return
            }

            val maxTexArr = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexArr, 0)
            maxGlTextureSize = maxTexArr[0].coerceIn(2048, 8192)

            oesCaptureProgram = compileProgram(
                VSyncMemcShaders.OES_CAPTURE_VERTEX_SHADER,
                VSyncMemcShaders.OES_CAPTURE_FRAGMENT_SHADER
            )
            coarseFlowProgram = compileProgram(
                VSyncMemcShaders.QUAD_VERTEX_SHADER,
                VSyncMemcShaders.MEMC_COARSE_BLOCK_MATCH_FRAGMENT_SHADER
            )
            fineFlowProgram = compileProgram(
                VSyncMemcShaders.QUAD_VERTEX_SHADER,
                VSyncMemcShaders.MEMC_FINE_REFINE_FRAGMENT_SHADER
            )
            presentProgram = compileProgram(
                VSyncMemcShaders.PRESENT_VERTEX_SHADER,
                VSyncMemcShaders.MEMC_VSYNC_PRESENT_FRAGMENT_SHADER
            )

            oesTexId = createOesTexture()
            dummyFlowTexId = createNeutralFlowTexture()

            val st = SurfaceTexture(oesTexId).apply {
                setDefaultBufferSize(videoWidth, videoHeight)
                setOnFrameAvailableListener({ texture ->
                    onDecodedFrameAvailable(texture)
                }, renderHandler)
            }
            oesSurfaceTexture = st
            val decSurface = Surface(st)
            decoderSurface = decSurface
            choreographer = Choreographer.getInstance()

            mainHandler.post {
                if (!isReleased) {
                    onDecoderSurfaceReady(decSurface)
                }
            }
        } catch (t: Throwable) {
            triggerFallback(t.message ?: "Error al iniciar motor VSync MEMC")
        }
    }

    private fun onDecodedFrameAvailable(st: SurfaceTexture) {
        if (isReleased || eglDisplay == EGL14.EGL_NO_DISPLAY || eglContext == EGL14.EGL_NO_CONTEXT) return
        try {
            val activeSurface = if (eglWindowSurface != EGL14.EGL_NO_SURFACE) eglWindowSurface else eglPbufferSurface
            EGL14.eglMakeCurrent(eglDisplay, activeSurface, activeSurface, eglContext)

            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
            val nowNs = System.nanoTime()
            val mediaPtsNs = st.timestamp.takeIf { it > 0L } ?: Long.MIN_VALUE

            ensureRingBuffersAllocated(videoWidth, videoHeight)

            val snap = LiveVideoEnhancementManager.currentSnapshot()
            val immediatePromote = pacer.onSourceFrameArrived(
                arrivalNs = nowNs,
                mediaPtsNs = mediaPtsNs,
                declaredSourceFps = declaredSourceFps,
                playbackSpeed = snap.playbackSpeed
            )

            if (capturedFrameCount == 0) {
                val curr = slotCurr ?: return
                captureOesIntoSlot(curr)
                capturedFrameCount = 1
                hasPair = false
                hasQueuedSlot = false
                hasFlowReady = false
            } else if (capturedFrameCount == 1 || immediatePromote) {
                // Shift current -> prev and capture new frame into current immediately
                val prev = slotPrev ?: return
                val curr = slotCurr ?: return
                slotPrev = curr
                slotCurr = prev
                captureOesIntoSlot(slotCurr!!)
                capturedFrameCount++
                hasPair = true
                hasQueuedSlot = false
                // Diferido post-swap igual que en doFrame: nunca en el hilo de captura.
                pendingFlowCompute = true
            } else {
                // Normal smooth 120Hz cadence: latch newest decoded frame into queued slot
                // without disturbing the currently interpolating (prev -> curr) pair!
                if (hasQueuedSlot) {
                    // Catchup if 2 source frames arrived before a VSync promoted the previous one
                    promoteQueuedSlotOnly()
                    pendingFlowCompute = true
                }
                val queued = slotQueued ?: return
                captureOesIntoSlot(queued)
                capturedFrameCount++
                hasQueuedSlot = true
            }

            ensureChoreographerRunning()
        } catch (t: Throwable) {
            handleTransientError(t.message ?: "Error al capturar cuadro decodificado")
        }
    }

    /**
     * Errores transitorios (un frame raro, una carrera de surface) ya no matan
     * el motor: se reintenta recreando la ventana EGL hasta 3 veces. Solo tras
     * agotar reintentos se cae al fallback — antes, UN error dejaba todo el
     * episodio a 24 fps en el reproductor GL genérico.
     */
    private fun handleTransientError(reason: String) {
        transientErrorCount++
        if (transientErrorCount <= 3) {
            runCatching {
                if (eglWindowSurface == EGL14.EGL_NO_SURFACE) {
                    activeDisplaySurface?.let { recreateWindowSurface(it) }
                }
            }
            pacer.requestRedraw()
            ensureChoreographerRunning()
        } else {
            triggerFallback(reason)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        choreographerPosted = false
        if (isReleased || eglWindowSurface == EGL14.EGL_NO_SURFACE) return

        try {
            if (lastChoreographerNs > 0L) {
                val vsyncDt = frameTimeNanos - lastChoreographerNs
                if (vsyncDt in 3_500_000L..40_000_000L) {
                    smoothedVsyncPeriodNs = if (smoothedVsyncPeriodNs <= 0.0) {
                        vsyncDt.toDouble()
                    } else {
                        smoothedVsyncPeriodNs * 0.85 + vsyncDt * 0.15
                    }
                    val liveDisplayHz = (1_000_000_000.0 / smoothedVsyncPeriodNs).toFloat().coerceIn(30f, 240f)
                    displayRefreshHz = liveDisplayHz
                }
            }
            lastChoreographerNs = frameTimeNanos

            val snap = LiveVideoEnhancementManager.currentSnapshot()
            if (snap !== lastRenderedSnapshot) {
                lastRenderedSnapshot = snap
                pacer.requestRedraw()
                activeDisplaySurface?.let { applyHardwareSurfaceFrameRate(it, force = false) }
            }

            val decision = pacer.onVsyncTick(
                vsyncNs = frameTimeNanos,
                mode = snap.frameInterpolation,
                // Alimentar al pacer con la CAPACIDAD del panel (y el medido):
                // si el panel aún no conmuta de 60 Hz, el objetivo no se capa a
                // 60 para siempre — Choreographer igual marca el ritmo real.
                displayRefreshHz = maxOf(displayRefreshHz, panelMaxRefreshHz),
                isPlaying = isPlaybackPlaying
            )

            if (decision.promoteQueuedFrame && hasQueuedSlot) {
                EGL14.eglMakeCurrent(eglDisplay, eglWindowSurface, eglWindowSurface, eglContext)
                // Solo rotar slots: el flujo se calcula DESPUÉS del swap (abajo).
                // Calcularlo aquí consumía >8.3ms dentro del tick de 120 Hz y
                // garantizaba perder vsyncs (salida real ~60fps aunque el panel
                // estuviera a 120 Hz).
                promoteQueuedSlotOnly()
                pendingFlowCompute = true
            }

            if (decision.shouldRender && capturedFrameCount > 0) {
                EGL14.eglMakeCurrent(eglDisplay, eglWindowSurface, eglWindowSurface, eglContext)
                renderPresentPass(snap, decision.alpha)
                runCatching {
                    EGLExt.eglPresentationTimeANDROID(eglDisplay, eglWindowSurface, frameTimeNanos)
                }
                EGL14.eglSwapBuffers(eglDisplay, eglWindowSurface)
                recordSwapTelemetry(frameTimeNanos, decision)
            }

            // Flujo fuera del camino crítico: este tick ya hizo swap; el nuevo
            // campo estará listo para el siguiente vsync (≤8.3ms a 120 Hz).
            if (pendingFlowCompute && hasPair) {
                pendingFlowCompute = false
                EGL14.eglMakeCurrent(eglDisplay, eglWindowSurface, eglWindowSurface, eglContext)
                computeMotionFieldForActivePair()
            }

            // Si el panel medido no sigue al objetivo (p. ej. objetivo 120 Hz y
            // Choreographer midiendo 60 Hz), re-vota el frame rate: en muchos OEM
            // el voto de Surface.setFrameRate se pierde al cambiar de modo.
            if (frameTimeNanos - lastFrameRateReapplyNs > 500_000_000L &&
                decision.targetOutputHz > displayRefreshHz + 5f
            ) {
                lastFrameRateReapplyNs = frameTimeNanos
                activeDisplaySurface?.let { applyHardwareSurfaceFrameRate(it, force = true) }
            }

            if (!decision.isStillHold || isPlaybackPlaying) {
                ensureChoreographerRunning()
            }
        } catch (t: Throwable) {
            handleTransientError(t.message ?: "Error en renderizado VSync MEMC")
        }
    }

    private fun promoteQueuedSlotOnly() {
        val prev = slotPrev ?: return
        val curr = slotCurr ?: return
        val queued = slotQueued ?: return
        slotPrev = curr
        slotCurr = queued
        slotQueued = prev
        hasQueuedSlot = false
        hasPair = true
    }

    private fun promoteQueuedSlotAndComputeFlow() {
        promoteQueuedSlotOnly()
        computeMotionFieldForActivePair()
    }

    private fun computeMotionFieldForActivePair() {
        val flowStartNs = System.nanoTime()
        val prev = slotPrev ?: return
        val curr = slotCurr ?: return
        val coarse = coarseFlowFbo ?: return
        val fine = fineFlowFbo ?: return
        val prevFine = prevFineFlowFbo ?: return

        // Rotate previous flow history cleanly in O(1) before writing new fine flow
        if (hasFlowReady) {
            fineFlowFbo = prevFine
            prevFineFlowFbo = fine
            hasPrevFlow = true
        }
        val activeFineOut = fineFlowFbo ?: return
        val prevFlowTexId = if (hasPrevFlow) (prevFineFlowFbo?.texId ?: dummyFlowTexId) else dummyFlowTexId

        // Pass B: Coarse Hierarchical Diamond Block-Matching (+-48px)
        val cProg = coarseFlowProgram ?: return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, coarse.fboId)
        GLES20.glViewport(0, 0, coarse.width, coarse.height)
        GLES20.glUseProgram(cProg.programId)
        bindTexture2D(0, prev.texId, cProg.uniform("uTexPrev"))
        bindTexture2D(1, curr.texId, cProg.uniform("uTexCurr"))
        bindTexture2D(2, prevFlowTexId, cProg.uniform("uTexPrevFlow"))
        GLES20.glUniform2f(cProg.uniform("uTexelSize"), 1.0f / curr.width, 1.0f / curr.height)
        GLES20.glUniform1f(cProg.uniform("uHasPrevFlow"), if (hasPrevFlow) 1.0f else 0.0f)
        drawQuad(cProg.posHandle)

        // Presupuesto de tiempo del flujo: si el pase fino anterior ya se pasó
        // del presupuesto de un tick a 120 Hz (8.3ms), este par usa solo el
        // pase grueso (sigue interpolando, algo menos fino) en vez de bloquear
        // el render thread y perder el vsync completo. La telemetría honesta
        // (fps medido) le dice al usuario la verdad.
        val runFinePass = flowComputeEmaMs <= 5.0
        if (!runFinePass) {
            useCoarseAsFlow = true
            hasFlowReady = true
            val coarseMs = (System.nanoTime() - flowStartNs) / 1_000_000.0
            flowComputeEmaMs = if (flowComputeEmaMs <= 0.0) coarseMs else flowComputeEmaMs * 0.85 + coarseMs * 0.15
            return
        }
        useCoarseAsFlow = false

        // Pass C: Fine 2-Stage Sub-Pixel Structure Tensor + Occlusion Verification
        val fProg = fineFlowProgram ?: run {
            useCoarseAsFlow = true
            hasFlowReady = true
            return
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, activeFineOut.fboId)
        GLES20.glViewport(0, 0, activeFineOut.width, activeFineOut.height)
        GLES20.glUseProgram(fProg.programId)
        bindTexture2D(0, prev.texId, fProg.uniform("uTexPrev"))
        bindTexture2D(1, curr.texId, fProg.uniform("uTexCurr"))
        bindTexture2D(2, coarse.texId, fProg.uniform("uTexCoarseFlow"))
        GLES20.glUniform2f(fProg.uniform("uTexelSize"), 1.0f / curr.width, 1.0f / curr.height)
        GLES20.glUniform2f(fProg.uniform("uCoarseTexelSize"), 1.0f / coarse.width, 1.0f / coarse.height)
        drawQuad(fProg.posHandle)

        hasFlowReady = true
        val flowMs = (System.nanoTime() - flowStartNs) / 1_000_000.0
        flowComputeEmaMs = if (flowComputeEmaMs <= 0.0) flowMs else flowComputeEmaMs * 0.85 + flowMs * 0.15
    }

    private fun renderPresentPass(snap: LiveVideoEnhancementSnapshot, alpha: Float) {
        val prog = presentProgram ?: return
        val curr = slotCurr ?: return
        val prev = slotPrev ?: curr
        val fine = fineFlowFbo
        val prevFine = prevFineFlowFbo

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, surfaceWidth.coerceAtLeast(1), surfaceHeight.coerceAtLeast(1))
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val (scaleX, scaleY) = VSyncPhasePacer.computeViewportScale(
            surfaceWidth = surfaceWidth,
            surfaceHeight = surfaceHeight,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            pixelWidthHeightRatio = pixelWidthHeightRatio,
            aspectMode = snap.aspectMode
        )

        GLES20.glUseProgram(prog.programId)
        GLES20.glUniform2f(prog.uniform("uViewportScale"), scaleX, scaleY)

        bindTexture2D(0, prev.texId, prog.uniform("uTexPrev"))
        bindTexture2D(1, curr.texId, prog.uniform("uTexCurr"))
        // Si el pase fino se saltó por presupuesto, el present muestrea el flujo
        // grueso (misma semántica de codificación RG/confianza/A) en vez de un
        // flujo viejo de otro par de frames.
        val activeFlow = if (useCoarseAsFlow) coarseFlowFbo else fine
        bindTexture2D(2, if (hasFlowReady && activeFlow != null) activeFlow.texId else dummyFlowTexId, prog.uniform("uTexFlow"))
        bindTexture2D(3, if (hasPrevFlow && prevFine != null) prevFine.texId else dummyFlowTexId, prog.uniform("uTexPrevFlow"))

        GLES20.glUniform2f(prog.uniform("uTexelSize"), 1.0f / curr.width, 1.0f / curr.height)
        val flowW = (activeFlow?.width ?: 1).coerceAtLeast(1)
        val flowH = (activeFlow?.height ?: 1).coerceAtLeast(1)
        GLES20.glUniform2f(prog.uniform("uFlowTexelSize"), 1.0f / flowW, 1.0f / flowH)
        GLES20.glUniform2f(prog.uniform("uInputSize"), curr.width.toFloat(), curr.height.toFloat())
        GLES20.glUniform1f(prog.uniform("uHasPair"), if (hasPair && hasFlowReady) 1.0f else 0.0f)
        GLES20.glUniform1f(prog.uniform("uHasPrevFlow"), if (hasPrevFlow) 1.0f else 0.0f)
        GLES20.glUniform1f(prog.uniform("uAlpha"), alpha.coerceIn(0.0f, 1.0f))
        GLES20.glUniform1f(prog.uniform("uInterpMethod"), snap.interpolationMethod.shaderId)

        val tuning = snap.tuning.normalized()
        // Fuerza de interpolación en vivo (slider): escala el desplazamiento
        // del flujo al sintetizar. 0 = frame actual limpio, 1 = completo.
        GLES20.glUniform1f(prog.uniform("uWarpStrength"), tuning.interpolationStrength.coerceIn(0f, 1.5f))
        val blurActive = snap.motionBlurMode != MotionBlurMode.OFF
        GLES20.glUniform1f(
            prog.uniform("uFusedBlurIntensity"),
            if (blurActive) (snap.motionBlurMode.intensity * tuning.motionBlurStrength).coerceIn(0f, 1.5f) else 0f
        )
        GLES20.glUniform1f(prog.uniform("uFusedBlurRadius"), snap.motionBlurMode.sampleRadius)

        val baseSharp = when {
            snap.dlssMode != DlssMode.OFF -> snap.dlssMode.sharpness
            snap.dlss4kUpscale -> 0.85f
            else -> 0f
        }
        GLES20.glUniform1f(prog.uniform("uDlssSharpness"), (baseSharp * tuning.dlssSharpness).coerceIn(0f, 1.6f))
        GLES20.glUniform1f(prog.uniform("uUpscaleTech"), snap.upscaleTech.shaderId)
        val dlss4kScale = if (snap.dlss4kUpscale) {
            // Sin piso de 2.0: ese piso activaba la reconstrucción en rejilla
            // incluso a resolución nativa (fuente de pixelado en movimiento).
            (surfaceWidth.toFloat() / curr.width.coerceAtLeast(1)).coerceIn(1.0f, 4.5f)
        } else {
            1.0f
        }
        GLES20.glUniform1f(prog.uniform("uDlss4kScale"), dlss4kScale)
        GLES20.glUniform1f(prog.uniform("uDeblockStrength"), (snap.deblockMode.strength * tuning.deblockStrength).coerceIn(0f, 1.5f))
        GLES20.glUniform1f(prog.uniform("uDebandStrength"), (snap.debandMode.strength * tuning.debandStrength).coerceIn(0f, 1.5f))

        val hdrColor = snap.hdrColorConfig.normalized()
        val hdrActive = snap.hdrMode != HdrMode.OFF
        val hdrContrast = if (hdrActive) snap.hdrMode.contrastBoost else 0f
        val hdrSat = if (hdrActive) {
            // Vibrance y saturación ya no se multiplican hasta recortar: antes
            // (1+0.42·vibrance)·saturación llegaba a 1.75 y quemaba los rojos.
            (1.0f + snap.hdrMode.vibrance * 0.25f) * hdrColor.saturation
        } else {
            1.0f
        }
        val hdrBright = if (hdrActive) hdrColor.brightness else 0f
        GLES20.glUniform1f(prog.uniform("uHdrContrast"), hdrContrast)
        GLES20.glUniform1f(prog.uniform("uHdrSaturation"), hdrSat.coerceIn(0.6f, 1.60f))
        GLES20.glUniform1f(prog.uniform("uHdrBrightness"), hdrBright.coerceIn(-0.20f, 0.20f))
        GLES20.glUniform1f(prog.uniform("uHdrHighlightProtect"), hdrColor.highlightProtection)
        GLES20.glUniform1f(prog.uniform("uHdrToneMapMode"), hdrColor.toneMappingFilter.shaderId.toFloat())
        GLES20.glUniform1f(
            prog.uniform("uHdrDynamicHeadroom"),
            if (hdrColor.dynamicToneMapping) hdrColor.dynamicHeadroomStrength else 0f
        )

        val bloomActive = snap.bloomMode != BloomMode.OFF
        GLES20.glUniform1f(
            prog.uniform("uBloomIntensity"),
            if (bloomActive) (snap.bloomMode.intensity * tuning.bloomIntensity).coerceIn(0f, 1.6f) else 0f
        )
        GLES20.glUniform1f(
            prog.uniform("uBloomThreshold"),
            (snap.bloomMode.threshold + tuning.bloomThresholdOffset).coerceIn(0.35f, 0.95f)
        )
        GLES20.glUniform1f(prog.uniform("uNightWarmth"), tuning.nightWarmth)
        GLES20.glUniform1f(prog.uniform("uBypassPreview"), if (snap.bypassPreview) 1.0f else 0.0f)

        drawQuad(prog.posHandle)
    }

    private fun captureOesIntoSlot(dst: GlFboSlot) {
        val prog = oesCaptureProgram ?: return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dst.fboId)
        GLES20.glViewport(0, 0, dst.width, dst.height)
        GLES20.glUseProgram(prog.programId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glUniform1i(prog.uniform("uOesTex"), 0)
        GLES20.glUniformMatrix4fv(prog.uniform("uTexMatrix"), 1, false, texMatrix, 0)
        drawQuad(prog.posHandle)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
    }

    private fun ensureRingBuffersAllocated(w: Int, h: Int) {
        val targetW = w.coerceIn(64, maxGlTextureSize)
        val targetH = h.coerceIn(64, maxGlTextureSize)
        if (allocatedVideoW == targetW && allocatedVideoH == targetH && slotCurr != null) return

        slotPrev?.release()
        slotCurr?.release()
        slotQueued?.release()
        coarseFlowFbo?.release()
        fineFlowFbo?.release()
        prevFineFlowFbo?.release()

        allocatedVideoW = targetW
        allocatedVideoH = targetH
        capturedFrameCount = 0
        hasPair = false
        hasQueuedSlot = false
        hasFlowReady = false
        hasPrevFlow = false
        pacer.reset()
        pacer.setDeclaredSourceFps(declaredSourceFps, LiveVideoEnhancementManager.currentSnapshot().playbackSpeed)

        slotPrev = createFboSlot(targetW, targetH)
        slotCurr = createFboSlot(targetW, targetH)
        slotQueued = createFboSlot(targetW, targetH)

        // Coarse block-matching at 1/4 res (up to 480x270), fine tensor refine at
        // 1/2 res (up to 800x450): recorte deliberado para que el flujo quepa en
        // el presupuesto de un tick a 120 Hz (8.3ms) en GPUs móviles reales.
        // El flujo se muestrea suavizado por el present, así que perder resolución
        // de flujo se nota mucho menos que perder un vsync entero.
        val coarseW = (targetW / 4).coerceIn(64, 480)
        val coarseH = (targetH / 4).coerceIn(48, 270)
        val fineW = (targetW / 2).coerceIn(96, 800)
        val fineH = (targetH / 2).coerceIn(64, 450)
        coarseFlowFbo = createFboSlot(coarseW, coarseH)
        fineFlowFbo = createFboSlot(fineW, fineH)
        prevFineFlowFbo = createFboSlot(fineW, fineH)
    }

    private fun applyHardwareSurfaceFrameRate(surface: Surface, force: Boolean) {
        if (!surface.isValid) return
        val snap = LiveVideoEnhancementManager.currentSnapshot()
        // Pedir un Hz que el panel puede dar de verdad: capacidad máxima
        // (supportedModes), ajustada a la escalera estándar (120/90/60…).
        val panelHz = if (panelMaxRefreshHz >= 30f) panelMaxRefreshHz else displayRefreshHz
        val desiredHz = VSyncPhasePacer.clampToSupportedHz(
            VSyncPhasePacer.computeDesiredOutputHz(
                mode = snap.frameInterpolation,
                sourceFps = declaredSourceFps,
                displayRefreshHz = panelHz
            ),
            panelHz
        )
        if (!force && kotlin.math.abs(desiredHz - lastAppliedSurfaceHz) < 0.5f) return
        lastAppliedSurfaceHz = desiredHz

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(
                    desiredHz,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ALWAYS
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                surface.setFrameRate(
                    desiredHz,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
                )
            }
        }
    }

    private fun recordSwapTelemetry(nowNs: Long, decision: VSyncStepDecision) {
        if (fpsWindowStartNs == 0L) {
            fpsWindowStartNs = nowNs
            fpsWindowSwapCount = 0
        }
        fpsWindowSwapCount++
        val elapsedNs = nowNs - fpsWindowStartNs
        if (elapsedNs >= 500_000_000L) {
            val measured = ((fpsWindowSwapCount * 1_000_000_000.0) / elapsedNs).roundToInt()
            lastPublishedOutputFps = measured
            fpsWindowStartNs = nowNs
            fpsWindowSwapCount = 0
            VSyncMemcTelemetryBus.update(
                VSyncMemcTelemetry(
                    engineActive = true,
                    measuredOutputFps = measured,
                    measuredSourceFps = decision.sourceFpsEstimate.roundToInt(),
                    displayRefreshHz = displayRefreshHz.roundToInt(),
                    targetOutputFps = decision.targetOutputHz.roundToInt(),
                    usingHardwareSetFrameRate = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                )
            )
        }
    }

    private fun ensureChoreographerRunning() {
        val ch = choreographer ?: return
        if (!choreographerPosted && !isReleased && eglWindowSurface != EGL14.EGL_NO_SURFACE) {
            choreographerPosted = true
            ch.postFrameCallback(this)
        }
    }

    private fun stopChoreographer() {
        if (choreographerPosted) {
            choreographer?.removeFrameCallback(this)
            choreographerPosted = false
        }
    }

    private fun recreateWindowSurface(surface: Surface) {
        destroyWindowSurface()
        if (!surface.isValid || eglDisplay == EGL14.EGL_NO_DISPLAY || eglConfig == null) return
        val attribs = intArrayOf(EGL14.EGL_NONE)
        eglWindowSurface = EGL14.eglCreateWindowSurface(eglDisplay, eglConfig, surface, attribs, 0)
        if (eglWindowSurface == EGL14.EGL_NO_SURFACE) {
            triggerFallback("No se pudo vincular EGLWindowSurface")
            return
        }
        EGL14.eglMakeCurrent(eglDisplay, eglWindowSurface, eglWindowSurface, eglContext)
        // Set swapInterval = 1 so eglSwapBuffers aligns cleanly with every hardware VSync
        runCatching { EGL14.eglSwapInterval(eglDisplay, 1) }
    }

    private fun destroyWindowSurface() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglWindowSurface != EGL14.EGL_NO_SURFACE) {
            if (eglPbufferSurface != EGL14.EGL_NO_SURFACE && eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglMakeCurrent(eglDisplay, eglPbufferSurface, eglPbufferSurface, eglContext)
            }
            EGL14.eglDestroySurface(eglDisplay, eglWindowSurface)
            eglWindowSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private fun teardownGlAndEgl() {
        stopChoreographer()
        runCatching { oesSurfaceTexture?.setOnFrameAvailableListener(null) }
        runCatching { decoderSurface?.release() }
        runCatching { oesSurfaceTexture?.release() }
        decoderSurface = null
        oesSurfaceTexture = null

        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT) {
            val surf = if (eglPbufferSurface != EGL14.EGL_NO_SURFACE) eglPbufferSurface else EGL14.EGL_NO_SURFACE
            runCatching { EGL14.eglMakeCurrent(eglDisplay, surf, surf, eglContext) }
            slotPrev?.release()
            slotCurr?.release()
            slotQueued?.release()
            coarseFlowFbo?.release()
            fineFlowFbo?.release()
            prevFineFlowFbo?.release()
            oesCaptureProgram?.delete()
            coarseFlowProgram?.delete()
            fineFlowProgram?.delete()
            presentProgram?.delete()
            if (oesTexId != 0) runCatching { GLES20.glDeleteTextures(1, intArrayOf(oesTexId), 0) }
            if (dummyFlowTexId != 0) runCatching { GLES20.glDeleteTextures(1, intArrayOf(dummyFlowTexId), 0) }
        }
        destroyWindowSurface()
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            runCatching { EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT) }
            if (eglPbufferSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(eglDisplay, eglPbufferSurface) }
                eglPbufferSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(eglDisplay, eglContext) }
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            runCatching { EGL14.eglTerminate(eglDisplay) }
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }

    private fun triggerFallback(reason: String) {
        if (isReleased) return
        isReleased = true
        VSyncMemcTelemetryBus.reset()
        teardownGlAndEgl()
        renderThread.quitSafely()
        mainHandler.post { onFallbackRequired(reason) }
    }

    private fun bindTexture2D(unit: Int, texId: Int, uniformLoc: Int) {
        if (uniformLoc < 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(uniformLoc, unit)
    }

    private fun drawQuad(posHandle: Int) {
        if (posHandle < 0) return
        quadBuffer.position(0)
        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 4, GLES20.GL_FLOAT, false, 0, quadBuffer)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posHandle)
    }

    private fun createOesTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)
        return id
    }

    private fun createNeutralFlowTexture(): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val id = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val buf = ByteBuffer.allocateDirect(4).apply {
            put(128.toByte()); put(128.toByte()); put(0.toByte()); put(255.toByte())
            flip()
        }
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 1, 1, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return id
    }

    private fun createFboSlot(width: Int, height: Int): GlFboSlot {
        val texIds = IntArray(1)
        GLES20.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, width, height, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)

        val fboIds = IntArray(1)
        GLES20.glGenFramebuffers(1, fboIds, 0)
        val fboId = fboIds[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texId, 0)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        check(status == GLES20.GL_FRAMEBUFFER_COMPLETE) { "FBO incompleto ($status) para ${width}x${height}" }
        return GlFboSlot(texId = texId, fboId = fboId, width = width, height = height)
    }

    private fun compileProgram(vertexSrc: String, fragmentSrc: String): CompiledProgram {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val programId = GLES20.glCreateProgram()
        GLES20.glAttachShader(programId, vs)
        GLES20.glAttachShader(programId, fs)
        GLES20.glLinkProgram(programId)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(programId, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(programId)
            GLES20.glDeleteProgram(programId)
            error("Error al enlazar shader VSync MEMC: $log")
        }
        val posHandle = GLES20.glGetAttribLocation(programId, "aFramePosition")
        return CompiledProgram(programId = programId, posHandle = posHandle)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("Error al compilar shader VSync MEMC: $log")
        }
        return shader
    }

    companion object {
        private val QUAD_COORDS = floatArrayOf(
            -1.0f, -1.0f, 0.0f, 1.0f,
             1.0f, -1.0f, 0.0f, 1.0f,
            -1.0f,  1.0f, 0.0f, 1.0f,
             1.0f,  1.0f, 0.0f, 1.0f
        )
    }
}

/**
 * Hardware SurfaceView hosting [VSyncMemcRenderer] for true VSync-locked 60 / 90 / 120 / 144 FPS
 * playback directly through SurfaceFlinger (bypassing TextureView/HWUI frame drops and Media3
 * VideoFrameReleaseControl PTS rejection).
 */
class VSyncMemcSurfaceView(
    context: Context,
    onDecoderSurfaceReady: (Surface) -> Unit,
    onFallbackRequired: (String) -> Unit
) : SurfaceView(context), SurfaceHolder.Callback {

    private val renderer = VSyncMemcRenderer(
        onDecoderSurfaceReady = onDecoderSurfaceReady,
        onFallbackRequired = onFallbackRequired
    )

    init {
        isFocusable = false
        keepScreenOn = true
        setZOrderMediaOverlay(false)
        holder.addCallback(this)
        renderer.start()
    }

    private fun currentDisplayRefreshHz(): Float {
        return runCatching {
            val d = display ?: return@runCatching 60f
            // Capacidad REAL del panel: máximo de supportedModes. Usar solo
            // display.refreshRate (modo activo, normalmente 60 Hz al arrancar)
            // hacía que el motor creyera que el panel era de 60 Hz y nunca
            // pidiera el modo de 120 Hz.
            val maxSupported = VSyncPhasePacer.maxSupportedRefreshHz(
                d.supportedModes.map { it.refreshRate }
            )
            if (maxSupported > 0f) maxSupported else d.refreshRate.takeIf { it in 30f..240f } ?: 60f
        }.getOrDefault(60f)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val frame = holder.surfaceFrame
        renderer.attachDisplaySurface(
            surface = holder.surface,
            width = frame.width().coerceAtLeast(width.coerceAtLeast(1)),
            height = frame.height().coerceAtLeast(height.coerceAtLeast(1)),
            refreshHz = currentDisplayRefreshHz()
        )
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        renderer.updateSurfaceSize(width, height, currentDisplayRefreshHz())
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        renderer.detachDisplaySurface()
    }

    fun updateVideoMetadata(width: Int, height: Int, pixelRatio: Float, frameRate: Float) {
        renderer.updateVideoMetadata(width, height, pixelRatio, frameRate)
    }

    fun updatePlaybackState(playing: Boolean) {
        renderer.updatePlaybackState(playing)
    }

    fun notifyConfigChanged() {
        renderer.notifyConfigChanged()
    }

    fun releaseEngine() {
        holder.removeCallback(this)
        renderer.release()
    }
}
