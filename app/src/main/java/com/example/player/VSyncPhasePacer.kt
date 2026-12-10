package com.example.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Live hardware telemetry published by the VSync-locked MEMC Swap-Chain Engine.
 */
data class VSyncMemcTelemetry(
    val engineActive: Boolean = false,
    val measuredOutputFps: Int = 0,
    val measuredSourceFps: Int = 0,
    val displayRefreshHz: Int = 0,
    val targetOutputFps: Int = 0,
    val usingHardwareSetFrameRate: Boolean = false
)

object VSyncMemcTelemetryBus {
    private val _state = MutableStateFlow(VSyncMemcTelemetry())
    val state: StateFlow<VSyncMemcTelemetry> = _state.asStateFlow()

    fun update(telemetry: VSyncMemcTelemetry) {
        _state.value = telemetry
    }

    fun reset() {
        _state.value = VSyncMemcTelemetry()
    }
}

/**
 * Decision computed by [VSyncPhasePacer] on every hardware Choreographer VSync tick.
 */
data class VSyncStepDecision(
    val shouldRender: Boolean,
    val promoteQueuedFrame: Boolean,
    val alpha: Float,
    val isStillHold: Boolean,
    val targetOutputHz: Float,
    val sourceFpsEstimate: Float
)

/**
 * Deterministic Phase-Locked Loop (PLL) & VSync Frame Pacer for hardware-locked 60 / 90 / 120 / 144 FPS
 * motion-compensated frame interpolation.
 *
 * Unlike push-based Media3 GlEffects (which retroactively emit back-dated PTS timestamps that
 * VideoFrameReleaseControl drops or coalesces into 1 VSync), this pacer runs directly inside
 * the hardware Choreographer VSync loop:
 * - Maintains a jitter-resistant EMA source frame period locked to real decoded video cadence.
 * - Sweeps continuous phase [0.0 -> 1.0] across (prevFrame -> currFrame) while holding the next
 *   decoded frame in a 1-slot GPU ring queue so frames never stomp or jump backward.
 * - Carries fractional phase seamlessly across promoted frame boundaries (0.8 -> 0.0 -> 0.2 ...).
 * - Paces exact fractional output cadence (60 / 90 / 120 / 144 Hz or 2x/3x mid-frames) on any display.
 */
class VSyncPhasePacer {

    private var smoothedSourcePeriodNs: Double = DEFAULT_24P_PERIOD_NS
    private var lastSourceArrivalNs: Long = 0L
    private var lastSourceMediaPtsNs: Long = Long.MIN_VALUE
    private var hasActivePair: Boolean = false
    private var hasQueuedNext: Boolean = false
    private var lastVsyncNs: Long = 0L

    private var phase: Double = 0.0
    // Bresenham CENTRADO (0.5, igual que VideoEnhancementMath.INITIAL_PHASE_ACCUMULATOR):
    // con 1.0 los dos primeros vsync se emitían seguidos y luego el patrón empezaba
    // torcido (emitir,emitir,saltar,emitir...) = micro-tirón periódico a 60 Hz sobre
    // panel de 120 Hz. Con 0.5 el patrón sale centrado: emitir,saltar,emitir,saltar.
    private var cadenceAccumulator: Double = CENTERED_CADENCE_SEED
    private var lastCadenceTargetHz: Float = 0f
    private var renderedStillHold: Boolean = false
    private var forceRedrawPending: Boolean = true

    /** Periodo de frame fuente estimado (para el alpha propio del motor). */
    fun currentSourcePeriodNs(): Double = smoothedSourcePeriodNs

    fun reset() {
        smoothedSourcePeriodNs = DEFAULT_24P_PERIOD_NS
        lastSourceArrivalNs = 0L
        lastSourceMediaPtsNs = Long.MIN_VALUE
        hasActivePair = false
        hasQueuedNext = false
        lastVsyncNs = 0L
        phase = 0.0
        cadenceAccumulator = CENTERED_CADENCE_SEED
        lastCadenceTargetHz = 0f
        renderedStillHold = false
        forceRedrawPending = true
    }

    fun requestRedraw() {
        forceRedrawPending = true
    }

