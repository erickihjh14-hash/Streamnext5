package com.streamnext.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VSyncMemcEngineTest {

    @Test
    fun vsyncPhasePacer_deliversTrue120Fps90FpsAnd60FpsFrom24pSource() {
        // 1. 24 FPS source on 120Hz hardware display targeting 120 Hz -> ~120 rendered swaps/sec, continuous phases
        val pacer120 = VSyncPhasePacer()
        pacer120.setDeclaredSourceFps(24f, 1.0f)
        val srcPeriodNs = 41_666_667L // 24 FPS
        val vsync120Ns = 8_333_333L   // 120 Hz

        // Bootstrap first pair (frame 0 & frame 1)
        assertTrue(pacer120.onSourceFrameArrived(arrivalNs = 0L, mediaPtsNs = 0L, declaredSourceFps = 24f))
        assertFalse(pacer120.onSourceFrameArrived(arrivalNs = srcPeriodNs, mediaPtsNs = srcPeriodNs, declaredSourceFps = 24f))

        var nextSrcArrival = srcPeriodNs * 2L
        var renderedCount = 0
        var promotions = 0
        val sampleAlphas = mutableListOf<Float>()

        // Simulate 1 full second (120 hardware VSync ticks)
        for (tick in 1..120) {
            val nowNs = srcPeriodNs + tick * vsync120Ns
            if (nowNs >= nextSrcArrival) {
                pacer120.onSourceFrameArrived(arrivalNs = nextSrcArrival, mediaPtsNs = nextSrcArrival, declaredSourceFps = 24f)
                nextSrcArrival += srcPeriodNs
            }
            val decision = pacer120.onVsyncTick(
                vsyncNs = nowNs,
                mode = FrameInterpolationMode.HZ_120,
                displayRefreshHz = 120f,
                isPlaying = true
            )
            if (decision.shouldRender) renderedCount++
            if (decision.promoteQueuedFrame) promotions++
            if (tick <= 12) sampleAlphas.add(decision.alpha)
        }

        // True hardware-locked 120 FPS: all 120 VSync ticks rendered cleanly across ~24 source frames!
        assertEquals(120, renderedCount)
        assertTrue("Expected ~24 source pair promotions, got $promotions", promotions in 22..25)
        // Must contain true intermediate phases (not stuck at 0.0 or 1.0)
        assertTrue(sampleAlphas.any { it in 0.15f..0.45f })
        assertTrue(sampleAlphas.any { it in 0.55f..0.85f })

        // 2. 90 Hz mode on a 120Hz panel -> fractional pacer delivers ~90 FPS evenly
        val pacer90 = VSyncPhasePacer()
        pacer90.setDeclaredSourceFps(24f, 1.0f)
        pacer90.onSourceFrameArrived(0L, 0L, 24f)
        pacer90.onSourceFrameArrived(srcPeriodNs, srcPeriodNs, 24f)
        var next90 = srcPeriodNs * 2L
        var rendered90 = 0
        for (tick in 1..120) {
            val nowNs = srcPeriodNs + tick * vsync120Ns
            if (nowNs >= next90) {
                pacer90.onSourceFrameArrived(next90, next90, 24f)
                next90 += srcPeriodNs
            }
            val d = pacer90.onVsyncTick(nowNs, FrameInterpolationMode.HZ_90, displayRefreshHz = 120f, isPlaying = true)
            if (d.shouldRender) rendered90++
        }
        assertTrue("Expected ~90 FPS paced on 120Hz panel, got $rendered90", rendered90 in 88..96)

        // 3. 60 Hz mode on a 60Hz panel -> full 60 FPS lock
        val pacer60 = VSyncPhasePacer()
        pacer60.setDeclaredSourceFps(24f, 1.0f)
        val vsync60Ns = 16_666_667L
        pacer60.onSourceFrameArrived(0L, 0L, 24f)
        pacer60.onSourceFrameArrived(srcPeriodNs, srcPeriodNs, 24f)
        var next60 = srcPeriodNs * 2L
        var rendered60 = 0
        for (tick in 1..60) {
            val nowNs = srcPeriodNs + tick * vsync60Ns
            if (nowNs >= next60) {
                pacer60.onSourceFrameArrived(next60, next60, 24f)
                next60 += srcPeriodNs
            }
            val d = pacer60.onVsyncTick(nowNs, FrameInterpolationMode.HZ_60, displayRefreshHz = 60f, isPlaying = true)
            if (d.shouldRender) rendered60++
        }
        assertEquals(60, rendered60)
    }

    @Test
    fun vsyncPhasePacer_handlesPauseStillHoldExactMidSlicesAndAspectScaling() {
        val pacer = VSyncPhasePacer()
        pacer.onSourceFrameArrived(0L, 0L, 24f)
        pacer.onSourceFrameArrived(41_666_667L, 41_666_667L, 24f)

        // Pause -> first tick draws crisp real frame (alpha=1.0), subsequent ticks idle (0% wasted GPU!)
        val pausedFirst = pacer.onVsyncTick(50_000_000L, FrameInterpolationMode.HZ_120, 120f, isPlaying = false)
        assertTrue(pausedFirst.shouldRender)
        assertTrue(pausedFirst.isStillHold)
        assertEquals(1.0f, pausedFirst.alpha, 0.001f)

        val pausedSecond = pacer.onVsyncTick(58_333_333L, FrameInterpolationMode.HZ_120, 120f, isPlaying = false)
        assertFalse(pausedSecond.shouldRender)
        assertTrue(pausedSecond.isStillHold)

        // Settings tweak while paused wakes redraw cleanly once
        pacer.requestRedraw()
        val pausedTweak = pacer.onVsyncTick(66_666_666L, FrameInterpolationMode.HZ_120, 120f, isPlaying = false)
        assertTrue(pausedTweak.shouldRender)

        // Exact 1-mid (2x) and 2-mid (3x) phase quantization
        assertEquals(0.0f, VSyncPhasePacer.quantizeExactMidPhase(0.20f, 2), 0.001f)
        assertEquals(0.5f, VSyncPhasePacer.quantizeExactMidPhase(0.65f, 2), 0.001f)
        assertEquals(0.0f, VSyncPhasePacer.quantizeExactMidPhase(0.15f, 3), 0.001f)
        assertEquals(1f / 3f, VSyncPhasePacer.quantizeExactMidPhase(0.45f, 3), 0.001f)
        assertEquals(2f / 3f, VSyncPhasePacer.quantizeExactMidPhase(0.85f, 3), 0.001f)

        // Viewport aspect ratio scaling (21:9 cinema letterboxed cleanly on 16:9 screen in FIT, zoomed in FILL)
        val (fitX, fitY) = VSyncPhasePacer.computeViewportScale(1920, 1080, 1920, 800, 1.0f, VideoAspectMode.FIT)
        assertEquals(1.0f, fitX, 0.001f)
        assertTrue(fitY in 0.72f..0.76f)

        val (fillX, fillY) = VSyncPhasePacer.computeViewportScale(1920, 1080, 1920, 800, 1.0f, VideoAspectMode.FILL)
        assertTrue(fillX in 1.33f..1.37f)
        assertEquals(1.0f, fillY, 0.001f)

        val (stretchX, stretchY) = VSyncPhasePacer.computeViewportScale(1920, 1080, 1920, 800, 1.0f, VideoAspectMode.STRETCH)
        assertEquals(1.0f, stretchX, 0.001f)
        assertEquals(1.0f, stretchY, 0.001f)
    }

    @Test
    fun vsyncMemcShadersAndLiveSnapshot_verifyGlsl100ZeroExpAndFullMemcPipeline() {
        val shaders = VSyncMemcShaders.allShadersForVerification()
        // 10: suite MEMC + Pass C2 (síntesis) + los 2 shaders de copia del hilo de flujo
        assertEquals(10, shaders.size)
        assertTrue(shaders.any { it.contains("gatherStabilizedMotion") && it.contains("uSplatTemp") })
        shaders.forEachIndexed { idx, src ->
            assertTrue("Shader $idx must start with #version 100", src.startsWith("#version 100"))
            assertFalse("Shader $idx must not use slow exp()", src.contains("exp("))
        }

        val coarse = VSyncMemcShaders.MEMC_COARSE_BLOCK_MATCH_FRAGMENT_SHADER
        val fine = VSyncMemcShaders.MEMC_FINE_REFINE_FRAGMENT_SHADER
        val present = VSyncMemcShaders.MEMC_VSYNC_PRESENT_FRAGMENT_SHADER
        val synth = VSyncMemcShaders.MEMC_SYNTH_FRAGMENT_SHADER

        assertTrue(coarse.contains("blockSad5"))
        assertTrue(coarse.contains("48.0"))
        assertTrue(coarse.contains("diffSum > 2.35"))
        // Segunda pasada lejana: sin ella el alcance real desde cero era 36px.
        assertTrue(coarse.contains("Stage 1b"))

        assertTrue(fine.contains("refineTensorFlow"))
        assertTrue(fine.contains("fbErrPx"))

        // Paso 1/C: competición de hipótesis en el fine-refine. En una frontera
        // de movimiento los vecinos del campo grueso son hipótesis reales y
        // distintas: promediarlas daba un vector que no es de ningún objeto
        // (deformación de goma). Ahora gana la que explica el frame.
        assertTrue(fine.contains("bestHypVel"))
        assertTrue(fine.contains("hypGain < 0.80 && hypGapPx > 1.5"))

        // Paso 1/D: capa de realismo. Un sintetizado se delata por nítido, sin
        // barrido de obturador y demasiado limpio; las tres se corrigen aquí.
        assertTrue(synth.contains("uShutterAngle"))
        assertTrue(synth.contains("detailBand"))
        assertTrue(synth.contains("hash12"))
        // El grano no puede usar sin()/exp(): el motor prohíbe transcendentales.
        assertFalse(synth.contains("sin("))
        assertFalse(synth.contains("exp("))
        // El obturador y el detalle miran AMBOS extremos (no solo curr).
        assertTrue(synth.contains("refP - avgP * 0.25"))
        // El blur de obturador vive en el sintetizador, no duplicado en el presente.
        assertFalse(present.contains("blurVec"))

        // Pass C2 (síntesis): comparte el campo de movimiento estabilizado con el
        // Pass C2 (síntesis): comparte el campo de movimiento estabilizado con el
        // presente — si cada uno calculase su propio vector, la fase del warp y
        // los gates se desalinearían (vibración).
        assertTrue(synth.contains("gatherStabilizedMotion"))
        // El synth se compila tal cual: los espacios del trimIndent() sobran y
        // el contrato del proyecto es empiece por la versión (el normalizador de
        // allShadersForVerification lo garantiza; aquí se verifica el crudo).
        assertTrue(synth.trimIndent().trimStart('\n', ' ').startsWith("#version 100"))
        // El presente consume la síntesis: ya no deforma por su cuenta.
        assertTrue(present.contains("uTexSynth"))
        assertTrue(present.contains("texture2D(uTexSynth, uv).rgb"))
        assertFalse(present.contains("vec3 realFrame = texture2D(uTexCurr, uv).rgb"))

        // Paso 1/B: síntesis context-aware sobre la TRAYECTORIA real. Sustituye el
        // warp de 2 taps por una mezcla de candidatos pesados por consistencia
        // bidireccional — así el hueco se rellena con el contenido correcto, que
        // siempre está desplazado sobre la propia línea de movimiento.
        // Peso RELATIVO al mejor coste y al cuadrado (antes: absoluto por
        // candidato, que promediaba los 9 y lavaba los bordes).
        assertTrue(synth.contains("1.0 / (1.0 + relCost * invTemp)"))
        assertTrue(synth.contains("acc / max(wSum, 0.0001)"))
        // Sin exp(): el peso es racional a propósito (coste transcendental).
        assertFalse(synth.contains("exp("))
        // Atajo para zonas sin movimiento: 2 taps, no 10.
        assertTrue(synth.contains("if (speedPx < 0.75 || uSplatQuality < 0.5)"))

        // El arco de aceleración (curvedOffset) se eliminó: abombaba la
        // trayectoria a mitad del intervalo y originaba balanceo/vibración.
        assertFalse(present.contains("curvedAccel"))
        assertFalse(present.contains("curvedOffset"))
        // El escudo de disociación (occMask) vive en el SINTETIZADOR: el presente
        // ya no deforma la imagen, solo consume la que C2 produjo.
        assertFalse(present.contains("occMask"))
        assertTrue(synth.contains("occMask"))
        // Gate por confianza + hold limpio: sin flujo fiable se muestra el
        // frame real más cercano en vez de deformar con ruido (barrido).
        assertTrue(present.contains("confGate"))
        assertTrue(present.contains("cleanHold"))
        assertTrue(present.contains("reconstruct4kPattern"))
        assertTrue(present.contains("cleanSignalGuard"))
        assertTrue(present.contains("uBloomIntensity"))
        assertTrue(present.contains("uFusedBlurIntensity"))

        // Fuerza de interpolación MEMC presente en el shader y en el snapshot vivo
        assertTrue(present.contains("uWarpStrength"))
        assertTrue(present.contains("extractHighlight"))
        assertTrue(present.contains("warpP"))
        assertTrue(present.contains("warpC"))
        // El escudo de disociación (occMask) se calcula en el SINTETIZADOR: el
        // presente ya no deforma, solo consume su salida.
        assertFalse(present.contains("occMask"))
        assertTrue(synth.contains("occMask"))
        assertFalse("El blur ya no debe muestrear uv sin deformar", present.contains("texture2D(uTexCurr, clamp(uv - blurVec"))
        assertFalse("El bloom ya no debe muestrear uv sin deformar", present.contains("texture2D(uTexCurr, clamp(uv + vec2( bStep.x"))

        // Atomic 0ms live snapshot carries frameInterpolation, aspectMode, and playbackSpeed
        val cfg = VideoEnhancementConfig(
            frameInterpolation = FrameInterpolationMode.HZ_120,
            aspectMode = VideoAspectMode.FILL,
            playbackSpeed = 1.25f,
            dlss4kUpscale = true
        )
        LiveVideoEnhancementManager.syncFromConfig(cfg)
        val snap = LiveVideoEnhancementManager.currentSnapshot()
        assertEquals(FrameInterpolationMode.HZ_120, snap.frameInterpolation)
        assertEquals(VideoAspectMode.FILL, snap.aspectMode)
        assertEquals(1.25f, snap.playbackSpeed, 0.001f)
        assertTrue(snap.dlss4kUpscale)
        LiveVideoEnhancementManager.syncFromConfig(VideoEnhancementConfig())
    }

    @Test
    fun cleanPanelMultiple_exactModesUseFullPanelWhenItDividesCleanly() {
        // 30p 2x en panel 120 Hz: 4 rebanadas limpias -> 120 Hz (no 60 bloqueado)
        assertEquals(120f, VSyncPhasePacer.cleanPanelMultipleOutputHz(30f, 1, 120f), 0.001f)
        // 24p 2x en 120 Hz: 5 rebanadas limpias -> 120 Hz
        assertEquals(120f, VSyncPhasePacer.cleanPanelMultipleOutputHz(24f, 1, 120f), 0.001f)
        // 24p 3x en 120 Hz: 5 rebanadas -> 120 Hz
        assertEquals(120f, VSyncPhasePacer.cleanPanelMultipleOutputHz(24f, 2, 120f), 0.001f)
        // 25p en 120 Hz no divide limpio: se respeta el múltiplo del modo (2x = 50)
        assertEquals(50f, VSyncPhasePacer.cleanPanelMultipleOutputHz(25f, 1, 120f), 0.001f)
        // Panel 60 Hz con 30p 2x: múltiplo del modo (60) sin pasarse del panel
        assertEquals(60f, VSyncPhasePacer.cleanPanelMultipleOutputHz(30f, 1, 60f), 0.001f)
        // Y el objetivo del pacer para el modo exacto usa ese mismo Hz
        assertEquals(
            120f,
            VSyncPhasePacer.computeDesiredOutputHz(FrameInterpolationMode.X2_ONE_MID, 30f, 120f),
            0.001f
        )
    }

    @Test
    fun panelClamp_120HzModeNeverExceedsRealPanelRefresh() {
        // Panel de 60 Hz: pedir 120 Hz ya no se anuncia como 120 objetivo.
        assertEquals(
            60f,
            VSyncPhasePacer.computeDesiredOutputHz(FrameInterpolationMode.HZ_120, 24f, 60f),
            0.001f
        )
        assertEquals(
            60f,
            VSyncPhasePacer.computeDesiredOutputHz(FrameInterpolationMode.HZ_90, 24f, 60f),
            0.001f
        )
        // Panel de 120 Hz: objetivo 120 honesto.
        assertEquals(
            120f,
            VSyncPhasePacer.computeDesiredOutputHz(FrameInterpolationMode.HZ_120, 24f, 120f),
            0.001f
        )
        // Panel de 90 Hz: 120 baja a 90 (escalón real del panel).
        assertEquals(90f, VSyncPhasePacer.clampToSupportedHz(120f, 90f), 0.001f)
        assertEquals(120f, VSyncPhasePacer.clampToSupportedHz(120f, 120f), 0.001f)
        assertEquals(60f, VSyncPhasePacer.clampToSupportedHz(90f, 60f), 0.001f)
        assertEquals(0f, VSyncPhasePacer.clampToSupportedHz(0f, 120f), 0.001f)

        // Capacidad del panel = máximo de supportedModes, no el modo activo.
        assertEquals(120f, VSyncPhasePacer.maxSupportedRefreshHz(listOf(60f, 90f, 120f, 60f)), 0.001f)
        assertEquals(0f, VSyncPhasePacer.maxSupportedRefreshHz(emptyList<Float>()), 0.001f)

        // UI/pacer/frame-rate comparten la misma escalera vía VideoEnhancementMath.
        assertEquals(
            60,
            VideoEnhancementMath.effectiveHzOnPanel(24f, FrameInterpolationMode.HZ_120, 60f)
        )
        assertEquals(
            120,
            VideoEnhancementMath.effectiveHzOnPanel(24f, FrameInterpolationMode.HZ_120, 120f)
        )
        // 24p en modo 2x exacto pide 48 (no 120 forzado); en panel de 90 cabe entero.
        assertEquals(
            48,
            VideoEnhancementMath.effectiveHzOnPanel(24f, FrameInterpolationMode.X2_ONE_MID, 90f)
        )
    }

    @Test
    fun scheduledPairStart_anchoredToCaptureNotFlowDeliveryLatency() {
        val period = 41_666_667L // 24p
        val currCapture = 1_000_000_000L
        // El flujo tarda 18 ms (una GPU lenta): si el alpha se anclara a la
        // entrega, el par empezaría en fase 0 con 18 ms de retraso respecto a
        // su posición temporal real → retroceso del movimiento en cada par.
        // Anclado a la captura: el inicio es currCapture + period SIEMPRE,
        // sin importar cuándo llega la entrega.
        val startLate = VSyncPhasePacer.scheduledPairStartNs(
            pairCurrCaptureNs = currCapture,
            sourcePeriodNs = period,
            previousStartNs = 0L,
            nowNs = currCapture + 18_000_000L
        )
        assertEquals(currCapture + period, startLate)
        val startEarly = VSyncPhasePacer.scheduledPairStartNs(
            pairCurrCaptureNs = currCapture,
            sourcePeriodNs = period,
            previousStartNs = 0L,
            nowNs = currCapture + 3_000_000L
        )
        assertEquals(startLate, startEarly)

        // Cadencia regular: el siguiente par (capturado un periodo después)
        // empieza exactamente un periodo después que el anterior.
        val nextStart = VSyncPhasePacer.scheduledPairStartNs(
            pairCurrCaptureNs = currCapture + period,
            sourcePeriodNs = period,
            previousStartNs = startLate,
            nowNs = currCapture + period + 9_000_000L
        )
        assertEquals(startLate + period, nextStart)

        // Jitter de captura que haría retroceder el inicio (curr capturado
        // antes de lo que el inicio programado permite): la monotonía fuerza
        // prev + period, el movimiento nunca va hacia atrás.
        val clamped = VSyncPhasePacer.scheduledPairStartNs(
            pairCurrCaptureNs = currCapture - 5_000_000L,
            sourcePeriodNs = period,
            previousStartNs = startLate,
            nowNs = currCapture + period
        )
        assertEquals(startLate + period, clamped)
    }

    @Test
    fun liveTuning_interpolationStrengthNormalizesAndDefaults() {
        val def = LiveEnhancementTuning()
        assertEquals(1.0f, def.interpolationStrength, 0.001f)
        assertTrue(def.isDefault)
        assertEquals(
            0f,
            LiveEnhancementTuning(interpolationStrength = -0.5f).normalized().interpolationStrength,
            0.001f
        )
        assertEquals(
            LiveEnhancementTuning.MAX_INTERPOLATION_MULTIPLIER,
            LiveEnhancementTuning(interpolationStrength = 9f).normalized().interpolationStrength,
            0.001f
        )
        assertFalse(LiveEnhancementTuning(interpolationStrength = 0.4f).isDefault)
    }

    @Test
    fun panelHzForTarget_neverDowngradesBelowTargetWhenHigherModeExists() {
        // 24p×3 = 72 Hz en panel 60/120: debe pedir 120 (emisión fraccional del
        // pacer), NO degradar a 60 como hacía la escalera fija.
        assertEquals(120f, VSyncPhasePacer.panelHzForTarget(72f, listOf(60f, 120f)), 0.001f)
        // Objetivo exacto presente: ese modo.
        assertEquals(60f, VSyncPhasePacer.panelHzForTarget(60f, listOf(60f, 120f)), 0.001f)
        assertEquals(90f, VSyncPhasePacer.panelHzForTarget(90f, listOf(60f, 90f, 120f)), 0.001f)
        // Nada llega: el máximo del panel.
        assertEquals(90f, VSyncPhasePacer.panelHzForTarget(120f, listOf(60f, 90f)), 0.001f)
        // Sin modos / sin objetivo: 0 (el caller cae a la escalera clásica).
        assertEquals(0f, VSyncPhasePacer.panelHzForTarget(72f, emptyList()), 0.001f)
        assertEquals(0f, VSyncPhasePacer.panelHzForTarget(0f, listOf(60f, 120f)), 0.001f)
        // Basura fuera de rango se ignora.
        assertEquals(120f, VSyncPhasePacer.panelHzForTarget(72f, listOf(0f, 60f, 900f, 120f)), 0.001f)
    }

    @Test
    fun quantizeNearestMidPhase_centersStepsOnIdealInstants() {
        // Mismos valores que quantizeExactMidPhase en zona segura…
        assertEquals(0.0f, VSyncPhasePacer.quantizeNearestMidPhase(0.20f, 2), 0.001f)
        assertEquals(0.5f, VSyncPhasePacer.quantizeNearestMidPhase(0.65f, 2), 0.001f)
        assertEquals(0.0f, VSyncPhasePacer.quantizeNearestMidPhase(0.15f, 3), 0.001f)
        assertEquals(1f / 3f, VSyncPhasePacer.quantizeNearestMidPhase(0.45f, 3), 0.001f)
        assertEquals(2f / 3f, VSyncPhasePacer.quantizeNearestMidPhase(0.85f, 3), 0.001f)
        // …y centrado en los bordes: 0.26 en 5 rebanadas está más cerca de 0.2 que de 0.
        assertEquals(0.2f, VSyncPhasePacer.quantizeNearestMidPhase(0.26f, 5), 0.001f)
        assertEquals(0.0f, VSyncPhasePacer.quantizeNearestMidPhase(0.09f, 5), 0.001f)
        // Nunca llega a 1.0: el 1.0 es el alpha 0 del par siguiente.
        assertEquals(0.8f, VSyncPhasePacer.quantizeNearestMidPhase(1.0f, 5), 0.001f)
        assertEquals(1.0f, VSyncPhasePacer.quantizeNearestMidPhase(0.5f, 1), 0.001f)
    }

    @Test
    fun fractionalCadence_centeredBresenhamNoInitialBurst() {
        // 60 Hz sobre panel 120: debe emitir en los vsync pares, parejo.
        // La semilla antigua (1.0) emitía los dos primeros seguidos (ráfaga).
        val pacer = VSyncPhasePacer()
        pacer.setDeclaredSourceFps(24f)
        pacer.onSourceFrameArrived(arrivalNs = 0L)
        pacer.onSourceFrameArrived(arrivalNs = 41_666_667L)

        val emits = mutableListOf<Boolean>()
        var vsyncNs = 50_000_000L
        repeat(6) {
            emits += pacer.onVsyncTick(
                vsyncNs = vsyncNs,
                mode = FrameInterpolationMode.HZ_60,
                displayRefreshHz = 120f,
                isPlaying = true
            ).shouldRender
            vsyncNs += 8_333_333L
        }
        assertEquals(listOf(true, false, true, false, true, false), emits)
    }
}
