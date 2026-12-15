package com.streamnext.app.player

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

    /**
     * Hilo DEDICADO al campo de movimiento, con contexto EGL compartido.
     *
     * Por qué existe: calcular el flujo en el mismo hilo de Choreographer —
     * aunque sea DESPUÉS del swap — retrasa la devolución de llamada del
     * siguiente vsync ~20-25 ms (un pase completo de flujo fácilmente supera
     * los 8.3 ms de 120 Hz). Resultado medido: la salida real se capaba a
     * ~30-37 fps aunque el panel fuera de 120 Hz. Con el cálculo fuera del
     * hilo de render, el tick solo captura/copia (≈1-2 ms), sintetiza y swapea;
     * el flujo del par más reciente llega listo para el vsync siguiente.
     */
    private val flowThread = HandlerThread(
        "VSyncMemcFlowThread",
        Process.THREAD_PRIORITY_URGENT_DISPLAY
    )
    private var flowHandler: Handler? = null
    private var flowEglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var flowPbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    @Volatile private var flowThreadReady = false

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
    private var textureCopyProgram: CompiledProgram? = null
    /** Pass C2: síntesis de movimiento a 1/2 res, separada del presente. */
    private var synthProgram: CompiledProgram? = null
    /**
     * FBO de salida del sintetizador (1/2 res del vídeo). Uno solo: lo escribe y
     * lo consume el mismo tick de vsync, sin rotación. Se recrea con el vídeo.
     */
    private var synthSlot: GlFboSlot? = null

    private var oesTexId = 0
    private var dummyFlowTexId = 0
    private var oesSurfaceTexture: SurfaceTexture? = null
    private var decoderSurface: Surface? = null

    private var slotPrev: GlFboSlot? = null
    private var slotCurr: GlFboSlot? = null
    private var slotQueued: GlFboSlot? = null
    // Instante de captura (System.nanoTime) del frame en cada slot. Viaja con
    // la rotación de slots y ancla la fase del par presentado a la cadencia
    // real de captura, NO al momento en que el flujo termina de calcularse
    // (esa latencia variable era la que hacía vibrar la imagen).
    private var slotPrevCaptureNs = 0L
    private var slotCurrCaptureNs = 0L
    private var slotQueuedCaptureNs = 0L
    // FBOs de flujo: los escribe SOLO flowThread (rotación), el hilo de render
    // únicamente los muestrea → volatile para visibilidad entre hilos.

    /**
     * Anillo de 3 FBOs de flujo (grueso + fino). El hilo de flujo escribe
     * flowXRing[seq % 3] y NUNCA cambia las referencias: el render recibe los
     * IDs de textura ya entregados → sin carreras de referencia entre hilos.
     */
    private val flowCoarseRing = arrayOfNulls<GlFboSlot>(3)
    private val flowFineRing = arrayOfNulls<GlFboSlot>(3)

    /**
     * Doble buffer de pares congelados (snapshots). El present SIEMPRE muestrea
     * el par cuyo flujo ya fue entregado, así que la imagen nunca se sintetiza
     * con el flujo de otro par (esa desalineación era la "vibración").
     */
    private val snapPrevRing = arrayOfNulls<GlFboSlot>(2)
    private val snapCurrRing = arrayOfNulls<GlFboSlot>(2)

    /** Estado del par actualmente presentable (entregado por el hilo de flujo). */
    @Volatile private var presentIdx = 0
    @Volatile private var presentPairSeq = -1
    @Volatile private var hasPresentablePair = false
    @Volatile private var presentFineTexId = 0
    @Volatile private var presentPrevFineTexId = 0
    @Volatile private var presentCoarseTexId = 0
    /** Confianza del flujo de movimiento (0.0 = poco confiable, 1.0 = muy confiable).
     *  Se usa en el shader present como red de seguridad: con confianza sana la
     *  síntesis va completa. Arranca en 1.0 (= confiar) para que, antes de la
     *  primera entrega de flujo, el present no pierda los efectos de imagen. */
    @Volatile private var presentFlowConfidence = 1.0f
    /** Energía de movimiento media del pase grueso (0..1), medida del FBO grueso
     *  (ver [sampleCoarseMotion]). 0 = imagen quieta, 1 = movimiento al límite del
     *  buscador. Decide si el pase fino vale su coste en este frame. */
    @Volatile private var motionVectorVariance: Float = 0.5f
    /** Confianza MEDIA del flujo (0..1) medida en el mismo readback. Es la que
     *  recibe el shader de present como red de seguridad: con confianza sana la
     *  síntesis va completa; solo si el flujo es poco fiable funde con el frame
     *  real sin deformar. Arranca en 1.0 (= confiar) para que, antes de la
     *  primera medición, el present se comporte igual que sin esta cláusula. */
    @Volatile private var flowConfidenceEma: Float = 1.0f
    @Volatile private var presentUseCoarseAsFlow = false
    /** Tamaño real del FBO de flujo entregado (para uFlowTexelSize exacto). */
    @Volatile private var presentFlowWidth = 0
    @Volatile private var presentFlowHeight = 0

    private var allocatedVideoW = 0
    private var allocatedVideoH = 0
    private var maxGlTextureSize = 4096
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var capturedFrameCount = 0
    private var hasPair = false
    private var hasQueuedSlot = false
    @Volatile private var hasPrevFlow = false
    private var lastAppliedSurfaceHz = 0f
    private var lastRenderedSnapshot: LiveVideoEnhancementSnapshot? = null
    private var lastPublishedOutputFps = 0
    private var fpsWindowStartNs = 0L
    private var fpsWindowSwapCount = 0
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
    /** Todos los modos del panel (Display.supportedModes), para pedir el modo
     *  real correcto según el objetivo — no una escalera fija supuesta. */
    @Volatile private var supportedRefreshRates: List<Float> = emptyList()
    @Volatile private var isPlaybackPlaying = true
    @Volatile private var isReleased = false

    // Estado del flujo (el cálculo vive en flowThread; el render solo consume).
    // flowComputeEmaMs se escribe en el hilo de render (al recibir la entrega) y
    // se lee en el hilo de flujo (decisión fino vs grueso).
    @Volatile private var flowComputeEmaMs = 0.0
    @Volatile private var flowJobSeq = 0
    /**
     * Alpha propio del motor, anclado a la CAPTURA del frame curr del par
     * presentado (+1 periodo de retardo de playout, ver
     * [VSyncPhasePacer.scheduledPairStartNs]). El pacer sigue marcando la
     * cadencia de salida, pero su fase se resetea al rotar slots — y las
     * rotaciones ocurren también desde el hilo de decodificación —, así que
     * esa fase dejaba de corresponder al par mostrado. Anclar el inicio a la
     * entrega del flujo tampoco servía: la latencia variable del cálculo
     * (3-20 ms) retrocedía el movimiento en cada par. Este alpha corresponde
     * siempre al par que se está sintetizando y a su posición temporal real.
     */
    @Volatile private var presentPairStartNs = 0L
    @Volatile private var presentPairPeriodNs = 0L
    private var lastFrameRateReapplyNs = 0L
    private var transientErrorCount = 0

    fun start() {
        renderThread.start()
        renderHandler = Handler(renderThread.looper)
        flowThread.start()
        flowHandler = Handler(flowThread.looper)
        renderHandler.post { initEglAndDecoderSurface() }
    }

    fun updateSupportedRefreshRates(rates: List<Float>) {
        val clean = rates.filter { it in 30f..240f }.distinct()
        if (clean.isNotEmpty()) {
            supportedRefreshRates = clean
            panelMaxRefreshHz = clean.max()
        }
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
            synthProgram = compileProgram(
                VSyncMemcShaders.QUAD_VERTEX_SHADER,
                VSyncMemcShaders.MEMC_SYNTH_FRAGMENT_SHADER
            )
            textureCopyProgram = compileProgram(
                VSyncMemcShaders.TEXTURE_COPY_VERTEX_SHADER,
                VSyncMemcShaders.TEXTURE_COPY_FRAGMENT_SHADER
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

            // Contexto EGL compartido del hilo de flujo (cálculo fuera de vsync).
            flowHandler?.post { initFlowContext() }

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
                slotCurrCaptureNs = nowNs
                capturedFrameCount = 1
                hasPair = false
                hasQueuedSlot = false
            } else if (capturedFrameCount == 1 || immediatePromote) {
                // Shift current -> prev and capture new frame into current immediately
                val prev = slotPrev ?: return
                val curr = slotCurr ?: return
                slotPrev = curr
                slotCurr = prev
                slotPrevCaptureNs = slotCurrCaptureNs
                captureOesIntoSlot(slotCurr!!)
                slotCurrCaptureNs = nowNs
                capturedFrameCount++
                hasPair = true
                hasQueuedSlot = false
                // El flujo se lanza al hilo dedicado (2 draws de copia ≈1-2 ms aquí).
                postFlowJob()
            } else {
                // Normal smooth 120Hz cadence: latch newest decoded frame into queued slot
                // without disturbing the currently interpolating (prev -> curr) pair!
                if (hasQueuedSlot) {
                    // Catchup if 2 source frames arrived before a VSync promoted the previous one
                    promoteQueuedSlotOnly()
                    postFlowJob()
                }
                val queued = slotQueued ?: return
                captureOesIntoSlot(queued)
                slotQueuedCaptureNs = nowNs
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
                // Rotar + lanzar el flujo al hilo dedicado: capturar/copiar cuesta
                // ~1-2 ms, NUNCA los 20-25 ms del cálculo completo que capaba la
                // salida real a ~30 fps bloqueando el siguiente vsync.
                promoteQueuedSlotOnly()
                postFlowJob()
            }

            if (decision.shouldRender && capturedFrameCount > 0) {
                EGL14.eglMakeCurrent(eglDisplay, eglWindowSurface, eglWindowSurface, eglContext)
                // Alpha propio del motor: fase DENTRO del intervalo del par que
                // realmente se está sintetizando. Si se usara la fase del pacer,
                // cualquier rotación desde el hilo de decodificación la
                // desincronizaría del par → oscilación de la imagen.
                val engineAlpha = computeEngineAlpha(frameTimeNanos)
                renderPresentPass(snap, engineAlpha)
                runCatching {
                    EGLExt.eglPresentationTimeANDROID(eglDisplay, eglWindowSurface, frameTimeNanos)
                }
                EGL14.eglSwapBuffers(eglDisplay, eglWindowSurface)
                recordSwapTelemetry(frameTimeNanos, decision)
            }

            // Nada de flujo aquí: ya vive en flowThread. Este tick terminó tras el swap.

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
        // Los instantes de captura rotan junto con sus frames.
        val prevCapture = slotPrevCaptureNs
        slotPrevCaptureNs = slotCurrCaptureNs
        slotCurrCaptureNs = slotQueuedCaptureNs
        slotQueuedCaptureNs = prevCapture
        hasQueuedSlot = false
        hasPair = true
    }

    /**
     * Lanza el cálculo del campo de movimiento para el par activo (prev -> curr)
     * en el hilo dedicado. Se llama SOLO desde el hilo de render (promoción).
     *
     * 1. Congela el par en snapshots (2 draws ≈1-2 ms con el contexto de render):
     *    el hilo de render puede rotar/sobrescribir los slots inmediatamente tras
     *    esta llamada sin ninguna carrera con el hilo de flujo.
     * 2. Encola el trabajo; si el hilo de flujo no está disponible (contexto
     *    compartido no soportado), cae a calcular inline como último recurso.
     */
    private fun postFlowJob() {
        val prev = slotPrev ?: return
        val curr = slotCurr ?: return
        if (!hasPair) return
        val handler = flowHandler ?: return

        // Escribir en el buffer que NO está presentándose ahora mismo.
        val writeIdx = 1 - presentIdx
        val snapPrev = snapPrevRing[writeIdx] ?: return
        val snapCurr = snapCurrRing[writeIdx] ?: return

        copySlotToSnapshot(prev, snapPrev)
        copySlotToSnapshot(curr, snapCurr)

        val seq = ++flowJobSeq
        // Captura del frame "curr" de ESTE par: el alpha se anclará a ella
        // (curr + 1 periodo), no al instante en que el flujo esté listo.
        val pairCurrCaptureNs = slotCurrCaptureNs

        if (!flowThreadReady || flowEglContext == EGL14.EGL_NO_CONTEXT) {
            // Sin hilo compartido: calcular en línea y entregar (mismo hilo).
            runFlowPassesInline(seq, writeIdx, pairCurrCaptureNs)
            return
        }

        // Un solo trabajo en cola: el par más reciente es el único que importa.
        handler.removeCallbacksAndMessages(null)
        handler.post {
            if (isReleased || seq != flowJobSeq) return@post
            runFlowPassesOnFlowThread(seq, writeIdx, pairCurrCaptureNs)
        }
    }

    private fun copySlotToSnapshot(src: GlFboSlot, dst: GlFboSlot) {
        val prog = textureCopyProgram ?: return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dst.fboId)
        GLES20.glViewport(0, 0, dst.width, dst.height)
        GLES20.glUseProgram(prog.programId)
        bindTexture2D(0, src.texId, prog.uniform("uTexSrc"))
        drawQuad(prog.posHandle)
    }

    /** Crea el contexto EGL compartido y el pbuffer mínimo del hilo de flujo. */
    private fun initFlowContext() {
        try {
            val cfg = eglConfig ?: run { flowThreadReady = false; return }
            val ctxAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                EGL14.EGL_NONE
            )
            // Comparte texturas/FBOs con el contexto de render (mismo display).
            flowEglContext = EGL14.eglCreateContext(eglDisplay, cfg, eglContext, ctxAttribs, 0)
            if (flowEglContext == EGL14.EGL_NO_CONTEXT) {
                flowThreadReady = false
                return
            }
            val pbufAttribs = intArrayOf(
                EGL14.EGL_WIDTH, 8,
                EGL14.EGL_HEIGHT, 8,
                EGL14.EGL_NONE
            )
            flowPbufferSurface = EGL14.eglCreatePbufferSurface(eglDisplay, cfg, pbufAttribs, 0)
            if (flowPbufferSurface == EGL14.EGL_NO_SURFACE ||
                !EGL14.eglMakeCurrent(eglDisplay, flowPbufferSurface, flowPbufferSurface, flowEglContext)
            ) {
                flowThreadReady = false
                return
            }
            flowThreadReady = true
        } catch (t: Throwable) {
            flowThreadReady = false
        }
    }

    /**
     * Cuerpo del cálculo de flujo, ejecutado en [flowThread] sobre los snapshots.
     * Escribe en los FBOs de flujo (objetos compartidos: solo este hilo escribe,
     * el de render únicamente los muestrea) y entrega el resultado al render.
     */
    /**
     * Cuerpo del cálculo de flujo, ejecutado en [flowThread] sobre los snapshots.
     * Escribe en las entradas [seq % 3] del anillo (nunca cambia referencias) y
     * entrega los IDs resultantes al hilo de render.
     */
    private fun runFlowPassesOnFlowThread(seq: Int, snapIdx: Int, pairCurrCaptureNs: Long) {
        val flowStartNs = System.nanoTime()
        val prev = snapPrevRing[snapIdx] ?: return
        val curr = snapCurrRing[snapIdx] ?: return
        val coarse = flowCoarseRing[seq % 3] ?: return
        val fine = flowFineRing[seq % 3] ?: return
        val prevFine = flowFineRing[(seq + 2) % 3] ?: return
        if (isReleased) return

        if (flowPbufferSurface != EGL14.EGL_NO_SURFACE && flowEglContext != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(eglDisplay, flowPbufferSurface, flowPbufferSurface, flowEglContext)
        }

        val prevFlowTexId = if (presentPairSeq >= 0 && seq >= 1) {
            (flowFineRing[(seq + 2) % 3]?.texId ?: dummyFlowTexId)
        } else {
            dummyFlowTexId
        }

        // Pass B: Coarse Hierarchical Diamond Block-Matching (+-48px)
        val cProg = coarseFlowProgram ?: return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, coarse.fboId)
        GLES20.glViewport(0, 0, coarse.width, coarse.height)
        GLES20.glUseProgram(cProg.programId)
        bindTexture2D(0, prev.texId, cProg.uniform("uTexPrev"))
        bindTexture2D(1, curr.texId, cProg.uniform("uTexCurr"))
        bindTexture2D(2, prevFlowTexId, cProg.uniform("uTexPrevFlow"))
        GLES20.glUniform2f(cProg.uniform("uTexelSize"), 1.0f / curr.width, 1.0f / curr.height)
        GLES20.glUniform1f(cProg.uniform("uHasPrevFlow"), if (presentPairSeq >= 0 && seq >= 1) 1.0f else 0.0f)
        drawQuad(cProg.posHandle)

        // --- Señal de movimiento REAL del pase grueso (sin shaders extra) ---
        // El pase grueso ya escribe su resultado en RGBA8: rg = velocidad
        // (0.5 = quieto) y b = confianza del bloque. Leer ese FBO pequeño
        // (máx. 480x270 ≈ 0.5 MB) da dos métricas de contenido de verdad, sin
        // un solo shader nuevo: energía de movimiento y confianza media.
        // Se mide 1 de cada MOTION_SAMPLE_EVERY pares (la señal no necesita ser
        // por-frame) y con buffer reutilizado → cero alloc por frame.
        if (seq % MOTION_SAMPLE_EVERY == 0) {
            sampleCoarseMotion(coarse)
        }

        // Presupuesto: con el flujo FUERA del hilo de vsync, el presupuesto real
        // es lo que tarda el frame fuente en llegar (8-42 ms). Si el pase fino
        // no cupo, se degrada a grueso (sigue interpolando) en vez de retrasar
        // la cadencia. La EMA se actualiza en el hilo de render (un solo escritor).
        // 12 ms (antes 5): el EMA mide sumisión CPU en el hilo de flujo, no el
        // tiempo GPU, y con 5 ms casi todo caía a coarse-only — flujo a 1/4 res
        // deformando follaje/detalle fino = barrido en los frames interpolados
        // (confirmado en captura del usuario). El ancla de fase por captura
        // absorbe entregas tardías sin invertir el movimiento, así que cabe
        // pagar el pase fino más seguido.
        // Umbral adaptativo por energía de movimiento REAL del pase grueso:
        // escenas con movimiento complejo (acción, follaje, paneos) reciben el
        // pase fino porque el grueso deforma su detalle; escenas simples
        // (fondo, cabeza hablante) se quedan en el grueso y ahorran GPU.
        // motionVectorVariance (0..1) lo mide sampleCoarseMotion; 0.5 por
        // defecto = el umbral histórico de 9 ms hasta que haya datos.
        val motionVarianceLocal = motionVectorVariance.coerceIn(0f, 1f)
        val adaptiveFineThreshold = (6.0 + 6.0 * motionVarianceLocal).coerceIn(6.0, 12.0)
        val runFinePass = flowComputeEmaMs <= adaptiveFineThreshold
        if (!runFinePass) {
            deliverFlowResultToRender(seq, snapIdx, true, (System.nanoTime() - flowStartNs) / 1_000_000.0, pairCurrCaptureNs)
            return
        }

        // Pass C: Fine 2-Stage Sub-Pixel Structure Tensor + Occlusion Verification
        val fProg = fineFlowProgram ?: run {
            deliverFlowResultToRender(seq, snapIdx, true, (System.nanoTime() - flowStartNs) / 1_000_000.0, pairCurrCaptureNs)
            return
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fine.fboId)
        GLES20.glViewport(0, 0, fine.width, fine.height)
        GLES20.glUseProgram(fProg.programId)
        bindTexture2D(0, prev.texId, fProg.uniform("uTexPrev"))
        bindTexture2D(1, curr.texId, fProg.uniform("uTexCurr"))
        bindTexture2D(2, coarse.texId, fProg.uniform("uTexCoarseFlow"))
        GLES20.glUniform2f(fProg.uniform("uTexelSize"), 1.0f / curr.width, 1.0f / curr.height)
        GLES20.glUniform2f(fProg.uniform("uCoarseTexelSize"), 1.0f / coarse.width, 1.0f / coarse.height)
        drawQuad(fProg.posHandle)

        deliverFlowResultToRender(seq, snapIdx, false, (System.nanoTime() - flowStartNs) / 1_000_000.0, pairCurrCaptureNs)
    }

    /** Igual que [runFlowPassesOnFlowThread] pero en el hilo de render (sin contexto compartido). */
    private fun runFlowPassesInline(seq: Int, snapIdx: Int, pairCurrCaptureNs: Long) {
        val flowStartNs = System.nanoTime()
        val prev = snapPrevRing[snapIdx] ?: return
        val curr = snapCurrRing[snapIdx] ?: return
        val coarse = flowCoarseRing[seq % 3] ?: return
        val fine = flowFineRing[seq % 3] ?: return
        if (isReleased) return

        val prevFlowTexId = if (presentPairSeq >= 0 && seq >= 1) {
            (flowFineRing[(seq + 2) % 3]?.texId ?: dummyFlowTexId)
        } else {
            dummyFlowTexId
        }
        val cProg = coarseFlowProgram ?: return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, coarse.fboId)
        GLES20.glViewport(0, 0, coarse.width, coarse.height)
        GLES20.glUseProgram(cProg.programId)
        bindTexture2D(0, prev.texId, cProg.uniform("uTexPrev"))
        bindTexture2D(1, curr.texId, cProg.uniform("uTexCurr"))
        bindTexture2D(2, prevFlowTexId, cProg.uniform("uTexPrevFlow"))
        GLES20.glUniform2f(cProg.uniform("uTexelSize"), 1.0f / curr.width, 1.0f / curr.height)
        GLES20.glUniform1f(cProg.uniform("uHasPrevFlow"), if (presentPairSeq >= 0 && seq >= 1) 1.0f else 0.0f)
        drawQuad(cProg.posHandle)

        // Umbral adaptativo por energía de movimiento REAL del pase grueso (ver
        // runFlowPassesOnFlowThread): movimiento complejo → pase fino; escenas
        // simples → solo grueso, ahorrando GPU.
        val motionVarianceLocal = motionVectorVariance.coerceIn(0f, 1f)
        val adaptiveFineThreshold = (6.0 + 6.0 * motionVarianceLocal).coerceIn(6.0, 12.0)
        val runFinePass = flowComputeEmaMs <= adaptiveFineThreshold
        if (!runFinePass) {
            deliverFlowResultToRender(seq, snapIdx, true, (System.nanoTime() - flowStartNs) / 1_000_000.0, pairCurrCaptureNs)
            return
        }
        val fProg = fineFlowProgram ?: run {
            deliverFlowResultToRender(seq, snapIdx, true, (System.nanoTime() - flowStartNs) / 1_000_000.0, pairCurrCaptureNs)
            return
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fine.fboId)
        GLES20.glViewport(0, 0, fine.width, fine.height)
        GLES20.glUseProgram(fProg.programId)
        bindTexture2D(0, prev.texId, fProg.uniform("uTexPrev"))
        bindTexture2D(1, curr.texId, fProg.uniform("uTexCurr"))
        bindTexture2D(2, coarse.texId, fProg.uniform("uTexCoarseFlow"))
        GLES20.glUniform2f(fProg.uniform("uTexelSize"), 1.0f / curr.width, 1.0f / curr.height)
        GLES20.glUniform2f(fProg.uniform("uCoarseTexelSize"), 1.0f / coarse.width, 1.0f / coarse.height)
        drawQuad(fProg.posHandle)
        deliverFlowResultToRender(seq, snapIdx, false, (System.nanoTime() - flowStartNs) / 1_000_000.0, pairCurrCaptureNs)
    }

    /**
     * Entrega el flujo del par [seq] al hilo de render. Es MONÓTONA: si el par
     * ya presentado es más nuevo (entregas fuera de orden), se descarta, así la
     * imagen nunca retrocede. El present solo sintetiza con el flujo de su par.
     */
    /**
     * Fase [0..1] dentro del intervalo del par presentado. Anclada a la entrega
     * del flujo (no a la rotación de slots), con periodo adaptado al ritmo real
     * de entregas: así el contenido NUNCA retrocede ni oscila, y si el flujo
     * tarda más que el frame fuente, la imagen simplemente se mantiene (congelada
     * unos ms) en lugar de saltar hacia adelante o hacia atrás.
     */
    private fun computeEngineAlpha(vsyncNs: Long): Float {
        val startNs = presentPairStartNs
        if (startNs <= 0L) return 1.0f
        val periodNs = if (presentPairPeriodNs > 0L) presentPairPeriodNs.toDouble()
        else pacer.currentSourcePeriodNs()
        val elapsed = (vsyncNs - startNs).coerceAtLeast(0L)
        return (elapsed / periodNs).toFloat().coerceIn(0.0f, 1.0f)
    }

    private fun deliverFlowResultToRender(
        seq: Int,
        snapIdx: Int,
        coarseOnly: Boolean,
        elapsedMs: Double,
        pairCurrCaptureNs: Long
    ) {
        val fine = flowFineRing[seq % 3] ?: return
        val coarse = flowCoarseRing[seq % 3] ?: return
        val prevFine = flowFineRing[(seq + 2) % 3]
        val fineTexId = fine.texId
        val coarseTexId = coarse.texId
        val prevFineTexId = prevFine?.texId ?: dummyFlowTexId
        val flowWidth = if (coarseOnly) coarse.width else fine.width
        val flowHeight = if (coarseOnly) coarse.height else fine.height
        val render = renderHandler
        render.post {
            if (isReleased) return@post
            flowComputeEmaMs = if (flowComputeEmaMs <= 0.0) elapsedMs else flowComputeEmaMs * 0.85 + elapsedMs * 0.15
            if (seq <= presentPairSeq) return@post
            val nowNs = System.nanoTime()
            // Ancla de fase en la CAPTURA del frame curr del par (+1 periodo
            // de retardo de playout), calculada por el pacer. Antes el inicio
            // se fijaba en el instante de ESTA entrega: cada par retrocedía
            // la latencia variable del flujo (3-20 ms) y el movimiento
            // oscilaba hacia atrás en cada frame fuente. Ahora, si el flujo
            // llega tarde, el alpha salta a su posición temporal correcta
            // (hacia adelante, nunca hacia atrás) y la cadencia media no se
            // altera. El periodo sale del pacer (EMA con snap a fps
            // canónicos), no del intervalo entre entregas, que incluye el
            // jitter del cálculo de flujo.
            val periodNs = pacer.currentSourcePeriodNs().toLong()
            presentPairStartNs = VSyncPhasePacer.scheduledPairStartNs(
                pairCurrCaptureNs = pairCurrCaptureNs,
                sourcePeriodNs = periodNs,
                previousStartNs = presentPairStartNs,
                nowNs = nowNs
            )
            presentPairPeriodNs = periodNs.coerceIn(8_000_000L, 125_000_000L)
            presentIdx = snapIdx
            presentPairSeq = seq
            hasPresentablePair = true
            presentFineTexId = fineTexId
            presentPrevFineTexId = prevFineTexId
            presentCoarseTexId = coarseTexId
            presentUseCoarseAsFlow = coarseOnly
            // Confianza MEDIA del flujo medida en el FBO grueso. Con confianza sana el
            // present sintetiza completo; si el flujo es poco fiable, el shader
            // funde con el frame real sin deformar (ver PRESENT_FRAGMENT_SHADER).
            presentFlowConfidence = flowConfidenceEma.coerceIn(0.0f, 1.0f)
            presentFlowWidth = flowWidth
            presentFlowHeight = flowHeight
        }
    }

    /**
     * Buffer reutilizado del readback del FBO grueso (RGBA8, máx. 480x270).
     * Solo lo usan [runFlowPassesOnFlowThread] y [runFlowPassesInline], que nunca
     * se solapan: el trabajo de flujo se manda a UN único hilo.
     */
    private var motionSampleBuf: ByteBuffer? = null
    private var motionSampleBufBytes = 0

    /**
     * Mide el movimiento del par actual leyendo el FBO del pase grueso.
     *
     * El shader grueso escribe su salida en RGBA8:
     *   rg = velocidad (0.5 = quieto, 1.0 = COARSE_MAX_VEL_PX)
     *   b  = confianza del bloque (0..1)
     *   a  = 0
     *
     * De ahí salen las dos métricas que necesita el motor, ambas EMAs:
     *   - [motionVectorVariance]: energía de movimiento media normalizada (0..1)
     *   - [flowConfidenceEma]: confianza media del flujo (0..1)
     *
     * Si el readback falla se mantienen los valores anteriores: el motor degrada
     * al comportamiento de referencia (umbral fijo, confianza plena).
     *
     * Debe llamarse con el FBO `coarse` aún bindeado (justo tras su draw).
     */
    private fun sampleCoarseMotion(coarse: GlFboSlot) {
        val needed = coarse.width * coarse.height * 4
        val buf = motionSampleBuf?.takeIf { motionSampleBufBytes >= needed }
            ?: ByteBuffer.allocateDirect(needed).order(ByteOrder.nativeOrder()).also {
                motionSampleBuf = it
                motionSampleBufBytes = needed
            }
        buf.clear()
        GLES20.glReadPixels(
            0, 0, coarse.width, coarse.height,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf
        )
        if (GLES20.glGetError() != GLES20.GL_NO_ERROR) return
        buf.position(0)

        val w = coarse.width
        val h = coarse.height
        val stride = MOTION_SAMPLE_STRIDE
        val limit = buf.limit()
        var energySum = 0.0
        var confSum = 0.0
        var samples = 0
        var y = 0
        outer@ while (y < h) {
            var x = 0
            while (x < w) {
                val i = (y * w + x) * 4
                if (i + 3 >= limit) break@outer
                val dx = ((buf.get(i).toInt() and 0xFF) - 128) / 128.0
                val dy = ((buf.get(i + 1).toInt() and 0xFF) - 128) / 128.0
                // Magnitud en píxeles; la diagonal máxima es max*raíz(2).
                val magPx = kotlin.math.sqrt(dx * dx + dy * dy) * COARSE_MAX_VEL_PX
                energySum += minOf(1.0, magPx / (COARSE_MAX_VEL_PX * 1.4142135))
                confSum += (buf.get(i + 2).toInt() and 0xFF) / 255.0
                samples++
                x += stride
            }
            y += stride
        }
        if (samples == 0) return

        val energy = (energySum / samples).toFloat().coerceIn(0f, 1f)
        val confidence = (confSum / samples).toFloat().coerceIn(0f, 1f)
        motionVectorVariance += (energy - motionVectorVariance) * MOTION_EMA_NEW_WEIGHT
        flowConfidenceEma += (confidence - flowConfidenceEma) * MOTION_EMA_NEW_WEIGHT
    }

    /**
     * Pass C2 — SÍNTESIS de movimiento, separada de la presentación.
     *
     * Escribe en [synthSlot] (1/2 res) la imagen interpolada del par entregado
     * con la fase `shapedAlpha`. El pass de presente la consume como textura base.
     *
     * Debe correr en el hilo de render con prev/curr/flow aún bindeados como
     * texturas (los mismos IDs que usa el presente) y ANTES de abrir la ventana.
     */
    private fun synthesizeMotionPass(
        prev: GlFboSlot,
        curr: GlFboSlot,
        flowTexId: Int,
        prevFlowTexId: Int,
        useAlignedPair: Boolean,
        shapedAlpha: Float,
        interpMethodId: Float,
        warpStrength: Float,
        shutterAngle: Float,
        bypassPreview: Boolean
    ) {
        val prog = synthProgram ?: return
        val dst = synthSlot ?: return

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, dst.fboId)
        GLES20.glViewport(0, 0, dst.width, dst.height)
        GLES20.glUseProgram(prog.programId)

        bindTexture2D(0, prev.texId, prog.uniform("uTexPrev"))
        bindTexture2D(1, curr.texId, prog.uniform("uTexCurr"))
        // Flujo entregado para ESTE par (o textura neutra si aún no hay).
        bindTexture2D(
            2,
            if (useAlignedPair && flowTexId != 0) flowTexId else dummyFlowTexId,
            prog.uniform("uTexFlow")
        )
        bindTexture2D(
            3,
            if (useAlignedPair && prevFlowTexId != 0) prevFlowTexId else dummyFlowTexId,
            prog.uniform("uTexPrevFlow")
        )

        GLES20.glUniform2f(prog.uniform("uTexelSize"), 1.0f / curr.width, 1.0f / curr.height)
        GLES20.glUniform2f(
            prog.uniform("uFlowTexelSize"),
            1.0f / presentFlowWidth.coerceAtLeast(1),
            1.0f / presentFlowHeight.coerceAtLeast(1)
        )
        GLES20.glUniform1f(prog.uniform("uHasPair"), if (useAlignedPair) 1.0f else 0.0f)
        GLES20.glUniform1f(
            prog.uniform("uHasPrevFlow"),
            if (useAlignedPair && presentPairSeq >= 1) 1.0f else 0.0f
        )
        GLES20.glUniform1f(prog.uniform("uAlpha"), shapedAlpha)
        GLES20.glUniform1f(prog.uniform("uInterpMethod"), interpMethodId)
        GLES20.glUniform1f(prog.uniform("uWarpStrength"), warpStrength)
        GLES20.glUniform1f(prog.uniform("uSplatTemp"), SYNTH_SPLAT_TEMP)
        GLES20.glUniform1f(prog.uniform("uSplatQuality"), SYNTH_SPLAT_QUALITY)
        GLES20.glUniform1f(prog.uniform("uShutterAngle"), shutterAngle)
        GLES20.glUniform1f(prog.uniform("uDetailParity"), SYNTH_DETAIL_PARITY)
        GLES20.glUniform1f(prog.uniform("uGrain"), SYNTH_GRAIN)
        GLES20.glUniform1f(prog.uniform("uBypassPreview"), if (bypassPreview) 1.0f else 0.0f)
        // Semilla del grano: cambia por par fuente (hierve como el grano real),
        // estable mientras el mismo par se re-presenta en varios vsync.
        GLES20.glUniform1f(prog.uniform("uFrameSeed"), presentPairSeq.toFloat())

        drawQuad(prog.posHandle)
    }

    private fun renderPresentPass(snap: LiveVideoEnhancementSnapshot, alpha: Float) {
        val prog = presentProgram ?: return
        val liveCurr = slotCurr ?: return
        // Muestrear SIEMPRE el par completo cuyo flujo ya fue entregado: si el
        // flujo del par más nuevo aún no está listo, seguimos presentando el
        // anterior (su flujo sí coincide) en lugar de sintetizar con flujo
        // desalineado.
        //
        // BUG CORREGIDO: antes `curr` era slotCurr, un slot VIVO que rota en
        // cada frame decodificado, mientras `prev` era snapPrev del par
        // entregado. El shader deformaba entre tres instantes distintos
        // (snapPrev viejo + flujo viejo + slotCurr nuevo) con un flujo
        // calculado para otros dos frames: en movimiento, los objetos se
        // desplazaban de más o de menos según el par y oscilaban frame a
        // frame — la vibración. Ahora ambos extremos salen del mismo par
        // congelado (snapPrev -> snapCurr) que generó el flujo.
        val idx = presentIdx
        val snapPrev = snapPrevRing[idx]
        val snapCurr = snapCurrRing[idx]
        val useAlignedPair = hasPresentablePair && snapPrev != null && snapCurr != null
        val prev = if (useAlignedPair) snapPrev!! else liveCurr
        val curr = if (useAlignedPair) snapCurr!! else liveCurr
        val fineTexId = if (useAlignedPair) presentFineTexId else 0
        val prevFineTexId = if (useAlignedPair) presentPrevFineTexId else 0
        val coarseFlowTexId = if (useAlignedPair) presentCoarseTexId else 0
        val coarseAsFlow = presentUseCoarseAsFlow
        // Flujo activo del par entregado (grueso si el fino no cupo). Lo necesitan
        // el pass de síntesis y el presente, así que se resuelve una sola vez.
        val activeFlowTexId = if (useAlignedPair) {
            if (coarseAsFlow) coarseFlowTexId else fineTexId
        } else {
            0
        }

        // Fase efectiva de interpolación: se calcula AQUÍ (antes del pass de
        // síntesis) porque ambos passes necesitan exactamente el mismo alpha.
        val shapedAlpha = when (val exact = snap.frameInterpolation.exactMidFrames) {
            1, 2 -> {
                // Mismo múltiplo limpio que pide el pacer al panel (p. ej. 30p en
                // 120 Hz = 4 rebanadas): cuantizar solo a 2/3 daría pasos dobles.
                val periodNs = if (presentPairPeriodNs > 0L) presentPairPeriodNs.toDouble()
                else pacer.currentSourcePeriodNs()
                val srcFps = (1_000_000_000.0 / periodNs).toFloat().coerceIn(12f, 120f)
                val panelHz = maxOf(displayRefreshHz, panelMaxRefreshHz)
                val cleanHz = VSyncPhasePacer.cleanPanelMultipleOutputHz(srcFps, exact, panelHz)
                val slices = (cleanHz / srcFps).roundToInt().coerceAtLeast(exact + 1)
                // Al paso más cercano (centrado), no por suelo: con fase de vsync
                // arbitraria el suelo repetía/saltaba pasos de forma sistemática
                // (el "tirón" periódico en modos exactos). Ver quantizeNearestMidPhase.
                VSyncPhasePacer.quantizeNearestMidPhase(alpha.coerceIn(0.0f, 1.0f), slices)
            }
            else -> alpha.coerceIn(0.0f, 1.0f)
        }

        // Pass C2 (síntesis de movimiento, 1/2 res) ANTES de abrir la ventana: el
        // presente solo remuestrea su salida y encima aplica los efectos.
        // El ángulo de obturador sigue al ajuste de motion blur del usuario: si lo
        // apaga, el sintetizado no lleva barrido (como él pide).
        val shutterAngle = if (snap.motionBlurMode != MotionBlurMode.OFF) {
            val rawBlur = snap.motionBlurMode.intensity * snap.tuning.normalized().motionBlurStrength
            (SYNTH_SHUTTER_ANGLE * rawBlur.coerceIn(0f, 2f)).coerceIn(0f, 1f)
        } else {
            0f
        }
        if (useAlignedPair) {
            synthesizeMotionPass(
                prev = prev,
                curr = curr,
                flowTexId = activeFlowTexId,
                prevFlowTexId = prevFineTexId,
                useAlignedPair = useAlignedPair,
                shapedAlpha = shapedAlpha,
                interpMethodId = snap.interpolationMethod.shaderId,
                warpStrength = snap.tuning.normalized().interpolationStrength.coerceIn(0f, 1.5f),
                shutterAngle = shutterAngle,
                bypassPreview = snap.bypassPreview
            )
        }
        // Sin par entregado el sintetizador se limitaría a copiar curr: se salta
        // el pass y el presente muestrea curr directamente (mismo resultado,
        // un dibujado menos por tick).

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
        // El flujo entregado para ESTE par (o textura neutra si aún no hay).
        bindTexture2D(2, if (activeFlowTexId != 0) activeFlowTexId else dummyFlowTexId, prog.uniform("uTexFlow"))
        bindTexture2D(3, if (prevFineTexId != 0) prevFineTexId else dummyFlowTexId, prog.uniform("uTexPrevFlow"))
        // Pass C2: la imagen ya sintetizada (1/2 res) es la base del presente.
        // Sin par (o sin slot aún asignado) el sintetizador no corrió y su salida
        // sería obsoleta: se muestrea curr directamente, NUNCA la textura neutra
        // de flujo, que como imagen base sería basura.
        val synthBaseTexId = if (useAlignedPair) (synthSlot?.texId ?: curr.texId) else curr.texId
        bindTexture2D(4, synthBaseTexId, prog.uniform("uTexSynth"))

        GLES20.glUniform2f(prog.uniform("uTexelSize"), 1.0f / curr.width, 1.0f / curr.height)
        // Tamaño REAL del FBO de flujo entregado (antes se asumía 480x270 /
        // 800x450 fijos: en fuentes <720p los taps vecinos del suavizado de
        // flujo caían a offsets equivocados).
        val flowW = presentFlowWidth.takeIf { it > 0 } ?: (if (coarseAsFlow) 480 else 800)
        val flowH = presentFlowHeight.takeIf { it > 0 } ?: (if (coarseAsFlow) 270 else 450)
        GLES20.glUniform2f(prog.uniform("uFlowTexelSize"), 1.0f / flowW, 1.0f / flowH)
        GLES20.glUniform2f(prog.uniform("uInputSize"), curr.width.toFloat(), curr.height.toFloat())
        GLES20.glUniform1f(prog.uniform("uHasPair"), if (useAlignedPair) 1.0f else 0.0f)
        GLES20.glUniform1f(prog.uniform("uHasPrevFlow"), if (useAlignedPair && presentPairSeq >= 1) 1.0f else 0.0f)
        GLES20.glUniform1f(prog.uniform("uFlowConfidence"), presentFlowConfidence)
        // El alpha que llega ya es el del motor (anclado a la entrega), así que
        // corresponde siempre al par que se está sintetizando. En modos EXACTOS
        // (2x/3x) se cuantiza a rebanadas equidistantes: el alpha continuo del
        // motor caía en instantes arbitrarios del intervalo (0, 0.42, 0.83…)
        // y el movimiento se sentía a tirones en vez de pasos parejos.
        GLES20.glUniform1f(prog.uniform("uAlpha"), shapedAlpha)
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
        // Drenar el hilo de flujo antes de liberar texturas: un trabajo en vuelo
        // sobre texturas liberadas sería un fallo de GPU. Sólo ocurre al cambiar
        // de resolución (raro); el latch espera como máximo un pase de flujo.
        drainFlowThreadSync()
        val targetW = w.coerceIn(64, maxGlTextureSize)
        val targetH = h.coerceIn(64, maxGlTextureSize)
        if (allocatedVideoW == targetW && allocatedVideoH == targetH && slotCurr != null) return

        slotPrev?.release()
        slotCurr?.release()
        slotQueued?.release()
        for (i in 0..2) {
            flowCoarseRing[i]?.release()
            flowCoarseRing[i] = null
            flowFineRing[i]?.release()
            flowFineRing[i] = null
        }
        for (i in 0..1) {
            snapPrevRing[i]?.release()
            snapPrevRing[i] = null
            snapCurrRing[i]?.release()
            snapCurrRing[i] = null
        }
        hasPresentablePair = false; presentPairStartNs = 0L; presentPairPeriodNs = 0L; presentFlowWidth = 0; presentFlowHeight = 0
        presentPairSeq = -1
        presentUseCoarseAsFlow = false

        allocatedVideoW = targetW
        allocatedVideoH = targetH
        capturedFrameCount = 0
        hasPair = false
        hasQueuedSlot = false
        slotPrevCaptureNs = 0L
        slotCurrCaptureNs = 0L
        slotQueuedCaptureNs = 0L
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
        // Anillo de 3: el trabajo del par N escribe las entradas N%3 y lee
        // (N-1)%3 como predictor temporal; el present recibe los IDs ya entregados.
        for (i in 0..2) {
            flowCoarseRing[i] = createFboSlot(coarseW, coarseH)
            flowFineRing[i] = createFboSlot(fineW, fineH)
        }

        // Doble buffer de pares congelados: el present muestrea siempre el par
        // cuyo flujo ya fue entregado, así que la imagen nunca se sintetiza con
        // el flujo de otro par (desalineación = "vibración" en movimiento).
        for (i in 0..1) {
            snapPrevRing[i] = createFboSlot(targetW, targetH)
            snapCurrRing[i] = createFboSlot(targetW, targetH)
        }
        presentIdx = 0
        presentPairSeq = -1
        hasPresentablePair = false; presentPairStartNs = 0L; presentPairPeriodNs = 0L; presentFlowWidth = 0; presentFlowHeight = 0
        presentUseCoarseAsFlow = false

        // Pass C2 (síntesis) a 1/2 res: mismo tamaño que el flujo fino, así que el
        // par de vídeo se muestrea 1:1 y el presente solo remuestrea hacia arriba.
        val synthW = (targetW / 2).coerceIn(96, maxGlTextureSize)
        val synthH = (targetH / 2).coerceIn(64, maxGlTextureSize)
        synthSlot?.release()
        synthSlot = createFboSlot(synthW, synthH)
    }

    /**
     * Vacía la cola del hilo de flujo y espera a que termine el trabajo en curso
     * (máx. 200 ms). Impide liberar texturas que el flujo está leyendo.
     */
    private fun drainFlowThreadSync() {
        val handler = flowHandler ?: return
        if (!flowThreadReady) {
            handler.removeCallbacksAndMessages(null)
            return
        }
        handler.removeCallbacksAndMessages(null)
        val latch = java.util.concurrent.CountDownLatch(1)
        handler.post { latch.countDown() }
        runCatching { latch.await(200, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }

    private fun applyHardwareSurfaceFrameRate(surface: Surface, force: Boolean) {
        if (!surface.isValid) return
        val snap = LiveVideoEnhancementManager.currentSnapshot()
        // Pedir un Hz que el panel puede dar de verdad: capacidad máxima
        // (supportedModes), ajustada a la escalera estándar (120/90/60…).
        val panelHz = if (panelMaxRefreshHz >= 30f) panelMaxRefreshHz else displayRefreshHz
        val targetHz = VSyncPhasePacer.computeDesiredOutputHz(
            mode = snap.frameInterpolation,
            sourceFps = declaredSourceFps,
            displayRefreshHz = panelHz
        )
        // Modo REAL del panel: el menor soportado >= objetivo (72 Hz → 120 Hz
        // con emisión fraccional del pacer, jamás degradar a 60). Sin lista de
        // modos, la escalera clásica como respaldo.
        val desiredHz = VSyncPhasePacer.panelHzForTarget(targetHz, supportedRefreshRates)
            .takeIf { it > 0f }
            ?: VSyncPhasePacer.clampToSupportedHz(targetHz, panelHz)
        if (!force && kotlin.math.abs(desiredHz - lastAppliedSurfaceHz) < 0.5f) return
        lastAppliedSurfaceHz = desiredHz

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // DEFAULT (no FIXED_SOURCE): nuestro render sale en cada vsync del
                // panel, no a una fuente fija. Con FIXED_SOURCE, un objetivo sin
                // modo exacto (p. ej. 72 Hz en panel 60/120) no conmutaba nunca y
                // el panel se quedaba en 60. Con DEFAULT, SurfaceFlinger toma el
                // voto (panelHzForTarget ya eligió un modo real >= objetivo) y el
                // pacer emite la fracción exacta sobre ese panel.
                surface.setFrameRate(
                    desiredHz,
                    Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    Surface.CHANGE_FRAME_RATE_ALWAYS
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                surface.setFrameRate(
                    desiredHz,
                    Surface.FRAME_RATE_COMPATIBILITY_DEFAULT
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
        // El hilo de flujo se detiene antes de tocar recursos GL compartidos.
        flowThreadReady = false
        flowHandler?.removeCallbacksAndMessages(null)
        if (flowEglContext != EGL14.EGL_NO_CONTEXT) {
            runCatching { EGL14.eglDestroyContext(eglDisplay, flowEglContext) }
            flowEglContext = EGL14.EGL_NO_CONTEXT
        }
        if (flowPbufferSurface != EGL14.EGL_NO_SURFACE) {
            runCatching { EGL14.eglDestroySurface(eglDisplay, flowPbufferSurface) }
            flowPbufferSurface = EGL14.EGL_NO_SURFACE
        }
        flowThread.quitSafely()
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
            synthSlot?.release()
            synthSlot = null
            oesCaptureProgram?.delete()
            coarseFlowProgram?.delete()
            fineFlowProgram?.delete()
            presentProgram?.delete()
            synthProgram?.delete()
            synthProgram = null
            textureCopyProgram?.delete()
            textureCopyProgram = null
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

        /** Cada cuántos pares se mide movimiento/confianza del FBO grueso. */
        private const val MOTION_SAMPLE_EVERY = 4

        /** Paso de muestreo dentro del FBO grueso (px): promedia sin sesgo y barato. */
        private const val MOTION_SAMPLE_STRIDE = 2

        /**
         * Temperatura del pesado suave de la síntesis context-aware (Pass C2).
         * Coste = diferencia RGB entre extremos (0..1.7). T=0.22 → un coste de
         * 0.22 pesa la mitad que el candidato perfecto: exigente, pero sin
         * descartar de golpe al vecino bueno.
         */
        private const val SYNTH_SPLAT_TEMP = 0.22f

        /**
         * Nivel de búsqueda del sintetizador:
         *   0 = solo warp bidireccional (2 taps)
         *   1 = + 4 candidatos sobre la trayectoria (±25%/±50% del vector)
         *   2 = + 4 candidatos perpendiculares SI la trayectoria no explica el
         *       píxel (oclusión real). Es el valor por defecto: el gasto extra
         *       solo se paga en las zonas que de verdad lo necesitan.
         */
        private const val SYNTH_SPLAT_QUALITY = 2.0f

        /**
         * Ángulo de obturador BASE del sintetizador (fracción del intervalo entre
         * frames que se integra). 0.5 ≈ 180°: barrido como el cine clásico, el
         * punto donde el ojo deja de contar frames sintéticos como "fotos".
         * El valor final se multiplica por la intensidad de motion blur que el
         * usuario haya pedido: con el blur apagado no se emborrona nada.
         */
        private const val SYNTH_SHUTTER_ANGLE = 0.5f

        /**
         * Reinyección de banda alta (paridad de detalle). El warp remuestrea con
         * bilineal y el sintetizado sale más blando que sus vecinos reales; esto
         * le devuelve el detalle que la fuente sí tiene. 0.32 es sutil a propósito:
         * por encima de ~0.5 aparecen halos en los bordes.
         */
        private const val SYNTH_DETAIL_PARITY = 0.32f

        /**
         * Grano/textura copiado de la estadística de ruido local de la fuente.
         * Un frame sintetizado "demasiado limpio" se delata al lado de los reales;
         * 0.45 devuelve textura sin ensuciar.
         */
        private const val SYNTH_GRAIN = 0.45f

        /** Velocidad máxima codificada en el FBO grueso (±48 px, ver shaders). */
        private const val COARSE_MAX_VEL_PX = 48.0f

        /** Peso del EMA de las métricas de movimiento (0..1). */
        private const val MOTION_EMA_NEW_WEIGHT = 0.25f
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

    private fun currentSupportedRefreshRates(): List<Float> = runCatching {
        display?.supportedModes?.map { it.refreshRate } ?: emptyList()
    }.getOrDefault(emptyList())

    override fun surfaceCreated(holder: SurfaceHolder) {
        renderer.updateSupportedRefreshRates(currentSupportedRefreshRates())
        val frame = holder.surfaceFrame
        renderer.attachDisplaySurface(
            surface = holder.surface,
            width = frame.width().coerceAtLeast(width.coerceAtLeast(1)),
            height = frame.height().coerceAtLeast(height.coerceAtLeast(1)),
            refreshHz = currentDisplayRefreshHz()
        )
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        renderer.updateSupportedRefreshRates(currentSupportedRefreshRates())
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