    fun setDeclaredSourceFps(declaredFps: Float, playbackSpeed: Float = 1.0f) {
        if (declaredFps in 10f..120f) {
            val speed = playbackSpeed.coerceIn(0.25f, 4.0f)
            val periodNs = (1_000_000_000.0 / (declaredFps * speed))
                .coerceIn(MIN_SOURCE_PERIOD_NS, MAX_SOURCE_PERIOD_NS)
            smoothedSourcePeriodNs = periodNs
        }
    }

    /**
     * Called when MediaCodec delivers a newly decoded video frame via SurfaceTexture.
     * Returns true if the caller should immediately promote (first 2 frames or catchup),
     * or false if the frame should wait cleanly in the queued slot until current phase reaches 1.0.
     */
    fun onSourceFrameArrived(
        arrivalNs: Long,
        mediaPtsNs: Long = Long.MIN_VALUE,
        declaredSourceFps: Float = 0f,
        playbackSpeed: Float = 1.0f
    ): Boolean {
        val speed = playbackSpeed.coerceIn(0.25f, 4.0f)

        // Update smoothed period from valid inter-frame deltas (preferring media PTS delta / speed)
        val rawDeltaNs = when {
            mediaPtsNs != Long.MIN_VALUE && lastSourceMediaPtsNs != Long.MIN_VALUE -> {
                val ptsDelta = mediaPtsNs - lastSourceMediaPtsNs
                if (ptsDelta in MIN_VALID_PTS_DELTA_NS..MAX_VALID_PTS_DELTA_NS) {
                    (ptsDelta.toDouble() / speed)
                } else {
                    -1.0
                }
            }
            lastSourceArrivalNs > 0L -> {
                val wallDelta = arrivalNs - lastSourceArrivalNs
                if (wallDelta in MIN_VALID_PTS_DELTA_NS..MAX_VALID_PTS_DELTA_NS) wallDelta.toDouble() else -1.0
            }
            else -> -1.0
        }

        if (rawDeltaNs > 0.0) {
            val snapped = snapNearCanonicalPeriod(rawDeltaNs, speed)
            // EMA rápida (0.70/0.30): bloquea cadencias nuevas/VFR en 2-3 frames
            // en vez de 5-6, reduciendo el judder por deriva de fase.
            smoothedSourcePeriodNs = (smoothedSourcePeriodNs * 0.70 + snapped * 0.30)
                .coerceIn(MIN_SOURCE_PERIOD_NS, MAX_SOURCE_PERIOD_NS)
        } else if (declaredSourceFps in 10f..120f && lastSourceArrivalNs == 0L) {
            setDeclaredSourceFps(declaredSourceFps, speed)
        }

        val wasPausedOrSeek = lastSourceArrivalNs > 0L &&
            (arrivalNs - lastSourceArrivalNs) > (smoothedSourcePeriodNs * 3.5).toLong().coerceAtLeast(220_000_000L)

        lastSourceArrivalNs = arrivalNs
        if (mediaPtsNs != Long.MIN_VALUE) {
            lastSourceMediaPtsNs = mediaPtsNs
        }
        val wasHoldingStill = renderedStillHold
        renderedStillHold = false

        if (!hasActivePair) {
            // First framePair bootstrap: let caller latch immediately
            hasActivePair = true
            phase = 0.0
            forceRedrawPending = true
            return true
        }
        if (wasPausedOrSeek || wasHoldingStill) {
            // Seek or resume from pause: promote cleanly without stretching across a long gap
            hasQueuedNext = false
            phase = 0.0
            forceRedrawPending = true
            return true
        }

        // Normal streaming: buffer in queuedNext slot so active pair sweeps smoothly to 1.0
        hasQueuedNext = true
        return false
    }

