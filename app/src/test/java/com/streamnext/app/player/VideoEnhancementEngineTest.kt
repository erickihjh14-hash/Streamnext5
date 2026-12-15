package com.streamnext.app.player

import androidx.media3.common.C
import com.streamnext.app.core.AppNetworkOptimizer
import com.streamnext.app.core.CompatTier
import com.streamnext.app.core.DevicePerformanceProfile
import com.streamnext.app.core.NetworkDataMode
import com.streamnext.app.core.NetworkEnvironmentSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoEnhancementEngineTest {

    @Test
    fun computeInterpolationSchedule_locks24FpsToStable120FpsAnd144Fps() {
        // 24 FPS (~41,666 us) targeting 120 Hz -> exactly 4 interpolated + 1 real = 5x (120 FPS)
        var phase = VideoEnhancementMath.INITIAL_PHASE_ACCUMULATOR
        repeat(12) { frameIdx ->
            val prev = frameIdx * 41_666L
            val curr = prev + 41_666L
            val result = VideoEnhancementMath.computeInterpolationSchedule(
                previousPtsUs = prev,
                currentPtsUs = curr,
                targetHz = 120,
                phaseAccumulator = phase
            )
            phase = result.nextPhaseAccumulator
            assertEquals(4, result.subFrames.size)
            assertEquals(0.2f, result.subFrames[0].alpha, 0.001f)
            assertEquals(0.4f, result.subFrames[1].alpha, 0.001f)
            assertEquals(0.6f, result.subFrames[2].alpha, 0.001f)
            assertEquals(0.8f, result.subFrames[3].alpha, 0.001f)
            var lastTs = prev
            result.subFrames.forEach { sf ->
                assertTrue(sf.ptsUs > lastTs && sf.ptsUs < curr)
                lastTs = sf.ptsUs
            }
        }

        // 24 FPS targeting 144 Hz -> exactly 5 interpolated + 1 real = 6x (144 FPS)
        val res144 = VideoEnhancementMath.computeInterpolationSchedule(0L, 41_667L, targetHz = 144)
        assertEquals(5, res144.subFrames.size)
        assertEquals(1f / 6f, res144.subFrames.first().alpha, 0.001f)
        assertEquals(5f / 6f, res144.subFrames.last().alpha, 0.001f)
    }

    @Test
    fun computeInterpolationSchedule_tracksExactAverageCadenceFor60HzAnd90HzAndSpeedScaling() {
        // 24 FPS -> 90 Hz over 4 consecutive frames emits 15 total frames (3.75x = 90.0 FPS)
        var phase90 = VideoEnhancementMath.INITIAL_PHASE_ACCUMULATOR
        var totalFrames90 = 0
        repeat(4) { i ->
            val prev = i * 41_667L
            val curr = prev + 41_667L
            val r = VideoEnhancementMath.computeInterpolationSchedule(prev, curr, 90, phase90)
            phase90 = r.nextPhaseAccumulator
            totalFrames90 += r.subFrames.size + 1
        }
        assertEquals(15, totalFrames90)

        // 24 FPS -> 60 Hz over 2 consecutive frames emits 5 total frames (2.5x = 60.0 FPS)
        var phase60 = VideoEnhancementMath.INITIAL_PHASE_ACCUMULATOR
        var totalFrames60 = 0
        repeat(2) { i ->
            val prev = i * 41_667L
            val curr = prev + 41_667L
            val r = VideoEnhancementMath.computeInterpolationSchedule(prev, curr, 60, phase60)
            phase60 = r.nextPhaseAccumulator
            totalFrames60 += r.subFrames.size + 1
        }
        assertEquals(5, totalFrames60)

        // 60 FPS source passes through unmodified when targetHz is 60, but doubles when targetHz is 120
        val passthrough60 = VideoEnhancementMath.computeInterpolationSchedule(0L, 16_667L, targetHz = 60)
        assertTrue(passthrough60.subFrames.isEmpty())

        val double60to120 = VideoEnhancementMath.computeInterpolationSchedule(0L, 16_667L, targetHz = 120)
        assertEquals(1, double60to120.subFrames.size)
        assertEquals(0.5f, double60to120.subFrames.single().alpha, 0.001f)

        // At 1.5x playback speed targeting 120Hz (effective media target 80Hz -> ~3.33x on 24fps)
        val fast120 = VideoEnhancementMath.computeInterpolationSchedule(0L, 41_667L, targetHz = 120, playbackSpeed = 1.5f)
        assertTrue(fast120.subFrames.size in 2..3)
    }

    @Test
    fun computeInterpolationSchedule_rejectsFirstFrameSeekGapsAndOffMode() {
        assertTrue(VideoEnhancementMath.computeInterpolationSchedule(C.TIME_UNSET, 41_666L, 120).subFrames.isEmpty())
        assertTrue(VideoEnhancementMath.computeInterpolationSchedule(41_666L, C.TIME_UNSET, 120).subFrames.isEmpty())
        assertTrue(VideoEnhancementMath.computeInterpolationSchedule(0L, 250_000L, 120).subFrames.isEmpty())
        assertTrue(VideoEnhancementMath.computeInterpolationSchedule(200_000L, 180_000L, 120).subFrames.isEmpty())
        assertTrue(VideoEnhancementMath.computeInterpolationSchedule(0L, 41_666L, targetHz = 0).subFrames.isEmpty())
    }

    @Test
    fun recommendedDefaultConfig_activatesRealInterpolationHdrBloomAndMotionBlurPerDevice() {
        val flagshipHighHzCfg = VideoEnhancementMath.recommendedDefaultConfig(
            maxDisplayRefreshHz = 120f,
            isLowEnd = false,
            compatTier = CompatTier.FLAGSHIP
        )
        assertEquals(FrameInterpolationMode.HZ_120, flagshipHighHzCfg.frameInterpolation)
        // v1.2.1 Imagen Perfecta: calidad activa por defecto con valores
        // sanos (HDR equilibrado + limpieza suave); bloom/motion blur OFF.
        assertEquals(BloomMode.OFF, flagshipHighHzCfg.bloomMode)
        assertEquals(MotionBlurMode.OFF, flagshipHighHzCfg.motionBlurMode)
        assertEquals(DlssMode.OFF, flagshipHighHzCfg.dlssMode)
        assertEquals(HdrMode.DYNAMIC, flagshipHighHzCfg.hdrMode)
        assertEquals(DeblockMode.SOFT, flagshipHighHzCfg.deblockMode)
        assertEquals(DebandMode.STANDARD, flagshipHighHzCfg.debandMode)
        assertTrue(flagshipHighHzCfg.hdrColorConfig.saturation <= 1.08f)
        assertTrue(flagshipHighHzCfg.hdrColorConfig.brightness <= 0.0f)
        assertTrue(flagshipHighHzCfg.hdrColorConfig.highlightProtection >= 0.85f)
        assertEquals(DolbyAtmosMode.MOVIE, flagshipHighHzCfg.dolbyAtmosMode)

        val mainstreamHighHzCfg = VideoEnhancementMath.recommendedDefaultConfig(
            maxDisplayRefreshHz = 120f,
            isLowEnd = false,
            compatTier = CompatTier.MAINSTREAM
        )
        // V5: un teléfono normal de 120 Hz SÍ interpola por defecto (antes OFF
        // → se quedaba en los 24 fps de la fuente).
        assertEquals(FrameInterpolationMode.HZ_120, mainstreamHighHzCfg.frameInterpolation)
        assertEquals(BloomMode.OFF, mainstreamHighHzCfg.bloomMode)
        assertEquals(MotionBlurMode.OFF, mainstreamHighHzCfg.motionBlurMode)
        assertEquals(DlssMode.OFF, mainstreamHighHzCfg.dlssMode)
        assertEquals(HdrMode.DYNAMIC, mainstreamHighHzCfg.hdrMode)
        assertEquals(DolbyAtmosMode.MOVIE, mainstreamHighHzCfg.dolbyAtmosMode)

        val standardCfg = VideoEnhancementMath.recommendedDefaultConfig(maxDisplayRefreshHz = 60f, isLowEnd = false)
        assertEquals(FrameInterpolationMode.HZ_60, standardCfg.frameInterpolation)
        assertEquals(BloomMode.OFF, standardCfg.bloomMode)
        assertEquals(MotionBlurMode.OFF, standardCfg.motionBlurMode)
        assertEquals(DlssMode.OFF, standardCfg.dlssMode)
        assertEquals(HdrMode.DYNAMIC, standardCfg.hdrMode)
        assertEquals(DolbyAtmosMode.MOVIE, standardCfg.dolbyAtmosMode)

        // Gama baja: sin interpolación ni efectos pesados por defecto
        val lowEndCfg = VideoEnhancementMath.recommendedDefaultConfig(maxDisplayRefreshHz = 120f, isLowEnd = true)
        assertEquals(FrameInterpolationMode.OFF, lowEndCfg.frameInterpolation)
        assertEquals(BloomMode.OFF, lowEndCfg.bloomMode)
        assertEquals(MotionBlurMode.OFF, lowEndCfg.motionBlurMode)
        assertEquals(DlssMode.OFF, lowEndCfg.dlssMode)
        assertEquals(HdrMode.OFF, lowEndCfg.hdrMode)
        assertEquals(DolbyAtmosMode.MOVIE, lowEndCfg.dolbyAtmosMode)

        // Preset de gama baja de 1 toque: Motion Blur Cinematográfico sin Bloom ni carga de interpolación pesada
        val lowEndPreset = VideoEnhancementMath.lowEndMotionBlurPreset()
        assertEquals(FrameInterpolationMode.OFF, lowEndPreset.frameInterpolation)
        assertEquals(BloomMode.OFF, lowEndPreset.bloomMode)
        assertEquals(MotionBlurMode.CINEMATIC, lowEndPreset.motionBlurMode)
        assertEquals(DlssMode.PERFORMANCE, lowEndPreset.dlssMode)
        assertEquals(HdrMode.OFF, lowEndPreset.hdrMode)
        assertEquals(DolbyAtmosMode.MOVIE, lowEndPreset.dolbyAtmosMode)
        val lowEndEffects = VideoEnhancementMath.buildVideoEffects(lowEndPreset)
        assertEquals(2, lowEndEffects.size)
        assertTrue(lowEndEffects[0] is MotionBlurGlEffect)
        assertTrue(lowEndEffects[1] is DlssGlEffect)

        // Preset Cinema Max: incluye HDR Dolby Vision + 120Hz + DLSS Calidad al final + Atmos Max
        val maxPreset = VideoEnhancementMath.cinemaMaxPreset()
        assertEquals(FrameInterpolationMode.HZ_120, maxPreset.frameInterpolation)
        assertEquals(HdrMode.VIVID, maxPreset.hdrMode)
        assertEquals(DlssMode.QUALITY, maxPreset.dlssMode)
        assertEquals(DolbyAtmosMode.MAX_SPATIAL, maxPreset.dolbyAtmosMode)
        val maxEffects = VideoEnhancementMath.buildVideoEffects(maxPreset)
        assertEquals(5, maxEffects.size)
        assertTrue(maxEffects.last() is DlssGlEffect)

        // Preset Ultra Fluidez Cinema: 120Hz Flow + 180° IGN Blur + Dual-Kawase Bloom + HDR Cinema + DLSS
        val fluidPreset = VideoEnhancementMath.ultraFluidCinemaPreset()
        assertEquals(FrameInterpolationMode.HZ_120, fluidPreset.frameInterpolation)
        assertEquals(MotionBlurMode.CINEMATIC, fluidPreset.motionBlurMode)
        assertEquals(BloomMode.CINEMA, fluidPreset.bloomMode)
        assertEquals(HdrMode.CINEMA, fluidPreset.hdrMode)
        assertEquals(DlssMode.BALANCED, fluidPreset.dlssMode)
        val fluidEffects = VideoEnhancementMath.buildVideoEffects(fluidPreset)
        assertEquals(5, fluidEffects.size)
        assertTrue(fluidEffects[0] is FrameInterpolationGlEffect)
        assertTrue(fluidEffects[1] is MotionBlurGlEffect)
        assertTrue(fluidEffects[3] is BloomGlEffect)
        assertTrue(fluidEffects.last() is DlssGlEffect)
    }

    @Test
    fun selectPreferredDisplayModeId_matchesTargetHzAtCurrentResolution() {
        val modes = listOf(
            DisplayModeCandidate(modeId = 1, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 60f),
            DisplayModeCandidate(modeId = 2, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 90f),
            DisplayModeCandidate(modeId = 3, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 120f),
            DisplayModeCandidate(modeId = 4, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 144f),
            DisplayModeCandidate(modeId = 9, physicalWidth = 720, physicalHeight = 1600, refreshRate = 120f)
        )

        assertNull(VideoEnhancementMath.selectPreferredDisplayModeId(modes, 1080, 2400, 0))
        assertEquals(1, VideoEnhancementMath.selectPreferredDisplayModeId(modes, 1080, 2400, 60))
        assertEquals(2, VideoEnhancementMath.selectPreferredDisplayModeId(modes, 1080, 2400, 90))
        assertEquals(3, VideoEnhancementMath.selectPreferredDisplayModeId(modes, 1080, 2400, 120))
        assertEquals(4, VideoEnhancementMath.selectPreferredDisplayModeId(modes, 1080, 2400, 144))
    }

    @Test
    fun buildVideoEffects_constructsInterpolationAndBloomChainAndChecksNoOp() {
        assertTrue(VideoEnhancementMath.buildVideoEffects(VideoEnhancementConfig()).isEmpty())

        listOf(
            FrameInterpolationMode.HZ_60,
            FrameInterpolationMode.HZ_90,
            FrameInterpolationMode.HZ_120,
            FrameInterpolationMode.HZ_144
        ).forEach { mode ->
            val effects = VideoEnhancementMath.buildVideoEffects(
                VideoEnhancementConfig(
                    frameInterpolation = mode,
                    bloomMode = BloomMode.CINEMA
                )
            )
            assertEquals(2, effects.size)
            val interp = effects[0] as? FrameInterpolationGlEffect
            val bloom = effects[1] as? BloomGlEffect
            assertNotNull(interp)
            assertNotNull(bloom)
            assertEquals(false, interp!!.isNoOp(1920, 1080))
            assertEquals(false, bloom!!.isNoOp(1920, 1080))
        }

        // Full chain with DLSS LAST so detail restoration counteracts any softening from blur & bloom
        val fullPipeline = VideoEnhancementMath.buildVideoEffects(
            VideoEnhancementConfig(
                frameInterpolation = FrameInterpolationMode.HZ_120,
                motionBlurMode = MotionBlurMode.CINEMATIC,
                hdrMode = HdrMode.CINEMA,
                dlssMode = DlssMode.QUALITY,
                bloomMode = BloomMode.CINEMA
            )
        )
        assertEquals(5, fullPipeline.size)
        assertTrue(fullPipeline[0] is FrameInterpolationGlEffect)
        assertTrue(fullPipeline[1] is MotionBlurGlEffect)
        assertTrue(fullPipeline[2] is HdrGlEffect)
        assertTrue(fullPipeline[3] is BloomGlEffect)
        assertTrue(fullPipeline[4] is DlssGlEffect)

        // HDR can operate independently and OFF is no-op
        val hdrOnly = VideoEnhancementMath.buildVideoEffects(
            VideoEnhancementConfig(hdrMode = HdrMode.VIVID)
        )
        assertEquals(1, hdrOnly.size)
        assertTrue(hdrOnly.single() is HdrGlEffect)
        assertEquals(false, (hdrOnly.single() as HdrGlEffect).isNoOp(1920, 1080))
        assertTrue(HdrGlEffect(HdrMode.OFF).isNoOp(1920, 1080))

        // Motion Blur can operate independently as low-end alternative to Bloom
        val motionBlurOnly = VideoEnhancementMath.buildVideoEffects(
            VideoEnhancementConfig(motionBlurMode = MotionBlurMode.CINEMATIC)
        )
        assertEquals(1, motionBlurOnly.size)
        assertTrue(motionBlurOnly.single() is MotionBlurGlEffect)
        assertEquals(false, (motionBlurOnly.single() as MotionBlurGlEffect).isNoOp(1920, 1080))
        assertTrue(MotionBlurGlEffect(MotionBlurMode.OFF).isNoOp(1920, 1080))

        // DLSS can operate independently
        val dlssOnly = VideoEnhancementMath.buildVideoEffects(
            VideoEnhancementConfig(dlssMode = DlssMode.BALANCED)
        )
        assertEquals(1, dlssOnly.size)
        assertTrue(dlssOnly.single() is DlssGlEffect)
        assertEquals(false, (dlssOnly.single() as DlssGlEffect).isNoOp(1920, 1080))
        assertTrue(DlssGlEffect(DlssMode.OFF).isNoOp(1920, 1080))

        // Bloom can also operate independently without interpolation
        val bloomOnly = VideoEnhancementMath.buildVideoEffects(
            VideoEnhancementConfig(frameInterpolation = FrameInterpolationMode.OFF, bloomMode = BloomMode.VIVID)
        )
        assertEquals(1, bloomOnly.size)
        assertTrue(bloomOnly.single() is BloomGlEffect)

        assertTrue(FrameInterpolationGlEffect(FrameInterpolationMode.OFF).isNoOp(1920, 1080))
        assertTrue(BloomGlEffect(BloomMode.OFF).isNoOp(1920, 1080))
    }

    @Test
    fun dolbyAtmosAcousticProfile_computesSpatialBandsAndMbGain() {
        assertTrue(DolbyAtmosAcousticProfile.computeEightBandCurve(DolbyAtmosMode.OFF).isEmpty())
        assertEquals(0, DolbyAtmosAcousticProfile.interpolateGainMb(60f, DolbyAtmosMode.OFF))

        val movieBands = DolbyAtmosAcousticProfile.computeEightBandCurve(DolbyAtmosMode.MOVIE)
        val maxBands = DolbyAtmosAcousticProfile.computeEightBandCurve(DolbyAtmosMode.MAX_SPATIAL)
        assertEquals(8, movieBands.size)
        assertEquals(8, maxBands.size)
        // Sub-bass (55 Hz) and dialogue (3.6 kHz) boosts scale up in MAX_SPATIAL
        assertTrue(maxBands.first().gainDb > movieBands.first().gainDb)
        assertTrue(DolbyAtmosAcousticProfile.interpolateGainMb(3600f, DolbyAtmosMode.MAX_SPATIAL) >= 400)
    }

    @Test
    fun recommendedDefaultConfig_andBuildEffects_activateFullCinemaPurePipeline() {
        val flagshipCfg = VideoEnhancementMath.recommendedDefaultConfig(
            maxDisplayRefreshHz = 120f,
            isLowEnd = false,
            compatTier = CompatTier.FLAGSHIP
        )
        assertEquals(FrameInterpolationMode.HZ_120, flagshipCfg.frameInterpolation)
        // v1.2.1 Imagen Perfecta: interpola + HDR equilibrado + limpieza
        // suave siempre activos por defecto (bloom/motion blur/DLSS OFF).
        assertEquals(HdrMode.DYNAMIC, flagshipCfg.hdrMode)
        assertEquals(BloomMode.OFF, flagshipCfg.bloomMode)
        assertEquals(DlssMode.OFF, flagshipCfg.dlssMode)
        assertEquals(MotionBlurMode.OFF, flagshipCfg.motionBlurMode)
        assertEquals(DolbyAtmosMode.MOVIE, flagshipCfg.dolbyAtmosMode)
        assertTrue(flagshipCfg.hasActiveGlEffects)
        val flagshipEffects = VideoEnhancementMath.buildVideoEffects(flagshipCfg)
        assertTrue(flagshipEffects.any { it is FrameInterpolationGlEffect })

        val standardCfg = VideoEnhancementMath.recommendedDefaultConfig(
            maxDisplayRefreshHz = 60f,
            isLowEnd = false
        )
        // Panel de 60 Hz: interpola a 60 + Imagen Perfecta, sin blur ni DLSS
        assertEquals(FrameInterpolationMode.HZ_60, standardCfg.frameInterpolation)
        assertEquals(HdrMode.DYNAMIC, standardCfg.hdrMode)
        assertEquals(BloomMode.OFF, standardCfg.bloomMode)
        assertEquals(DlssMode.OFF, standardCfg.dlssMode)
        assertEquals(MotionBlurMode.OFF, standardCfg.motionBlurMode)
        assertTrue(standardCfg.hasActiveGlEffects)
        val standardEffects = VideoEnhancementMath.buildVideoEffects(standardCfg)
        assertTrue(standardEffects.any { it is FrameInterpolationGlEffect })
    }

    @Test
    fun glEffectHealthState_degradesOnlyFailingEffectAndKeepsRemainingPipelineActive() {
        // Config explícita con los 4 efectos activos (los defaults v1.1.0 ya
        // no los traen encendidos; aquí se prueba la lógica de degradación).
        val config = VideoEnhancementConfig(
            frameInterpolation = FrameInterpolationMode.HZ_120,
            bloomMode = BloomMode.SOFT,
            motionBlurMode = MotionBlurMode.OFF,
            dlssMode = DlssMode.BALANCED,
            hdrMode = HdrMode.DYNAMIC,
            dolbyAtmosMode = DolbyAtmosMode.MOVIE
        )

        // 1st failure: ONLY FrameInterpolation drops to LIGHTWEIGHT, pipeline stays intact
        // (Motion blur está OFF por defecto → 4 efectos: interp, HDR, bloom, DLSS)
        val step1 = GlEffectHealthState().degradeForFailure(config, isLowEnd = false)
        assertEquals(GlEffectTier.LIGHTWEIGHT, step1.tierFor(GlEffectKind.FRAME_INTERPOLATION))
        assertEquals(GlEffectTier.FULL, step1.tierFor(GlEffectKind.BLOOM))
        assertEquals(GlEffectTier.FULL, step1.tierFor(GlEffectKind.HDR))
        assertEquals(GlEffectTier.FULL, step1.tierFor(GlEffectKind.DLSS))
        assertEquals(4, VideoEnhancementMath.buildVideoEffects(config, healthState = step1).size)

        // 2nd failure: ONLY FrameInterpolation is disabled; HDR, Bloom, DLSS stay active!
        val step2 = step1.degradeForFailure(config, isLowEnd = false)
        assertEquals(GlEffectTier.DISABLED, step2.tierFor(GlEffectKind.FRAME_INTERPOLATION))
        assertEquals(GlEffectTier.FULL, step2.tierFor(GlEffectKind.BLOOM))
        val survivingAfterStep2 = VideoEnhancementMath.buildVideoEffects(config, healthState = step2)
        assertEquals(3, survivingAfterStep2.size)
        assertFalse(survivingAfterStep2.any { it is FrameInterpolationGlEffect })
        assertTrue(survivingAfterStep2.any { it is HdrGlEffect })
        assertTrue(survivingAfterStep2.any { it is BloomGlEffect })
        assertTrue(survivingAfterStep2.any { it is DlssGlEffect })

        // 3rd failure: ONLY Bloom moves to LIGHTWEIGHT while HDR, DLSS remain FULL
        val step3 = step2.degradeForFailure(config, isLowEnd = false)
        assertEquals(GlEffectTier.LIGHTWEIGHT, step3.tierFor(GlEffectKind.BLOOM))
        assertEquals(GlEffectTier.FULL, step3.tierFor(GlEffectKind.HDR))

        // Resetting only HDR preserves existing isolation on Bloom/Interpolation
        val updatedConfig = config.copy(hdrMode = HdrMode.CINEMA)
        val afterUserTweak = step3.resetForChangedEffects(config, updatedConfig)
        assertEquals(GlEffectTier.DISABLED, afterUserTweak.tierFor(GlEffectKind.FRAME_INTERPOLATION))
        assertEquals(GlEffectTier.FULL, afterUserTweak.tierFor(GlEffectKind.HDR))
    }

    @Test
    fun allGlslShaders_startWithVersion100AtIndexZeroWithNoLeadingWhitespace() {
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        assertEquals(31, shaders.size)
        shaders.forEach { source ->
            assertTrue(
                "GLSL shader must begin with #version 100 at index 0, got: ${source.take(30)}",
                source.startsWith("#version 100\n") || source.startsWith("#version 100\r\n")
            )
            assertTrue("Shader must define main()", source.contains("void main()"))
            assertFalse("Shader must remain GLSL ES 2.0 compatible", source.contains("#version 300"))
        }
    }

    @Test
    fun upgradedShaders_useMultiPass2x2TensorFlowIgnBlurAndDualKawaseBloom() {
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        val opticalFlowInterp = shaders[2]
        val streamOptimizedInterp = shaders[3]
        val temporalMotionBlur = shaders[5]
        val lightweightMotionBlur = shaders[6]
        val bloomHigh = shaders[11]
        val bloomLow = shaders[12]
        val dlssHigh = shaders[14]
        val dlssLow = shaders[15]
        val interpFlowField = shaders[16]
        val interpFlowBilateral = shaders[17]
        val mbFlowField = shaders[18]
        val bloomPrefilter = shaders[19]
        val bloomKawaseDown = shaders[20]
        val bloomKawaseUp = shaders[21]

        // Frame Interpolation: quarter-res 3-stage 2x2 Hessian + FB consistency + bilateral flow smooth + linear warp
        assertTrue(interpFlowField.contains("estimatePerceptualFlow"))
        assertTrue(interpFlowField.contains("A * B - C * C"))
        assertTrue(interpFlowField.contains("fbErrPx"))
        assertTrue(interpFlowBilateral.contains("uTexFlowRaw"))
        assertTrue(opticalFlowInterp.contains("inBoundsWeight"))
        assertTrue(opticalFlowInterp.contains("uTexFlow"))
        assertFalse(streamOptimizedInterp.contains("smoothstep(0.0, 1.0, uAlpha)"))
        assertTrue(streamOptimizedInterp.contains("uTexFlow"))

        // Motion Blur: quarter-res 2x2 tensor flow + Jimenez IGN stochastic gather + McGuire dilation
        assertTrue(mbFlowField.contains("A * B - C * C"))
        assertTrue(temporalMotionBlur.contains("uTexPrev"))
        assertTrue(temporalMotionBlur.contains("uTexCurr"))
        assertTrue(temporalMotionBlur.contains("uTexFlow"))
        assertTrue(temporalMotionBlur.contains("uFrameTimeScale"))
        assertTrue(temporalMotionBlur.contains("52.9829189"))
        assertTrue(lightweightMotionBlur.contains("52.9829189"))
        assertTrue(lightweightMotionBlur.contains("uFrameTimeScale"))

        // Bloom: 4-level Dual-Kawase pyramid + Karis Average anti-firefly prefilter + filmic composite
        assertTrue(bloomPrefilter.contains("karisWeight"))
        assertTrue(bloomPrefilter.contains("softKneeExtract"))
        assertTrue(bloomKawaseDown.contains("0.125"))
        assertTrue(bloomKawaseUp.contains("uTexHigh"))
        assertTrue(bloomHigh.contains("uTexBloom"))
        assertTrue(bloomHigh.contains("filmicGlow"))
        assertTrue(bloomHigh.contains("specularMask"))
        assertTrue(bloomLow.contains("uTexBloom"))

        // HDR: shadow chroma noise-floor stabilization + skin shield
        val hdrHigh = shaders[8]
        val hdrLow = shaders[9]
        assertTrue(hdrHigh.contains("darkSafeScaled"))
        assertTrue(hdrHigh.contains("skinShield"))
        assertTrue(hdrLow.contains("skinShield"))

        // DLSS: edge-tangent anti-aliasing + FidelityFX CAS + deblocking + anti-ringing
        assertTrue(dlssHigh.contains("edgeTangent"))
        assertTrue(dlssHigh.contains("flatDeblock"))
        assertTrue(dlssHigh.contains("casAmp"))
        assertTrue(dlssHigh.contains("cleanChroma"))
        assertTrue(dlssLow.contains("signalGate"))
    }

    @Test
    fun colorFidelityAndGpuEfficiency_avoidClippingHazeAndExpensiveShaderBottlenecks() {
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        val opticalFlowInterp = shaders[2]
        val temporalMotionBlur = shaders[5]
        val lightweightMotionBlur = shaders[6]
        val hdrHigh = shaders[8]
        val hdrLow = shaders[9]
        val bloomHigh = shaders[11]
        val dlssHigh = shaders[14]
        val dlssLow = shaders[15]
        val bloomPrefilter = shaders[19]

        // HDR soft-knee highlight compression prevents burnt channels & washed colors
        assertTrue(hdrHigh.contains("finalOver"))
        assertTrue(hdrLow.contains("finalOver"))
        assertTrue(hdrHigh.contains("isSkinHue"))

        // Bloom keeps midtones clean (thresholds >= 0.68, tighter 0.14 soft-knee, single bilinear composite)
        assertTrue(BloomMode.SOFT.threshold >= 0.80f)
        assertTrue(BloomMode.CINEMA.threshold >= 0.72f)
        assertTrue(BloomMode.VIVID.threshold >= 0.65f)
        assertTrue(bloomPrefilter.contains("knee = 0.14"))
        assertFalse(bloomHigh.contains("uTexelSize * 1.75"))

        // Frame Interpolation omits static unwarped (pC+cC) contrast pulse, eliminates exp() & 0.5 snap pop
        val interpFlowBilateral = shaders[17]
        val streamOptimizedInterp = shaders[3]
        val bloomCompositeHigh = shaders[11]
        assertFalse(interpFlowBilateral.contains("exp("))
        assertTrue(interpFlowBilateral.contains("flowW"))
        assertFalse(opticalFlowInterp.contains("0.5 * (pC.rgb + cC.rgb)"))
        assertFalse(opticalFlowInterp.contains("step(0.5, uAlpha)"))
        assertTrue(opticalFlowInterp.contains("fDom"))
        assertTrue(opticalFlowInterp.contains("occAlpha"))
        assertFalse(streamOptimizedInterp.contains("step(0.5, uAlpha)"))
        assertTrue(streamOptimizedInterp.contains("softOcclusion"))
        val config120 = VideoEnhancementConfig(frameInterpolation = FrameInterpolationMode.HZ_120)
        val effects120 = VideoEnhancementMath.buildVideoEffects(config120)
        assertEquals(1, effects120.size)

        // Motion Blur uses UE5/McGuire 8-neighbor reconstruction, Tukey shutter & dual-frame anchor (zero exp())
        assertFalse(temporalMotionBlur.contains("exp("))
        assertFalse(lightweightMotionBlur.contains("exp("))
        assertFalse(dlssHigh.contains("exp("))
        assertTrue(temporalMotionBlur.contains("vTileAvg"))
        assertTrue(temporalMotionBlur.contains("tukeyWindow"))
        assertTrue(temporalMotionBlur.contains("prevTrail"))

        // Bloom uses 5-tap Jimenez Karis prefilter + spectral chroma preservation
        assertTrue(bloomPrefilter.contains("sC"))
        assertTrue(bloomCompositeHigh.contains("vividBloom"))

        // DLSS delivers visible sharpness without pre-blurring textured edges or excessive 15-tap reads
        assertTrue(DlssMode.PERFORMANCE.sharpness >= 0.55f)
        assertTrue(DlssMode.QUALITY.sharpness >= 1.10f)
        assertFalse(dlssHigh.contains("dx * 2.0"))
        assertTrue(dlssHigh.contains("0.068 * uDlssSharpness"))
        assertTrue(dlssLow.contains("0.075 * uDlssSharpness"))
    }

    @Test
    fun hdrColorManager_appliesToneMappingWithoutBurningBrightScenes() {
        // Every Tone Mapping Filter must keep extreme bright highlights strictly below clipping (< 1.0)
        // and protect more highlight headroom when highlightProtection increases.
        HdrToneMappingFilter.entries.forEach { filter ->
            val lowProtectPeak = HdrColorManager.applyToneMapScalar(1.35f, 0.20f, filter)
            val highProtectPeak = HdrColorManager.applyToneMapScalar(1.35f, 0.95f, filter)
            assertTrue("Filter $filter peak must not clip >= 1.0", lowProtectPeak < 1.0f)
            assertTrue("Filter $filter high-protection peak must not clip >= 1.0", highProtectPeak < 1.0f)
            assertTrue("Higher protection must compress bright peaks more for $filter", highProtectPeak < lowProtectPeak)

            // Monotonic curve check across [0.1 -> 0.5 -> 0.9 -> 1.3]
            val c1 = HdrColorManager.applyToneMapScalar(0.10f, 0.80f, filter)
            val c2 = HdrColorManager.applyToneMapScalar(0.50f, 0.80f, filter)
            val c3 = HdrColorManager.applyToneMapScalar(0.90f, 0.80f, filter)
            val c4 = HdrColorManager.applyToneMapScalar(1.30f, 0.80f, filter)
            assertTrue(c1 < c2 && c2 < c3 && c3 <= c4)
        }

        // Raising perceptual brightness on bright skies must never hard-clip to 1.0
        val brightSky = HdrColorManager.applyPerceptualCorrection(
            gammaLuma = 0.96f,
            config = HdrColorPreset.ANTI_BURN.config.copy(brightness = 0.25f)
        )
        assertTrue("Bright sky after +25% brightness should remain < 0.99", brightSky < 0.99f)

        // Live Color Manager clamps out-of-range inputs and syncs StateFlow cleanly
        val outOfRange = HdrColorConfig(
            saturation = 3.0f,
            brightness = -1.0f,
            highlightProtection = 2.0f,
            toneMappingFilter = HdrToneMappingFilter.NATURAL_BT2390
        )
        HdrColorManager.updateLiveColorConfig(outOfRange)
        val synced = HdrColorManager.currentLiveConfig()
        assertEquals(HdrColorConfig.MAX_SATURATION, synced.saturation, 0.001f)
        assertEquals(HdrColorConfig.MIN_BRIGHTNESS, synced.brightness, 0.001f)
        assertEquals(1.0f, synced.highlightProtection, 0.001f)
        assertEquals(HdrToneMappingFilter.NATURAL_BT2390, synced.toneMappingFilter)
        HdrColorManager.updateLiveColorConfig(HdrColorConfig())

        // Both HDR shaders + 4x4 scene metering shader expose ColorToneManager dynamic uniforms
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        val hdrHigh = shaders[8]
        val hdrLow = shaders[9]
        val hdrMeter = shaders[22]
        listOf(
            "uColorSaturation",
            "uColorBrightness",
            "uHighlightProtection",
            "uToneMapMode",
            "uTexSceneMeter",
            "uDynamicToneMapping",
            "uDynamicHeadroom",
            "dynHazard",
            "applyToneMap",
            "hableCurve"
        ).forEach { token ->
            assertTrue("HDR high shader missing $token", hdrHigh.contains(token))
            assertTrue("HDR low shader missing $token", hdrLow.contains(token))
        }
        assertTrue(hdrMeter.contains("uTexPrevMeter"))
        assertTrue(hdrMeter.contains("uHasMeterHistory"))
        assertTrue(hdrMeter.contains("overexpRatio"))
    }

    @Test
    fun colorToneManager_dynamicallyPreventsOverexposureInBrightHdrScenesWithoutDarkeningNightScenes() {
        val config = HdrColorConfig(
            saturation = 1.0f,
            brightness = 0.08f,
            highlightProtection = 0.72f,
            toneMappingFilter = HdrToneMappingFilter.FILMIC_ACES,
            dynamicToneMapping = true,
            dynamicHeadroomStrength = 0.85f
        )

        // Dark night scene: zero overexposure hazard -> preserves shadow/midtone exposure untouched
        val darkAdaptation = ColorToneManager.computeDynamicToneAdaptation(
            sceneAvgLuma = 0.18f,
            scenePeakLuma = 0.55f,
            overexposureRatio = 0.0f,
            config = config
        )
        assertEquals(0.0f, darkAdaptation.overexposureHazard, 0.001f)
        assertEquals(config.highlightProtection, darkAdaptation.effectiveHighlightProtection, 0.001f)

        // Blinding HDR desert / explosion scene: raises hazard, lowers exposureScale, boosts protection
        val brightAdaptation = ColorToneManager.computeDynamicToneAdaptation(
            sceneAvgLuma = 0.84f,
            scenePeakLuma = 0.99f,
            overexposureRatio = 0.68f,
            config = config
        )
        assertTrue(brightAdaptation.overexposureHazard > 0.50f)
        assertTrue(brightAdaptation.exposureScale < darkAdaptation.exposureScale)
        assertTrue(brightAdaptation.effectiveHighlightProtection > darkAdaptation.effectiveHighlightProtection)

        // Same 0.95 bright cloud pixel must output lower, non-clipped luminance in an overexposed frame
        val peakInBalancedFrame = ColorToneManager.applyPerceptualCorrection(
            gammaLuma = 0.95f,
            config = config,
            sceneAvgLuma = 0.28f,
            scenePeakLuma = 0.68f,
            overexposureRatio = 0.0f
        )
        val peakInOverexposedFrame = ColorToneManager.applyPerceptualCorrection(
            gammaLuma = 0.95f,
            config = config,
            sceneAvgLuma = 0.84f,
            scenePeakLuma = 0.99f,
            overexposureRatio = 0.68f
        )
        assertTrue(peakInOverexposedFrame < peakInBalancedFrame)
        assertTrue(peakInOverexposedFrame < 0.95f)

        // Disabling dynamicToneMapping keeps static behavior cleanly
        val staticConfig = config.copy(dynamicToneMapping = false)
        val staticAdaptation = ColorToneManager.computeDynamicToneAdaptation(
            sceneAvgLuma = 0.90f,
            scenePeakLuma = 1.0f,
            overexposureRatio = 0.90f,
            config = staticConfig
        )
        assertEquals(0.0f, staticAdaptation.overexposureHazard, 0.001f)
        assertEquals(staticConfig.highlightProtection, staticAdaptation.effectiveHighlightProtection, 0.001f)
    }

    @Test
    fun buildFusedVideoEffects_fusesPipelineToAtMostTwoPassesAndSupportsLiveZeroRestartUpdates() {
        val flagshipProfile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 12_288L,
            cpuCores = 8,
            sdkInt = 34
        )
        val lowEndProfile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = true,
            totalRamMb = 2_048L,
            cpuCores = 4,
            sdkInt = 28
        )

        // Full 5-filter stack (120Hz + Blur + HDR + Bloom + DLSS) must fuse down to ONLY 2 GlEffects
        val fullStackConfig = VideoEnhancementConfig(
            frameInterpolation = FrameInterpolationMode.HZ_120,
            motionBlurMode = MotionBlurMode.CINEMATIC,
            hdrMode = HdrMode.DYNAMIC,
            bloomMode = BloomMode.CINEMA,
            dlssMode = DlssMode.QUALITY
        )
        val fusedFull = VideoEnhancementMath.buildFusedVideoEffects(fullStackConfig, flagshipProfile)
        assertEquals(2, fusedFull.size)
        assertTrue(fusedFull[0] is FrameInterpolationGlEffect)
        assertTrue(fusedFull[1] is FusedVisualPostProcessEffect)

        // Non-interpolated 4-filter stack (Blur + HDR + Bloom + DLSS) fuses to 2 GlEffects (1-pass direct blur + 1-pass visual)
        val nonInterpConfig = fullStackConfig.copy(frameInterpolation = FrameInterpolationMode.OFF)
        val fusedNonInterp = VideoEnhancementMath.buildFusedVideoEffects(nonInterpConfig, lowEndProfile)
        assertEquals(2, fusedNonInterp.size)
        assertTrue(fusedNonInterp[0] is MotionBlurGlEffect)
        assertTrue(fusedNonInterp[1] is FusedVisualPostProcessEffect)

        // Visual-only stack (HDR + Bloom + DLSS) fuses into 1 single unified OpenGL pass
        val visualOnlyConfig = nonInterpConfig.copy(motionBlurMode = MotionBlurMode.OFF)
        val fusedVisualOnly = VideoEnhancementMath.buildFusedVideoEffects(visualOnlyConfig, flagshipProfile)
        assertEquals(1, fusedVisualOnly.size)
        assertTrue(fusedVisualOnly.single() is FusedVisualPostProcessEffect)

        // LiveVideoEnhancementManager updates modes, tuning & bypassPreview atomically with clamping
        val extremeTuning = LiveEnhancementTuning(
            motionBlurStrength = 9.0f,
            bloomIntensity = 5.0f,
            bloomThresholdOffset = -2.0f,
            dlssSharpness = -1.0f,
            nightWarmth = 3.0f
        )
        LiveVideoEnhancementManager.syncFromConfig(visualOnlyConfig.copy(liveTuning = extremeTuning))
        LiveVideoEnhancementManager.setBypassPreview(true)
        val snap = LiveVideoEnhancementManager.currentSnapshot()
        assertEquals(LiveEnhancementTuning.MAX_BLUR_MULTIPLIER, snap.tuning.motionBlurStrength, 0.001f)
        assertEquals(LiveEnhancementTuning.MAX_VISUAL_MULTIPLIER, snap.tuning.bloomIntensity, 0.001f)
        assertEquals(LiveEnhancementTuning.MIN_THRESHOLD_OFFSET, snap.tuning.bloomThresholdOffset, 0.001f)
        assertEquals(LiveEnhancementTuning.MIN_MULTIPLIER, snap.tuning.dlssSharpness, 0.001f)
        assertEquals(1.0f, snap.tuning.nightWarmth, 0.001f)
        assertTrue(snap.bypassPreview)
        LiveVideoEnhancementManager.setBypassPreview(false)
        assertFalse(LiveVideoEnhancementManager.currentSnapshot().bypassPreview)

        // ContentVisualProfile presets configure classic/vivid/fluid/night parameters cleanly
        val classicCfg = ContentVisualProfile.CLASSIC_FLUID.applyTo(VideoEnhancementConfig())
        assertEquals(FrameInterpolationMode.OFF, classicCfg.frameInterpolation)
        assertEquals(HdrMode.DYNAMIC, classicCfg.hdrMode)
        assertEquals(HdrToneMappingFilter.NATURAL_BT2390, classicCfg.hdrColorConfig.toneMappingFilter)
        assertEquals(BloomMode.SOFT, classicCfg.bloomMode)
        assertEquals(MotionBlurMode.CINEMATIC, classicCfg.motionBlurMode)
        assertEquals(DlssMode.BALANCED, classicCfg.dlssMode)

        val animeCfg = ContentVisualProfile.ANIME_VIVID.applyTo(VideoEnhancementConfig())
        assertEquals(HdrMode.CINEMA, animeCfg.hdrMode)
        assertEquals(BloomMode.CINEMA, animeCfg.bloomMode)
        assertEquals(DlssMode.QUALITY, animeCfg.dlssMode)
        assertTrue(animeCfg.liveTuning.dlssSharpness > 1.10f)

        val nightCfg = ContentVisualProfile.NIGHT_MODE.applyTo(VideoEnhancementConfig())
        assertTrue(nightCfg.liveTuning.nightWarmth >= 0.45f)
        assertTrue(nightCfg.hdrColorConfig.highlightProtection >= 0.85f)

        val actionCfg = ContentVisualProfile.ACTION_120HZ.applyTo(VideoEnhancementConfig())
        assertEquals(FrameInterpolationMode.HZ_120, actionCfg.frameInterpolation)
        assertEquals(MotionBlurMode.CINEMATIC, actionCfg.motionBlurMode)

        // All fused + micro-bloom + fast-flow shaders must avoid expensive exp() and expose live 0ms uniforms
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        val fusedVisualHigh = shaders[24]
        val fusedVisualLow = shaders[25]
        val fusedInterpShutter = shaders[26]
        val fastDirectBlur = shaders[27]
        val microBloomExtract = shaders[28]
        val microBloomSpread = shaders[29]
        val fastFusedFlow = shaders[30]

        listOf(
            fusedVisualHigh,
            fusedVisualLow,
            fusedInterpShutter,
            fastDirectBlur,
            microBloomExtract,
            microBloomSpread,
            fastFusedFlow
        ).forEach { src ->
            assertFalse("Fused fast shader must not call exp()", src.contains("exp("))
        }
        listOf(fusedVisualHigh, fusedVisualLow, fusedInterpShutter, fastDirectBlur).forEach { src ->
            assertTrue("Fused fast shader must support 0ms uBypassPreview", src.contains("uBypassPreview"))
        }
        listOf(
            "uBloomIntensity",
            "uTexBloom",
            "uHasMicroBloom",
            "uDlssSharpness",
            "uNightWarmth",
            "uColorSaturation",
            "uHighlightProtection",
            "uUpscaleTech",
            "uDeblockStrength",
            "uDebandStrength"
        ).forEach { uniform ->
            assertTrue("Fused visual high shader missing $uniform", fusedVisualHigh.contains(uniform))
            assertTrue("Fused visual low shader missing $uniform", fusedVisualLow.contains(uniform))
        }
        assertTrue(microBloomExtract.contains("uBloomThreshold"))
        assertTrue(microBloomSpread.contains("uSpreadScale"))
        assertTrue(fastFusedFlow.contains("estimateFastFlow2x2"))
        assertTrue(fusedInterpShutter.contains("uFusedBlurIntensity"))
        assertTrue(fastDirectBlur.contains("uMotionBlurIntensity"))
        assertTrue(fastDirectBlur.contains("motionMask"))
    }

    @Test
    fun fsrEdgeDeblockDeband_configureAdaptiveTiersLiveSyncAndZeroExpShaders() {
        val flagshipCfg = VideoEnhancementMath.recommendedDefaultConfig(
            maxDisplayRefreshHz = 120f,
            isLowEnd = false,
            compatTier = CompatTier.FLAGSHIP
        )
        // v1.2.1 Imagen Perfecta: CAS + limpieza SUAVE activos por defecto
        // en flagship (antes neutros en v1.1.0 se sentían "muertos").
        assertEquals(UpscaleTechMode.CAS_CLASSIC, flagshipCfg.upscaleTech)
        assertEquals(DeblockMode.SOFT, flagshipCfg.deblockMode)
        assertEquals(DebandMode.STANDARD, flagshipCfg.debandMode)

        val lowEndCfg = VideoEnhancementMath.recommendedDefaultConfig(
            maxDisplayRefreshHz = 60f,
            isLowEnd = true
        )
        assertEquals(UpscaleTechMode.CAS_CLASSIC, lowEndCfg.upscaleTech)
        assertEquals(DeblockMode.OFF, lowEndCfg.deblockMode)
        assertEquals(DebandMode.OFF, lowEndCfg.debandMode)

        val cinemaMax = VideoEnhancementMath.cinemaMaxPreset()
        assertEquals(UpscaleTechMode.FSR_ULTRA, cinemaMax.upscaleTech)
        assertEquals(DeblockMode.SOFT, cinemaMax.deblockMode)
        assertEquals(DebandMode.CINEMA_DARK, cinemaMax.debandMode)

        val ultraLight = VideoEnhancementMath.ultraLightLowEndPreset()
        assertFalse(ultraLight.hasActiveGlEffects)
        assertEquals(DeblockMode.OFF, ultraLight.deblockMode)
        assertEquals(DebandMode.OFF, ultraLight.debandMode)
        assertTrue(VideoEnhancementMath.buildFusedVideoEffects(ultraLight, DevicePerformanceProfile.computeProfile(true, 2048L, 4, 28), alwaysMountVisualPostProcess = false).isEmpty())

        // Deblock-only or Deband-only config marks visual post-process active and respects direct playback disable
        val deblockOnly = VideoEnhancementConfig(deblockMode = DeblockMode.STRONG)
        assertTrue(deblockOnly.hasVisualPostProcessActive)
        assertTrue(deblockOnly.hasActiveGlEffects)
        assertFalse(
            FusedVisualPostProcessEffect(
                fallbackSnapshot = LiveVideoEnhancementSnapshot(deblockMode = DeblockMode.STRONG)
            ).isNoOp(1920, 1080)
        )
        assertTrue(
            FusedVisualPostProcessEffect(
                fallbackSnapshot = LiveVideoEnhancementSnapshot()
            ).isNoOp(1920, 1080)
        )
        assertTrue(GlEffectHealthState().hasRemainingActiveGlEffects(deblockOnly))
        assertFalse(GlEffectHealthState().disableAllForDirectPlayback().hasRemainingActiveGlEffects(deblockOnly))

        // Live clamping + sync + Anime Vivid profile checks
        val animeCfg = ContentVisualProfile.ANIME_VIVID.applyTo(VideoEnhancementConfig())
        assertEquals(UpscaleTechMode.FSR_ULTRA, animeCfg.upscaleTech)
        assertEquals(DeblockMode.STRONG, animeCfg.deblockMode)
        assertEquals(DebandMode.CINEMA_DARK, animeCfg.debandMode)

        val extremeClean = LiveEnhancementTuning(deblockStrength = 4.0f, debandStrength = -1.0f)
        LiveVideoEnhancementManager.syncFromConfig(animeCfg.copy(liveTuning = extremeClean))
        val snap = LiveVideoEnhancementManager.currentSnapshot()
        assertEquals(UpscaleTechMode.FSR_ULTRA, snap.upscaleTech)
        assertEquals(DeblockMode.STRONG, snap.deblockMode)
        assertEquals(DebandMode.CINEMA_DARK, snap.debandMode)
        assertEquals(LiveEnhancementTuning.MAX_VISUAL_MULTIPLIER, snap.tuning.deblockStrength, 0.001f)
        assertEquals(LiveEnhancementTuning.MIN_MULTIPLIER, snap.tuning.debandStrength, 0.001f)

        // Verify both FULL & LIGHTWEIGHT fused shaders contain Deblock, FSR Edge + RCAS, and Triangular IGN Deband
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        val fusedFull = shaders[24]
        val fusedLight = shaders[25]
        listOf("deblocked", "edgeTangent", "rcasW", "triNoise", "blackGuard").forEach { token ->
            assertTrue("Fused full shader missing $token", fusedFull.contains(token))
        }
        listOf("deblocked", "edgePair", "rcasW", "triNoise", "blackGuard").forEach { token ->
            assertTrue("Fused lightweight shader missing $token", fusedLight.contains(token))
        }
        assertFalse(fusedFull.contains("exp("))
        assertFalse(fusedLight.contains("exp("))
    }

    @Test
    fun computeAutoVisualCalibration_adaptsAcrossResolutionsAnimeLowEndAndManualMode() {
        val base = VideoEnhancementConfig(
            autoQualityCalibration = true,
            hdrMode = HdrMode.OFF,
            dlssMode = DlssMode.PERFORMANCE
        )

        // 1. SD / heavily compressed stream -> FSR Ultra + DLSS Quality + STRONG Deblock + CINEMA_DARK Deband + Dynamic HDR
        val sdResult = VideoEnhancementMath.computeAutoVisualCalibration(
            baseConfig = base,
            sourceWidth = 854,
            sourceHeight = 480,
            sourceBitrateBps = 950_000,
            isLowEnd = false
        )
        assertEquals(UpscaleTechMode.FSR_ULTRA, sdResult.config.upscaleTech)
        assertEquals(DlssMode.QUALITY, sdResult.config.dlssMode)
        assertEquals(DeblockMode.STRONG, sdResult.config.deblockMode)
        assertEquals(DebandMode.CINEMA_DARK, sdResult.config.debandMode)
        // v1.2.1: la calibración ya NO enciende HDR si el usuario lo apagó
        // y capa la saturación (antes forzaba DYNAMIC + Color 120%).
        assertEquals(HdrMode.OFF, sdResult.config.hdrMode)
        assertTrue(sdResult.config.hdrColorConfig.saturation <= 1.08f)
        assertTrue(sdResult.config.hdrColorConfig.brightness <= 0.0f)
        assertTrue(sdResult.config.hdrColorConfig.highlightProtection >= 0.85f)
        assertTrue(sdResult.summaryLabel.contains("SD/Comprimido"))

        // 2. Same SD stream on Low-End GPU -> stays safe with FSR Edge + DLSS Balanced + SOFT Deblock
        val sdLowEnd = VideoEnhancementMath.computeAutoVisualCalibration(
            baseConfig = base,
            sourceWidth = 854,
            sourceHeight = 480,
            sourceBitrateBps = 950_000,
            isLowEnd = true
        )
        assertEquals(UpscaleTechMode.FSR_EDGE, sdLowEnd.config.upscaleTech)
        assertEquals(DlssMode.BALANCED, sdLowEnd.config.dlssMode)
        assertEquals(DeblockMode.SOFT, sdLowEnd.config.deblockMode)
        assertEquals(DebandMode.CINEMA_DARK, sdLowEnd.config.debandMode)
        assertTrue(sdLowEnd.config.hdrColorConfig.saturation <= 1.08f)

        // 3. 1080p Anime vs Live-Action 1080p
        val anime1080 = VideoEnhancementMath.computeAutoVisualCalibration(
            baseConfig = base,
            sourceWidth = 1920,
            sourceHeight = 1080,
            sourceBitrateBps = 5_000_000,
            isLowEnd = false,
            contentTitle = "Solo Leveling",
            sourceName = "AnimeFLV",
            streamLabel = "Servidor 1080p"
        )
        assertEquals(UpscaleTechMode.FSR_ULTRA, anime1080.config.upscaleTech)
        assertEquals(DeblockMode.SOFT, anime1080.config.deblockMode)
        // v1.2.1: en 1080p el deband se capa a STANDARD y la saturación a 1.12
        assertEquals(DebandMode.STANDARD, anime1080.config.debandMode)
        assertTrue(anime1080.config.hdrColorConfig.saturation <= 1.12f)
        assertTrue(anime1080.config.hdrColorConfig.highlightProtection >= 0.85f)
        assertTrue(anime1080.summaryLabel.contains("Anime 1080p"))

        val movie1080 = VideoEnhancementMath.computeAutoVisualCalibration(
            baseConfig = base,
            sourceWidth = 1920,
            sourceHeight = 1080,
            sourceBitrateBps = 6_500_000,
            isLowEnd = false,
            contentTitle = "Dune Part Two",
            sourceName = "Cuevana",
            streamLabel = "Servidor 1080p"
        )
        assertEquals(UpscaleTechMode.FSR_EDGE, movie1080.config.upscaleTech)
        assertEquals(DeblockMode.OFF, movie1080.config.deblockMode)
        assertEquals(DebandMode.STANDARD, movie1080.config.debandMode)
        assertTrue(movie1080.config.hdrColorConfig.saturation <= 1.08f)

        // 4. 4K UHD -> disables Deblock to preserve crisp natural film grain/detail
        val uhd4k = VideoEnhancementMath.computeAutoVisualCalibration(
            baseConfig = base,
            sourceWidth = 3840,
            sourceHeight = 2160,
            sourceBitrateBps = 18_000_000,
            isLowEnd = false
        )
        assertEquals(UpscaleTechMode.FSR_EDGE, uhd4k.config.upscaleTech)
        assertEquals(DlssMode.PERFORMANCE, uhd4k.config.dlssMode)
        assertEquals(DeblockMode.OFF, uhd4k.config.deblockMode)
        assertEquals(DebandMode.STANDARD, uhd4k.config.debandMode)
        assertTrue(uhd4k.config.hdrColorConfig.saturation <= 1.08f)

        // 5. Generic "HD" label without numeric pixels preserves existing DlssMode
        val genericHd = VideoEnhancementMath.computeAutoVisualCalibration(
            baseConfig = base.copy(hdrMode = HdrMode.DYNAMIC, dlssMode = DlssMode.PERFORMANCE),
            sourceWidth = 0,
            sourceHeight = 0,
            contentTitle = "Película Android TV",
            sourceName = "StreamWeb",
            streamLabel = "Servidor HD"
        )
        assertEquals(DlssMode.PERFORMANCE, genericHd.config.dlssMode)
        assertEquals(UpscaleTechMode.FSR_EDGE, genericHd.config.upscaleTech)
        assertTrue(genericHd.config.hdrColorConfig.saturation <= 1.08f)

        // 6. Manual mode preserves user settings without overriding
        val manualBase = VideoEnhancementConfig(
            autoQualityCalibration = false,
            upscaleTech = UpscaleTechMode.CAS_CLASSIC,
            dlssMode = DlssMode.OFF,
            deblockMode = DeblockMode.OFF,
            debandMode = DebandMode.OFF
        )
        val manualRes = VideoEnhancementMath.computeAutoVisualCalibration(
            baseConfig = manualBase,
            sourceWidth = 854,
            sourceHeight = 480,
            sourceBitrateBps = 800_000
        )
        assertEquals(manualBase, manualRes.config)
        assertTrue(manualRes.summaryLabel.contains("Manual"))
    }

    @Test
    fun computeTrackSelectionConstraints_avoidsPixelationThrottleOn1080pAndNativeAuto() {
        val lowEnd = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = true,
            totalRamMb = 2048L,
            cpuCores = 4,
            sdkInt = 31
        )
        val midRange = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 4096L,
            cpuCores = 8,
            sdkInt = 34
        )
        val meteredAuto = AppNetworkOptimizer.computePolicy(
            mode = NetworkDataMode.AUTO,
            snapshot = NetworkEnvironmentSnapshot(isMetered = true)
        )
        val unmeteredAuto = AppNetworkOptimizer.computePolicy(
            mode = NetworkDataMode.AUTO,
            snapshot = NetworkEnvironmentSnapshot(isMetered = false)
        )
        val dataSaver = AppNetworkOptimizer.computePolicy(
            mode = NetworkDataMode.DATA_SAVER,
            snapshot = NetworkEnvironmentSnapshot(isMetered = true)
        )

        // Explicit 1080p is NOT crushed down to 720p or 1.4 Mbps on AUTO metered / low-end
        val fhdConstraints = VideoEnhancementMath.computeTrackSelectionConstraints(
            resolutionPreference = VideoResolutionPreference.FHD_1080P,
            performanceProfile = lowEnd,
            netPolicy = meteredAuto
        )
        assertEquals(1920, fhdConstraints.maxWidth)
        assertEquals(1080, fhdConstraints.maxHeight)
        assertEquals(14_000_000, fhdConstraints.maxBitrateBps)
        // Sin forzar la rendition más pesada: el ABR arranca en media y sube,
        // así el primer frame llega mucho antes.
        assertFalse(fhdConstraints.forceHighestSupportedBitrate)

        // NATIVE on unmetered AUTO chooses highest crisp stream without bitrate throttling
        val nativeUnmetered = VideoEnhancementMath.computeTrackSelectionConstraints(
            resolutionPreference = VideoResolutionPreference.NATIVE,
            performanceProfile = midRange,
            netPolicy = unmeteredAuto
        )
        assertEquals(3840, nativeUnmetered.maxWidth)
        assertEquals(2160, nativeUnmetered.maxHeight)
        assertEquals(12_000_000, nativeUnmetered.maxBitrateBps)
        assertFalse(nativeUnmetered.forceHighestSupportedBitrate)

        // NATIVE on metered AUTO still allows crisp 720p/1080p (~5.5 Mbps) instead of 1.4 Mbps blocks
        val nativeMetered = VideoEnhancementMath.computeTrackSelectionConstraints(
            resolutionPreference = VideoResolutionPreference.NATIVE,
            performanceProfile = midRange,
            netPolicy = meteredAuto
        )
        assertEquals(1920, nativeMetered.maxWidth)
        assertEquals(1080, nativeMetered.maxHeight)
        assertEquals(5_500_000, nativeMetered.maxBitrateBps)

        // Explicit DATA_SAVER still enforces 720p cap with a usable 3.5 Mbps ceiling
        val saverConstraints = VideoEnhancementMath.computeTrackSelectionConstraints(
            resolutionPreference = VideoResolutionPreference.FHD_1080P,
            performanceProfile = midRange,
            netPolicy = dataSaver
        )
        assertEquals(1280, saverConstraints.maxWidth)
        assertEquals(720, saverConstraints.maxHeight)
        assertEquals(3_500_000, saverConstraints.maxBitrateBps)
        assertFalse(saverConstraints.forceHighestSupportedBitrate)
    }

    @Test
    fun fastDirectTemporalBlurShader_rejectsSubtleCompressionNoiseAndCapsGhosting() {
        val shader = MotionBlurShaderProgram.FAST_DIRECT_TEMPORAL_BLUR_SHADER
        assertTrue(shader.contains("smoothstep(0.025, 0.135, tempDiff)"))
        assertTrue(shader.contains("dot(d, d) * 1.15"))
        assertTrue(shader.contains("clamp(motionMask * (0.34 + 0.50 * uMotionBlurIntensity), 0.0, 0.84)"))
        assertTrue(shader.contains("uBypassPreview"))
        assertFalse(shader.contains("exp("))
    }

    @Test
    fun dlssStyleFrameGenerationAndVisibleBloomBlur_support60To144HzAndActiveHalos() {
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        val fusedVisualHigh = shaders[24]
        val fusedVisualLow = shaders[25]
        val fusedInterpShutter = shaders[26]
        val microBloomExtract = shaders[28]
        val fastFusedFlow = shaders[30]

        // 1. DLSS-style 3-stage optical flow pyramid + residual check + sqrt sub-pixel companding
        assertTrue(fastFusedFlow.contains("v1"))
        assertTrue(fastFusedFlow.contains("v2"))
        assertTrue(fastFusedFlow.contains("v3"))
        assertTrue(fastFusedFlow.contains("vResid"))
        assertTrue(fastFusedFlow.contains("consistencyConf"))
        assertTrue(fastFusedFlow.contains("sqrt(abs(normVel))"))
        assertFalse(fastFusedFlow.contains("exp("))

        // 2. Luma-guided 5-tap edge-preserving flow gather + mid-phase detail recovery clamped to neighbor bounds
        assertTrue(fusedInterpShutter.contains("stableEncoded"))
        assertTrue(fusedInterpShutter.contains("decodeCompandedVel"))
        assertTrue(fusedInterpShutter.contains("microDetail"))
        assertTrue(fusedInterpShutter.contains("minBound"))
        assertTrue(fusedInterpShutter.contains("maxBound"))
        assertTrue(fusedInterpShutter.contains("dot(d, d) * 1.15"))
        assertFalse(fusedInterpShutter.contains("exp("))

        // 3. Fused 90/120/144 Hz keeps FULL visual quality on standard/flagship GPUs without downgrading to lightweight
        val flagshipProfile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 12_288L,
            cpuCores = 8,
            sdkInt = 34
        )
        listOf(
            FrameInterpolationMode.HZ_60,
            FrameInterpolationMode.HZ_90,
            FrameInterpolationMode.HZ_120,
            FrameInterpolationMode.HZ_144
        ).forEach { hzMode ->
            val cfg = VideoEnhancementConfig(
                frameInterpolation = hzMode,
                motionBlurMode = MotionBlurMode.CINEMATIC,
                bloomMode = BloomMode.CINEMA,
                hdrMode = HdrMode.DYNAMIC,
                dlssMode = DlssMode.BALANCED
            )
            val fused = VideoEnhancementMath.buildFusedVideoEffects(cfg, flagshipProfile)
            assertEquals(2, fused.size)
            val interpEffect = fused[0] as FrameInterpolationGlEffect
            val visualEffect = fused[1] as FusedVisualPostProcessEffect
            assertFalse(interpEffect.isNoOp(1920, 1080))
            assertFalse(visualEffect.isNoOp(1920, 1080))
        }

        // 4. Bloom & Motion Blur deliver visible intensities and luminous energy extraction
        assertTrue(BloomMode.SOFT.intensity >= 0.45f)
        assertTrue(BloomMode.CINEMA.intensity >= 0.70f)
        assertTrue(BloomMode.VIVID.intensity >= 1.00f)
        assertTrue(MotionBlurMode.LIGHT.intensity >= 0.45f)
        assertTrue(MotionBlurMode.CINEMATIC.intensity >= 0.75f)
        assertTrue(MotionBlurMode.SMOOTH.intensity >= 1.00f)
        assertTrue(microBloomExtract.contains("effectiveThr"))
        assertTrue(microBloomExtract.contains("energy"))
        //-multiplicador único honesto: antes la intensidad se multiplicaba
        // en cadena (×1.42 halo ×1.38 croma ×1.90 glow) y el bloom lavaba la
        // imagen; la intensidad del enum/slider ahora manda una sola vez.
        assertFalse(fusedVisualHigh.contains("uBloomIntensity * 1.90"))
        assertFalse(fusedVisualLow.contains("uBloomIntensity * 1.85"))
        assertFalse(fusedVisualHigh.contains("threshold - 0.22"))
        assertTrue(fusedVisualHigh.contains("clamp(threshold, 0.30, 0.95)"))
        assertFalse(fusedVisualHigh.contains("exp("))
        assertFalse(fusedVisualLow.contains("exp("))
        assertFalse(microBloomExtract.contains("exp("))
    }

    @Test
    fun exactMidFrameModesAndLookaheadBuffer_deliverRealTemporalFlowAndLatencyHeadroom() {
        // 1. 1-Mid-Frame (2x) emits 1 exact midpoint frame for 24p & 60p inputs
        val mid1At24 = VideoEnhancementMath.computeInterpolationSchedule(
            previousPtsUs = 0L,
            currentPtsUs = 41_667L,
            targetHz = FrameInterpolationMode.X2_ONE_MID.targetHz,
            exactMidFrames = FrameInterpolationMode.X2_ONE_MID.exactMidFrames
        )
        assertEquals(1, mid1At24.subFrames.size)
        assertEquals(0.5f, mid1At24.subFrames[0].alpha, 0.01f)
        assertTrue(mid1At24.subFrames[0].ptsUs in 1L..41_666L)

        val mid1At60 = VideoEnhancementMath.computeInterpolationSchedule(
            previousPtsUs = 0L,
            currentPtsUs = 16_667L,
            targetHz = FrameInterpolationMode.X2_ONE_MID.targetHz,
            exactMidFrames = FrameInterpolationMode.X2_ONE_MID.exactMidFrames
        )
        assertEquals(1, mid1At60.subFrames.size)
        assertEquals(0.5f, mid1At60.subFrames[0].alpha, 0.01f)

        // 2. 2-Mid-Frames (3x) emits 2 equidistant frames (1/3 and 2/3)
        val mid2At24 = VideoEnhancementMath.computeInterpolationSchedule(
            previousPtsUs = 0L,
            currentPtsUs = 41_667L,
            targetHz = FrameInterpolationMode.X3_TWO_MID.targetHz,
            exactMidFrames = FrameInterpolationMode.X3_TWO_MID.exactMidFrames
        )
        assertEquals(2, mid2At24.subFrames.size)
        assertEquals(1f / 3f, mid2At24.subFrames[0].alpha, 0.01f)
        assertEquals(2f / 3f, mid2At24.subFrames[1].alpha, 0.01f)
        assertTrue(mid2At24.subFrames[0].ptsUs < mid2At24.subFrames[1].ptsUs)

        // 3. Output FPS math & intentional lookahead latency buffer headroom
        assertEquals(48, VideoEnhancementMath.computeEffectiveOutputFps(24f, FrameInterpolationMode.X2_ONE_MID))
        assertEquals(72, VideoEnhancementMath.computeEffectiveOutputFps(24f, FrameInterpolationMode.X3_TWO_MID))
        assertEquals(220, VideoEnhancementMath.computeInterpolationBufferForPlaybackMs(FrameInterpolationMode.OFF, 220))
        assertEquals(520, VideoEnhancementMath.computeInterpolationBufferForPlaybackMs(FrameInterpolationMode.X2_ONE_MID, 220))
        assertEquals(640, VideoEnhancementMath.computeInterpolationBufferForPlaybackMs(FrameInterpolationMode.X3_TWO_MID, 220))
        assertEquals(640, VideoEnhancementMath.computeInterpolationBufferForPlaybackMs(FrameInterpolationMode.HZ_120, 220))

        // 4. Temporal flow shader wires 3-frame momentum uniforms & active filters mount even on 4GB profile
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        val fastFusedFlow = shaders[30]
        assertTrue(fastFusedFlow.contains("uTexPrevFlow"))
        assertTrue(fastFusedFlow.contains("uHasPrevFlow"))

        val budgetProfile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 4096L,
            cpuCores = 8,
            sdkInt = 31
        )
        listOf(FrameInterpolationMode.X2_ONE_MID, FrameInterpolationMode.X3_TWO_MID).forEach { midMode ->
            val cfg = VideoEnhancementConfig(
                frameInterpolation = midMode,
                hdrMode = HdrMode.DYNAMIC,
                bloomMode = BloomMode.CINEMA,
                dlssMode = DlssMode.BALANCED,
                motionBlurMode = MotionBlurMode.CINEMATIC
            )
            val effects = VideoEnhancementMath.buildFusedVideoEffects(
                config = cfg,
                performanceProfile = budgetProfile,
                alwaysMountVisualPostProcess = true
            )
            assertEquals(2, effects.size)
            assertFalse((effects[0] as FrameInterpolationGlEffect).isNoOp(1920, 1080))
            assertFalse((effects[1] as FusedVisualPostProcessEffect).isNoOp(1920, 1080))
        }
    }

    @Test
    fun rifeFilmFourStageFlowAndAllInterpolationMethods_staySharpAndZeroPixelation() {
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        val fusedInterp = shaders[26]
        val fastFlow = shaders[30]

        // 1. 4-level FILM/RIFE scale pyramid + 5-point hard scene-cut guard (zero exp())
        assertTrue(fastFlow.contains("v1"))
        assertTrue(fastFlow.contains("v2"))
        assertTrue(fastFlow.contains("v3"))
        assertTrue(fastFlow.contains("v4"))
        assertTrue(fastFlow.contains("diffSum > 2.45"))
        assertFalse(fastFlow.contains("exp("))

        // 2. Full-res RIFE IFBlock refinement + 9-tap luma-guided gather + clamped sub-pixel crisp sampling
        assertTrue(fusedInterp.contains("uInterpMethod"))
        assertTrue(fusedInterp.contains("samplePrevCrisp"))
        assertTrue(fusedInterp.contains("sampleCurrCrisp"))
        assertTrue(fusedInterp.contains("dVel"))
        assertTrue(fusedInterp.contains("fOffsets[8]"))
        assertTrue(fusedInterp.contains("3.0 - 2.0 * uAlpha"))
        assertFalse(fusedInterp.contains("exp("))

        // 3. All 4 interpolation methods sync into LiveVideoEnhancementManager cleanly across 60/90/120 Hz
        InterpolationMethod.entries.forEach { method ->
            val cfg = VideoEnhancementConfig(
                frameInterpolation = FrameInterpolationMode.HZ_120,
                interpolationMethod = method
            )
            LiveVideoEnhancementManager.syncFromConfig(cfg)
            val snap = LiveVideoEnhancementManager.currentSnapshot()
            assertEquals(method, snap.interpolationMethod)
        }
        LiveVideoEnhancementManager.syncFromConfig(VideoEnhancementConfig())
    }

    @Test
    fun dlss4kUpscaleAndOrganicMotionShaders_verifyTargetSizingShadersAndPreferences() {
        // 1. Target output grid sizing preserves aspect ratio, passes native 4K through, and caps low-end GPUs
        val hdTo4k = VideoEnhancementMath.computeDlssTargetSize(1920, 1080, dlss4kEnabled = true, isLowEnd = false)
        assertEquals(3840, hdTo4k.width)
        assertEquals(2160, hdTo4k.height)

        val sdTo4k = VideoEnhancementMath.computeDlssTargetSize(1280, 720, dlss4kEnabled = true, isLowEnd = false)
        assertEquals(3840, sdTo4k.width)
        assertEquals(2160, sdTo4k.height)

        val scopeTo4k = VideoEnhancementMath.computeDlssTargetSize(1920, 800, dlss4kEnabled = true, isLowEnd = false)
        assertEquals(3840, scopeTo4k.width)
        assertEquals(1600, scopeTo4k.height)

        val portraitTo4k = VideoEnhancementMath.computeDlssTargetSize(1080, 1920, dlss4kEnabled = true, isLowEnd = false)
        assertEquals(2160, portraitTo4k.width)
        assertEquals(3840, portraitTo4k.height)

        val lowEndCap = VideoEnhancementMath.computeDlssTargetSize(1920, 1080, dlss4kEnabled = true, isLowEnd = true)
        assertEquals(2560, lowEndCap.width)
        assertEquals(1440, lowEndCap.height)

        val native4kPassthrough = VideoEnhancementMath.computeDlssTargetSize(3840, 2160, dlss4kEnabled = true, isLowEnd = false)
        assertEquals(3840, native4kPassthrough.width)
        assertEquals(2160, native4kPassthrough.height)

        // 2. Shader verification: pattern 4K reconstruction, compression guard, curved trajectory, organic shutter, zero exp()
        val shaders = VideoEnhancementMath.shaderSourcesForVerification()
        assertEquals(31, shaders.size)
        val visualFull = shaders[24]
        val visualLightweight = shaders[25]
        val fusedInterp = shaders[26]

        assertTrue(visualFull.contains("reconstruct4kPattern"))
        assertTrue(visualLightweight.contains("recon4k"))
        listOf(visualFull, visualLightweight).forEach { postShader ->
            assertTrue(postShader.contains("cleanSignalGuard"))
            assertTrue(postShader.contains("uDlss4kScale"))
            assertTrue(postShader.contains("uInputSize"))
            assertFalse(postShader.contains("exp("))
        }
        // Sin arco de aceleración: abombaba la trayectoria y vibraba.
        assertFalse(fusedInterp.contains("curvedAccel"))
        assertTrue(fusedInterp.contains("uTexPrevFlow"))
        // Sin obturador forzado: el blur de movimiento respeta el ajuste del
        // usuario (OFF = OFF de verdad, sin un 0.24 fijo escondido).
        assertFalse(fusedInterp.contains("organicShutter"))
        assertTrue(fusedInterp.contains("float effectiveShutter = uFusedBlurIntensity"))
        assertFalse(fusedInterp.contains("exp("))

        // 3. Config, active effect mounting, summaryBadge, and preferences persistence round-trip
        val cfg = VideoEnhancementConfig(dlss4kUpscale = true)
        assertTrue(cfg.hasVisualPostProcessActive)
        assertTrue(cfg.hasActiveGlEffects)
        assertTrue(cfg.summaryBadge().contains("4K DLSS"))
        val profile = DevicePerformanceProfile.computeProfile(
            isLowRamFlag = false,
            totalRamMb = 6144L,
            cpuCores = 8,
            sdkInt = 33
        )
        val builtEffects = VideoEnhancementMath.buildFusedVideoEffects(cfg, profile)
        assertEquals(1, builtEffects.size)
        assertFalse((builtEffects[0] as FusedVisualPostProcessEffect).isNoOp(1920, 1080))

        LiveVideoEnhancementManager.syncFromConfig(cfg)
        assertTrue(LiveVideoEnhancementManager.currentSnapshot().dlss4kUpscale)
        LiveVideoEnhancementManager.syncFromConfig(VideoEnhancementConfig())
    }

    @Test
    fun autoCalibration_neverBurnsImage_capsAcrossTiersAndRespectsHdrOff() {
        // v1.2.1: en NINGÚN tier la calibración automática puede quemar la
        // imagen ni encender HDR si el usuario lo apagó.
        val baseOff = VideoEnhancementConfig(
            autoQualityCalibration = true,
            hdrMode = HdrMode.OFF,
            hdrColorConfig = HdrColorConfig(saturation = 1.0f, brightness = 0.0f, highlightProtection = 0.5f)
        )
        val scenarios = listOf(
            Triple(480, 950_000, "SD comprimido"),
            Triple(720, 2_500_000, "720p"),
            Triple(1080, 6_000_000, "1080p"),
            Triple(2160, 18_000_000, "4K")
        )
        for ((height, bitrate, label) in scenarios) {
            val result = VideoEnhancementMath.computeAutoVisualCalibration(
                baseConfig = baseOff,
                sourceWidth = height * 16 / 9,
                sourceHeight = height,
                sourceBitrateBps = bitrate,
                isLowEnd = false
            )
            val cfg = result.config
            assertEquals("$label: HDR respeta OFF", HdrMode.OFF, cfg.hdrMode)
            assertTrue("$label: saturación capada", cfg.hdrColorConfig.saturation <= 1.12f)
            assertTrue("$label: brillo nunca positivo", cfg.hdrColorConfig.brightness <= 0.0f)
            assertTrue("$label: altas luces protegidas", cfg.hdrColorConfig.highlightProtection >= 0.85f)
            assertTrue("$label: headroom sano", cfg.hdrColorConfig.dynamicHeadroomStrength >= 0.85f)
            assertTrue("$label: nitidez capada", cfg.liveTuning.dlssSharpness <= 0.55f)
            assertTrue("$label: deblock capado", cfg.liveTuning.deblockStrength <= 0.6f)
            assertTrue("$label: deband capado", cfg.liveTuning.debandStrength <= 0.5f)
            if (height >= 1080) {
                assertTrue("$label: sin deblock STRONG en HD+", cfg.deblockMode != DeblockMode.STRONG)
            }
        }
    }
}