    fun onVsyncTick(
        vsyncNs: Long,
        mode: FrameInterpolationMode,
        displayRefreshHz: Float,
        isPlaying: Boolean
    ): VSyncStepDecision {
        val safeDisplayHz = displayRefreshHz.coerceIn(30f, 240f)
        val sourceFps = (1_000_000_000.0 / smoothedSourcePeriodNs).toFloat().coerceIn(8f, 120f)
        val targetHz = computeDesiredOutputHz(mode, sourceFps, safeDisplayHz)

        val dtNs = if (lastVsyncNs > 0L && vsyncNs > lastVsyncNs) {
            (vsyncNs - lastVsyncNs).coerceIn(2_000_000L, 50_000_000L)
        } else {
            (1_000_000_000.0 / safeDisplayHz).toLong()
        }
        lastVsyncNs = vsyncNs

        if (!hasActivePair) {
            return VSyncStepDecision(
                shouldRender = forceRedrawPending,
                promoteQueuedFrame = false,
                alpha = 1.0f,
                isStillHold = true,
                targetOutputHz = targetHz,
                sourceFpsEstimate = sourceFps
            ).also { forceRedrawPending = false }
        }

        val timeSinceLastSourceNs = if (lastSourceArrivalNs > 0L) (vsyncNs - lastSourceArrivalNs) else 0L
        val stallThresholdNs = (smoothedSourcePeriodNs * 2.4).toLong().coerceAtLeast(140_000_000L)
        val isStalledOrPaused = !isPlaying || (timeSinceLastSourceNs > stallThresholdNs && !hasQueuedNext)

        if (isStalledOrPaused) {
            val shouldDraw = !renderedStillHold || forceRedrawPending
            renderedStillHold = true
            forceRedrawPending = false
            phase = 1.0
            return VSyncStepDecision(
                shouldRender = shouldDraw,
                promoteQueuedFrame = false,
                alpha = 1.0f,
                isStillHold = true,
                targetOutputHz = targetHz,
                sourceFpsEstimate = sourceFps
            )
        }

        // Advance continuous sub-frame phase across the current (prev -> curr) source interval
        phase += dtNs.toDouble() / smoothedSourcePeriodNs

        var promoteNow = false
        if (phase >= 0.995 && hasQueuedNext) {
            promoteNow = true
            hasQueuedNext = false
            // Conservar más deuda de fase (0.65 vs 0.45): descartarla causaba un
            // frame repetido y un mini-tirón en cada par fuente.
            phase = (phase - 1.0).coerceIn(0.0, 0.65)
        } else if (phase > 1.0) {
            // Next decoded frame slightly late: hold cleanly at 1.0 without jumping backwards
            phase = 1.0
        }

        // Fractional VSync cadence pacer:
        // If targetHz >= displayRefreshHz * 0.96 -> emit on EVERY VSync (full 120 / 90 / 60 / 144 FPS lock!).
        // If targetHz < displayRefreshHz (e.g. 60 or 90 FPS on a 120Hz panel) -> pace evenly without bursts.
        // Si el objetivo cambió (usuario cambia de modo, o el panel conmutó de
        // 60→120 Hz), recentrar el acumulador: arrastrar el resto de la cadencia
        // anterior producía una ráfaga inicial irregular tras cada cambio.
        if (abs(targetHz - lastCadenceTargetHz) > 0.5f) {
            cadenceAccumulator = CENTERED_CADENCE_SEED
            lastCadenceTargetHz = targetHz
        }

        val shouldEmitOnThisVsync = if (mode == FrameInterpolationMode.OFF) {
            promoteNow || forceRedrawPending
        } else if (targetHz >= safeDisplayHz * 0.96f) {
            // Full-rate: NO sembrar el acumulador en 1.0 — si luego se baja a un
            // objetivo fraccional (60 en panel 120), ese 1.0 causaba la ráfaga doble.
            cadenceAccumulator = CENTERED_CADENCE_SEED
            true
        } else {
            val ratio = (targetHz / safeDisplayHz).toDouble().coerceIn(0.1, 1.0)
            cadenceAccumulator += ratio
            if (cadenceAccumulator >= 1.0 - 1e-4) {
                cadenceAccumulator -= 1.0
                true
            } else {
                forceRedrawPending
            }
        }

        forceRedrawPending = false

        val rawAlpha = phase.toFloat().coerceIn(0.0f, 1.0f)
        val effectiveAlpha = when {
            mode == FrameInterpolationMode.OFF -> 1.0f
            mode.exactMidFrames == 1 -> quantizeExactMidPhase(rawAlpha, 2)
            mode.exactMidFrames == 2 -> quantizeExactMidPhase(rawAlpha, 3)
            else -> {
                // Rejilla temporal exacta: si el panel es múltiplo (casi) exacto
                // de la fuente (24p@120 = 5, 30p@120 = 4, 24p@60 = 2.5 no limpio…),
                // cuantizar al paso de esa rejilla. Una captura REAL a 120 Hz cae
                // siempre en instantes exactos de una rejilla así; con alpha
                // continuo, el jitter de llegada dejaba frames a mitad de camino
                // entre instantes (micro-tirón y sensación de "120 falso").
                val gridSlices = gridSlicesForContinuous(sourceFps, safeDisplayHz)
                if (gridSlices > 1) quantizeNearestMidPhase(rawAlpha, gridSlices) else rawAlpha
            }
        }

        return VSyncStepDecision(
            shouldRender = shouldEmitOnThisVsync,
            promoteQueuedFrame = promoteNow,
            alpha = effectiveAlpha,
            isStillHold = false,
            targetOutputHz = targetHz,
            sourceFpsEstimate = sourceFps
        )
    }

    companion object {
        /** Semilla centrada del Bresenham de cadencia fraccional (ver [cadenceAccumulator]). */
        const val CENTERED_CADENCE_SEED = 0.5

        private const val DEFAULT_24P_PERIOD_NS = 41_666_667.0
        private const val MIN_SOURCE_PERIOD_NS = 8_000_000.0   // 125 FPS cap
        private const val MAX_SOURCE_PERIOD_NS = 125_000_000.0 // 8 FPS floor
        private const val MIN_VALID_PTS_DELTA_NS = 6_000_000L
        private const val MAX_VALID_PTS_DELTA_NS = 180_000_000L

        private val CANONICAL_FPS = doubleArrayOf(23.976, 24.0, 25.0, 29.97, 30.0, 48.0, 50.0, 59.94, 60.0)

        fun computeDesiredOutputHz(
            mode: FrameInterpolationMode,
            sourceFps: Float,
            displayRefreshHz: Float
        ): Float {
            val safeSrc = sourceFps.coerceIn(12f, 120f)
            // El panel manda: ningún modo puede pedir más Hz de los que la pantalla
            // realmente refresca. Antes los modos absolutos (60/90/120/144) ignoraban
            // el tope del panel, así que en un panel bloqueado a 60 Hz el motor pedía
            // 120 Hz, SurfaceFlinger nunca cambiaba de modo y la telemetría mentía
            // ("120 objetivo" con swaps reales a 60). Ahora el objetivo es honesto:
            // min(pedido, refresco real del panel).
            val panelHz = displayRefreshHz.coerceIn(30f, 240f)
            return when {
                mode == FrameInterpolationMode.OFF -> safeSrc.coerceAtMost(panelHz)
                mode.exactMidFrames > 0 -> cleanPanelMultipleOutputHz(safeSrc, mode.exactMidFrames, panelHz)
                else -> mode.targetHz.toFloat().coerceAtLeast(60f).coerceAtMost(panelHz)
            }
        }

        /**
         * Múltiplo exacto aprovechando el panel: un modo 2x con fuente 30p en un
         * panel de 120 Hz se quedaba en 60 fps (2 rebanadas) aunque el panel puede
         * dar 4 rebanadas limpias (120 fps). Si el cociente panel/fuente es entero
         * (o casi) y mayor que el múltiplo del modo, se sube a ese múltiplo limpio:
         * misma cadencia exacta y equidistante, el doble de fluidez. Si no cae
         * limpio (p. ej. 25p en 120 Hz), se respeta el múltiplo del modo.
         */
        fun cleanPanelMultipleOutputHz(sourceFps: Float, exactMidFrames: Int, panelHz: Float): Float {
            val safeSrc = sourceFps.coerceIn(12f, 120f)
            val panel = panelHz.coerceIn(30f, 240f)
            val baseMult = (exactMidFrames + 1).coerceAtLeast(1)
            val panelMult = (panel / safeSrc).roundToInt()
            val useMult = if (panelMult > baseMult && abs(safeSrc * panelMult - panel) <= panel * 0.03f) {
                panelMult
            } else {
                baseMult
            }
            return (safeSrc * useMult).coerceAtMost(panel)
        }

        /**
         * Ajusta un Hz deseado al máximo refresco que el panel puede dar de verdad
         * (máximo de Display.supportedModes, NO el modo activo, que suele arrancar
         * en 60 Hz). Si el panel no llega, baja en cascada 120→90→60→48→30 para que
         * la UI y Surface.setFrameRate pidan siempre un modo que existe.
         */
        fun clampToSupportedHz(requestedHz: Float, panelMaxHz: Float): Float {
            val panel = panelMaxHz.coerceIn(30f, 240f)
            if (requestedHz <= 0f) return 0f
            val wanted = requestedHz.coerceAtMost(panel)
            val ladder = floatArrayOf(240f, 165f, 144f, 120f, 90f, 60f, 48f, 30f)
            for (rung in ladder) {
                if (rung <= wanted + 0.5f && rung <= panel + 0.5f) return rung
            }
            return wanted
        }

        /** Máximo refresco físico anunciado por el panel (0 si no hay datos). */
        fun maxSupportedRefreshHz(refreshRates: Iterable<Float>): Float =
            refreshRates.filter { it in 30f..240f }.maxOrNull() ?: 0f

        /**
         * For exact 1-mid (2x) and 2-mid (3x) modes, snaps phase onto crisp equidistant steps
         * (0.0 -> 0.5 for 2x; 0.0 -> 0.333 -> 0.667 for 3x) while keeping exact hardware VSync lock.
         */
        fun quantizeExactMidPhase(rawAlpha: Float, totalSlices: Int): Float {
            if (totalSlices <= 1) return 1.0f
            val clamped = rawAlpha.coerceIn(0.0f, 0.9999f)
            val bucket = (clamped * totalSlices).toInt().coerceIn(0, totalSlices - 1)
            return (bucket.toFloat() / totalSlices.toFloat())
        }

        /**
         * Cuantización al paso SINTHETIZADO más cercano (no al bucket por suelo).
         *
         * El alpha del motor se ancla a la captura del frame fuente, pero los
         * vsync del panel llegan con una fase arbitraria respecto a esa captura.
         * Con suelo ([quantizeExactMidPhase]) el borde de bucket puede caer justo
         * entre dos vsync: un paso se repite (frame duplicado) y el siguiente se
         * salta dos — judder periódico aunque la cadencia media sea perfecta.
         * Cuantizar al múltiplo más cercano centra cada paso sobre el instante
         * ideal (0, 1/n, 2/n…) y hace la repetición/salto simétricos en vez de
         * sistemáticos. El tope es (n-1)/n: el 1.0 llega como alpha 0 del par
         * siguiente (su prev = curr anterior), paso uniforme.
         */
        /**
         * Rebanadas de la rejilla temporal del panel para modos CONTINUOS:
         * nº entero de pasos por frame fuente si panel/fuente es (casi) entero
         * (tolerancia 2 %); 0 si no hay rejilla limpia (p. ej. 25p@120) y el
         * alpha debe ir continuo en vez de forzarse a una rejilla inexistente.
         */
        fun gridSlicesForContinuous(sourceFps: Float, panelHz: Float): Int {
            val src = sourceFps.coerceIn(12f, 120f)
            val panel = panelHz.coerceIn(30f, 240f)
            val ratio = panel / src
            val slices = ratio.roundToInt()
            if (slices < 2) return 0
            val err = abs(src * slices - panel) / panel
            return if (err <= 0.02f) slices else 0
        }

        fun quantizeNearestMidPhase(rawAlpha: Float, totalSlices: Int): Float {
            if (totalSlices <= 1) return 1.0f
            val clamped = rawAlpha.coerceIn(0.0f, 1.0f)
            val step = (clamped * totalSlices).roundToInt().coerceIn(0, totalSlices - 1)
            return step.toFloat() / totalSlices.toFloat()
        }

        /**
         * Modo de panel a pedir para un objetivo de salida dado, conocidos los
         * modos REALES del panel (`Display.supportedModes`).
         *
         * Regla: el menor modo soportado que sea >= objetivo; si ninguno llega,
         * el máximo soportado. NUNCA bajar por debajo del objetivo habiendo un
         * modo superior: pedir 72 Hz (24p×3) en un panel 60/120 debe dejar el
         * panel en 120 y que el pacer emita 72 con cadencia fraccional pareja
         * (3 de cada 5 vsync), NO degradar a 60 como hacía la escalera de
         * [clampToSupportedHz] (72→60: 20% menos fluidez y pasos desiguales).
         * El pacer ya sabe emitir fracciones exactas; el panel solo debe
         * garantizar suficientes vsync. Devuelve 0 si no hay modos válidos.
         */
        fun panelHzForTarget(requestedHz: Float, supportedHz: Iterable<Float>): Float {
            val modes = supportedHz
                .filter { it in 30f..240f }
                .map { it }
                .distinct()
                .sorted()
            if (modes.isEmpty() || requestedHz <= 0f) return 0f
            return modes.firstOrNull { it >= requestedHz - 0.5f } ?: modes.last()
        }

        /**
         * Inicio programado (reloj de captura) de la interpolación del par cuyo
         * frame "curr" se capturó en [pairCurrCaptureNs]: curr + 1 periodo.
         *
         * El par (prev -> curr) se barre durante el intervalo SIGUIENTE a la
         * captura de curr, con un retardo de playout de 1 frame fuente. Ese
         * retardo es el precio estándar del MEMC y lo que hace el movimiento
         * continuo: el flujo ya está calculado antes de que empiece el barrido.
         *
         * Lo crítico: el inicio depende del instante de CAPTURA del frame, no
         * del momento en que termina el cálculo de flujo. Si el alpha se
         * ancla a la entrega del flujo, cada par retrocede (latencia variable
         * de 3-20 ms según la GPU) y la imagen oscila hacia atrás y hacia
         * adelante en cada frame fuente: la "vibración". Con la ancla en la
         * captura, la latencia del flujo solo decide si el barrido va
         * completo o saltan frames intermedios — nunca invierte el movimiento.
         *
         * Monotonía: si por jitter de captura el inicio programado no avanza
         * respecto al par anterior, se fuerza prev + periodo.
         */
        fun scheduledPairStartNs(
            pairCurrCaptureNs: Long,
            sourcePeriodNs: Long,
            previousStartNs: Long,
            nowNs: Long
        ): Long {
            val periodNs = sourcePeriodNs.coerceIn(MIN_SOURCE_PERIOD_NS.toLong(), MAX_SOURCE_PERIOD_NS.toLong())
            val scheduled = if (pairCurrCaptureNs > 0L) pairCurrCaptureNs + periodNs else nowNs
            return when {
                scheduled > previousStartNs -> scheduled
                previousStartNs > 0L -> previousStartNs + periodNs
                else -> nowNs
            }
        }

        private fun snapNearCanonicalPeriod(rawPeriodNs: Double, speed: Float): Double {
            // rawPeriodNs ya llega dividido entre la velocidad (ptsDelta / speed),
            // así que rawFps es la cadencia EFECTIVA (canon * speed), no la del
            // fuente puro. Comparar contra `canon` a secas solo "enganchaba" con
            // speed=1 y, peor, a speed=2 un 24p efectivo a 48 fps se confundía
            // con un 48p canónico a 1x. Se compara contra canon*speed en ambos
            // lados y se devuelve el periodo efectivo canónico.
            val rawFps = 1_000_000_000.0 / rawPeriodNs
            val safeSpeed = speed.coerceIn(0.25f, 4.0f).toDouble()
            for (canon in CANONICAL_FPS) {
                val effectiveCanon = canon * safeSpeed
                if (abs(rawFps - effectiveCanon) <= effectiveCanon * 0.04) {
                    return 1_000_000_000.0 / effectiveCanon
                }
            }
            return rawPeriodNs
        }

        fun computeViewportScale(
            surfaceWidth: Int,
            surfaceHeight: Int,
            videoWidth: Int,
            videoHeight: Int,
            pixelWidthHeightRatio: Float,
            aspectMode: VideoAspectMode
        ): Pair<Float, Float> {
            if (surfaceWidth <= 0 || surfaceHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) {
                return 1.0f to 1.0f
            }
            if (aspectMode == VideoAspectMode.STRETCH) {
                return 1.0f to 1.0f
            }
            val safePar = if (pixelWidthHeightRatio > 0.1f && pixelWidthHeightRatio < 10f) pixelWidthHeightRatio else 1.0f
            val videoAspect = (videoWidth.toFloat() * safePar) / videoHeight.toFloat()
            val viewAspect = surfaceWidth.toFloat() / surfaceHeight.toFloat()
            if (abs(videoAspect - viewAspect) < 0.005f) {
                return 1.0f to 1.0f
            }
            return when (aspectMode) {
                VideoAspectMode.FIT -> {
                    if (videoAspect > viewAspect) {
                        1.0f to (viewAspect / videoAspect)
                    } else {
                        (videoAspect / viewAspect) to 1.0f
                    }
                }
                VideoAspectMode.FILL -> {
                    if (videoAspect > viewAspect) {
                        (videoAspect / viewAspect) to 1.0f
                    } else {
                        1.0f to (viewAspect / videoAspect)
                    }
                }
                VideoAspectMode.STRETCH -> 1.0f to 1.0f
            }
        }
    }
}
