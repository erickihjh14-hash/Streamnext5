package com.example.player

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Real-time fine-tuning multipliers applied directly to OpenGL uniforms in 0ms
 * without restarting ExoPlayer or re-buffering the stream.
 */
data class LiveEnhancementTuning(
    val motionBlurStrength: Float = DEFAULT_MULTIPLIER,
    val bloomIntensity: Float = DEFAULT_MULTIPLIER,
    val bloomThresholdOffset: Float = DEFAULT_THRESHOLD_OFFSET,
    val dlssSharpness: Float = DEFAULT_MULTIPLIER,
    val nightWarmth: Float = DEFAULT_NIGHT_WARMTH,
    val deblockStrength: Float = DEFAULT_MULTIPLIER,
    val debandStrength: Float = DEFAULT_MULTIPLIER,
    /**
     * Fuerza de la interpolación MEMC: escala el desplazamiento del flujo óptico
     * aplicado al sintetizar sub-frames. 0 = sin deformación (salto limpio al frame
     * actual), 1 = interpolación completa, >1 = deformación extra (más fluidez,
     * más riesgo de artefactos). Se aplica en vivo vía uniforme uWarpStrength.
     */
    val interpolationStrength: Float = DEFAULT_MULTIPLIER
) {
    fun normalized(): LiveEnhancementTuning = copy(
        motionBlurStrength = motionBlurStrength.coerceIn(MIN_MULTIPLIER, MAX_BLUR_MULTIPLIER),
        bloomIntensity = bloomIntensity.coerceIn(MIN_MULTIPLIER, MAX_VISUAL_MULTIPLIER),
        bloomThresholdOffset = bloomThresholdOffset.coerceIn(MIN_THRESHOLD_OFFSET, MAX_THRESHOLD_OFFSET),
        dlssSharpness = dlssSharpness.coerceIn(MIN_MULTIPLIER, MAX_VISUAL_MULTIPLIER),
        nightWarmth = nightWarmth.coerceIn(0.0f, 1.0f),
        deblockStrength = deblockStrength.coerceIn(MIN_MULTIPLIER, MAX_VISUAL_MULTIPLIER),
        debandStrength = debandStrength.coerceIn(MIN_MULTIPLIER, MAX_VISUAL_MULTIPLIER),
        interpolationStrength = interpolationStrength.coerceIn(MIN_MULTIPLIER, MAX_INTERPOLATION_MULTIPLIER)
    )

    val isDefault: Boolean
        get() {
            val n = normalized()
            return abs(n.motionBlurStrength - DEFAULT_MULTIPLIER) < 0.02f &&
                abs(n.bloomIntensity - DEFAULT_MULTIPLIER) < 0.02f &&
                abs(n.bloomThresholdOffset - DEFAULT_THRESHOLD_OFFSET) < 0.01f &&
                abs(n.dlssSharpness - DEFAULT_MULTIPLIER) < 0.02f &&
                n.nightWarmth < 0.02f &&
                abs(n.deblockStrength - DEFAULT_MULTIPLIER) < 0.02f &&
                abs(n.debandStrength - DEFAULT_MULTIPLIER) < 0.02f &&
                abs(n.interpolationStrength - DEFAULT_MULTIPLIER) < 0.02f
        }

    companion object {
        const val MIN_MULTIPLIER = 0.0f
        const val DEFAULT_MULTIPLIER = 1.0f
        const val MAX_BLUR_MULTIPLIER = 1.50f
        const val MAX_VISUAL_MULTIPLIER = 1.60f
        const val MAX_INTERPOLATION_MULTIPLIER = 1.50f

        const val MIN_THRESHOLD_OFFSET = -0.25f
        const val DEFAULT_THRESHOLD_OFFSET = 0.0f
        const val MAX_THRESHOLD_OFFSET = 0.20f

        const val DEFAULT_NIGHT_WARMTH = 0.0f
    }
}

/**
 * 1-tap content-tailored visual profiles that update the fused GPU pipeline instantly.
 */
enum class ContentVisualProfile(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    RTX_QUALITY(
        label = "Calidad RTX (60 Hz)",
        shortLabel = "Calidad RTX",
        description = "Todo al tope pero eficiente: HDR cine cálido, DLSS Calidad + FSR Ultra, bloom cremoso, deblock/deband fuertes y tono cálido acogedor a 60 Hz. Nitidez limpia tipo render RTX sin fundir la GPU."
    ),
    PURE_FLUIDITY(
        label = "Fluidez Pura",
        shortLabel = "Fluidez Pura",
        description = "Interpolación al máximo real del panel (120/144 Hz) con todo el postproceso apagado: la GPU queda libre para el flujo y cada vsync presenta un frame nuevo."
    ),
    CLASSIC_FLUID(
        label = "Clásico Fluido",
        shortLabel = "Clásico Fluido",
        description = "La sensación clásica ultra ligera y natural: colores vivos sin quemar, Bloom cremoso, Blur 180° suave y DLSS nítido."
    ),
    CINEMA_FLUID(
        label = "Cine Fluido",
        shortLabel = "Cine Fluido",
        description = "HDR vívido, Bloom luminoso amplio, Blur 180° cinematográfico y DLSS equilibrado sin tirones."
    ),
    ANIME_VIVID(
        label = "Anime Vivo",
        shortLabel = "Anime Vivo",
        description = "Colores intensos, líneas ultra nítidas (DLSS +25%), Bloom radiante y obturador limpio."
    ),
    ACTION_120HZ(
        label = "Acción 120Hz",
        shortLabel = "Acción 120Hz",
        description = "Interpolación rápida 120 Hz con Blur fusionado en el mismo flujo y HDR/DLSS ágil."
    ),
    NIGHT_MODE(
        label = "Modo Noche",
        shortLabel = "Modo Noche",
        description = "Tono cálido anti-fatiga, protección máxima de luces blancas y fluidez suave para ver a oscuras."
    );

    fun applyTo(current: VideoEnhancementConfig): VideoEnhancementConfig = when (this) {
        RTX_QUALITY -> current.copy(
            // 60 Hz fijos: a esa tasa el coste del postproceso cabe con todo al
            // tope SIN bajar la fluidez, y el obturador 180° da el look "render"
            // cinematográfico. La calidez viene del tono (nightWarmth 0.35, no
            // modo noche oscuro) + saturación HDR contenida (nada de quemar).
            // Nitidez limpia anti-halo (DLSS Calidad ×1.05, no al máximo: el
            // exceso de sharpening es lo que delata lo falso).
            frameInterpolation = FrameInterpolationMode.HZ_60,
            interpolationMethod = InterpolationMethod.RIFE_FILM_IA,
            hdrMode = HdrMode.CINEMA,
            hdrColorConfig = HdrColorPreset.BALANCED.config.copy(
                saturation = 1.14f,
                brightness = 0.02f,
                highlightProtection = 0.72f,
                toneMappingFilter = HdrToneMappingFilter.NATURAL_BT2390
            ),
            bloomMode = BloomMode.CINEMA,
            motionBlurMode = MotionBlurMode.CINEMATIC,
            dlssMode = DlssMode.QUALITY,
            dlss4kUpscale = false,
            upscaleTech = UpscaleTechMode.FSR_ULTRA,
            deblockMode = DeblockMode.STRONG,
            debandMode = DebandMode.CINEMA_DARK,
            autoQualityCalibration = false,
            liveTuning = LiveEnhancementTuning(
                motionBlurStrength = 0.75f,
                bloomIntensity = 1.15f,
                bloomThresholdOffset = -0.04f,
                dlssSharpness = 1.05f,
                nightWarmth = 0.35f,
                deblockStrength = 0.80f,
                debandStrength = 0.85f,
                interpolationStrength = 1.0f
            )
        )

        PURE_FLUIDITY -> current.copy(
            // Objetivo 144: el pacer lo capa al modo real del panel (120 en la
            // mayoría), así que siempre corre al máximo que la pantalla dé.
            // Todo el postproceso VISUAL apagado (bloom/blur/HDR/deblock/deband
            // = 0 pases extra) y DLSS en Rendimiento solo para no perder el
            // detalle del frame: el presupuesto GPU es para el flujo MEMC.
            frameInterpolation = FrameInterpolationMode.HZ_144,
            interpolationMethod = InterpolationMethod.RIFE_FILM_IA,
            hdrMode = HdrMode.OFF,
            bloomMode = BloomMode.OFF,
            motionBlurMode = MotionBlurMode.OFF,
            dlssMode = DlssMode.PERFORMANCE,
            dlss4kUpscale = false,
            upscaleTech = UpscaleTechMode.FSR_EDGE,
            deblockMode = DeblockMode.OFF,
            debandMode = DebandMode.OFF,
            autoQualityCalibration = false,
            liveTuning = LiveEnhancementTuning(
                motionBlurStrength = 0.0f,
                bloomIntensity = 0.0f,
                bloomThresholdOffset = 0.0f,
                dlssSharpness = 0.85f,
                nightWarmth = 0.0f,
                deblockStrength = 0.0f,
                debandStrength = 0.0f,
                interpolationStrength = 1.10f
            )
        )

        CLASSIC_FLUID -> current.copy(
            frameInterpolation = FrameInterpolationMode.OFF,
            hdrMode = HdrMode.DYNAMIC,
            hdrColorConfig = HdrColorPreset.BALANCED.config.copy(
                saturation = 1.18f,
                brightness = 0.02f,
                highlightProtection = 0.65f,
                toneMappingFilter = HdrToneMappingFilter.NATURAL_BT2390
            ),
            bloomMode = BloomMode.SOFT,
            motionBlurMode = MotionBlurMode.CINEMATIC,
            dlssMode = DlssMode.BALANCED,
            upscaleTech = UpscaleTechMode.FSR_EDGE,
            deblockMode = DeblockMode.OFF,
            debandMode = DebandMode.STANDARD,
            autoQualityCalibration = false,
            liveTuning = LiveEnhancementTuning(
                motionBlurStrength = 0.90f,
                bloomIntensity = 1.10f,
                bloomThresholdOffset = -0.06f,
                dlssSharpness = 0.96f,
                nightWarmth = 0.0f,
                deblockStrength = 0.70f,
                debandStrength = 0.65f
            )
        )

        CINEMA_FLUID -> current.copy(
            frameInterpolation = if (current.frameInterpolation == FrameInterpolationMode.OFF) {
                FrameInterpolationMode.OFF
            } else {
                FrameInterpolationMode.HZ_60
            },
            hdrMode = HdrMode.DYNAMIC,
            hdrColorConfig = HdrColorPreset.BALANCED.config.copy(
                saturation = 1.18f,
                brightness = 0.01f,
                highlightProtection = 0.68f
            ),
            bloomMode = BloomMode.SOFT,
            motionBlurMode = MotionBlurMode.CINEMATIC,
            dlssMode = DlssMode.BALANCED,
            upscaleTech = UpscaleTechMode.FSR_EDGE,
            deblockMode = DeblockMode.SOFT,
            debandMode = DebandMode.CINEMA_DARK,
            autoQualityCalibration = false,
            liveTuning = LiveEnhancementTuning(
                motionBlurStrength = 0.88f,
                bloomIntensity = 1.10f,
                bloomThresholdOffset = -0.05f,
                dlssSharpness = 0.96f,
                nightWarmth = 0.0f,
                deblockStrength = 0.65f,
                debandStrength = 0.75f
            )
        )

        ANIME_VIVID -> current.copy(
            hdrMode = HdrMode.CINEMA,
            hdrColorConfig = HdrColorPreset.VIVID_CINEMA.config.copy(
                saturation = 1.26f,
                brightness = 0.02f,
                highlightProtection = 0.64f
            ),
            bloomMode = BloomMode.CINEMA,
            motionBlurMode = MotionBlurMode.LIGHT,
            dlssMode = DlssMode.QUALITY,
            upscaleTech = UpscaleTechMode.FSR_ULTRA,
            deblockMode = DeblockMode.STRONG,
            debandMode = DebandMode.CINEMA_DARK,
            autoQualityCalibration = false,
            liveTuning = LiveEnhancementTuning(
                motionBlurStrength = 0.70f,
                bloomIntensity = 1.20f,
                bloomThresholdOffset = -0.06f,
                dlssSharpness = 1.12f,
                nightWarmth = 0.0f,
                deblockStrength = 0.85f,
                debandStrength = 0.85f
            )
        )

        ACTION_120HZ -> current.copy(
            frameInterpolation = FrameInterpolationMode.HZ_120,
            hdrMode = HdrMode.DYNAMIC,
            hdrColorConfig = HdrColorPreset.BALANCED.config.copy(
                saturation = 1.18f,
                highlightProtection = 0.68f
            ),
            bloomMode = BloomMode.SOFT,
            motionBlurMode = MotionBlurMode.CINEMATIC,
            dlssMode = DlssMode.BALANCED,
            upscaleTech = UpscaleTechMode.FSR_EDGE,
            deblockMode = DeblockMode.SOFT,
            debandMode = DebandMode.STANDARD,
            autoQualityCalibration = false,
            liveTuning = LiveEnhancementTuning(
                motionBlurStrength = 0.85f,
                bloomIntensity = 1.05f,
                bloomThresholdOffset = -0.05f,
                dlssSharpness = 0.98f,
                nightWarmth = 0.0f,
                deblockStrength = 0.65f,
                debandStrength = 0.65f
            )
        )

        NIGHT_MODE -> current.copy(
            hdrMode = HdrMode.DYNAMIC,
            hdrColorConfig = HdrColorPreset.ANTI_BURN.config.copy(
                saturation = 1.02f,
                brightness = -0.06f,
                highlightProtection = 0.92f
            ),
            bloomMode = BloomMode.SOFT,
            motionBlurMode = MotionBlurMode.CINEMATIC,
            dlssMode = DlssMode.PERFORMANCE,
            upscaleTech = UpscaleTechMode.FSR_EDGE,
            deblockMode = DeblockMode.SOFT,
            debandMode = DebandMode.CINEMA_DARK,
            autoQualityCalibration = false,
            liveTuning = LiveEnhancementTuning(
                motionBlurStrength = 0.88f,
                bloomIntensity = 0.72f,
                bloomThresholdOffset = 0.04f,
                dlssSharpness = 0.88f,
                nightWarmth = 0.55f,
                deblockStrength = 0.70f,
                debandStrength = 0.85f
            )
        )
    }
}

/**
 * Atomic snapshot read by GPU shaders on every `drawFrame()` with zero locks or allocations.
 */
data class LiveVideoEnhancementSnapshot(
    val hdrMode: HdrMode = HdrMode.OFF,
    val hdrColorConfig: HdrColorConfig = HdrColorConfig(),
    val bloomMode: BloomMode = BloomMode.OFF,
    val dlssMode: DlssMode = DlssMode.OFF,
    val motionBlurMode: MotionBlurMode = MotionBlurMode.OFF,
    val tuning: LiveEnhancementTuning = LiveEnhancementTuning(),
    val bypassPreview: Boolean = false,
    val upscaleTech: UpscaleTechMode = UpscaleTechMode.FSR_EDGE,
    val deblockMode: DeblockMode = DeblockMode.OFF,
    val debandMode: DebandMode = DebandMode.OFF,
    val interpolationMethod: InterpolationMethod = InterpolationMethod.RIFE_FILM_IA,
    val dlss4kUpscale: Boolean = false,
    val frameInterpolation: FrameInterpolationMode = FrameInterpolationMode.OFF,
    val aspectMode: VideoAspectMode = VideoAspectMode.FIT,
    val playbackSpeed: Float = 1.0f
)

/**
 * Thread-safe 0ms live state manager bridging Compose UI sliders/chips/Before-After toggle
 * directly to active OpenGL uniforms without tearing down ExoPlayer.
 */
object LiveVideoEnhancementManager {
    @Volatile
    private var snapshot: LiveVideoEnhancementSnapshot = LiveVideoEnhancementSnapshot()

    private val _stateFlow = MutableStateFlow(snapshot)
    val stateFlow: StateFlow<LiveVideoEnhancementSnapshot> = _stateFlow.asStateFlow()

    fun syncFromConfig(config: VideoEnhancementConfig) {
        val cleanColor = config.hdrColorConfig.normalized()
        val cleanTuning = config.liveTuning.normalized()
        ColorToneManager.updateLiveColorConfig(cleanColor)
        val next = snapshot.copy(
            hdrMode = config.hdrMode,
            hdrColorConfig = cleanColor,
            bloomMode = config.bloomMode,
            dlssMode = config.dlssMode,
            motionBlurMode = config.motionBlurMode,
            tuning = cleanTuning,
            upscaleTech = config.upscaleTech,
            deblockMode = config.deblockMode,
            debandMode = config.debandMode,
            interpolationMethod = config.interpolationMethod,
            dlss4kUpscale = config.dlss4kUpscale,
            frameInterpolation = config.frameInterpolation,
            aspectMode = config.aspectMode,
            playbackSpeed = config.playbackSpeed
        )
        snapshot = next
        _stateFlow.value = next
    }

    fun setBypassPreview(enabled: Boolean) {
        if (snapshot.bypassPreview == enabled) return
        val next = snapshot.copy(bypassPreview = enabled)
        snapshot = next
        _stateFlow.value = next
    }

    fun currentSnapshot(): LiveVideoEnhancementSnapshot = snapshot
}

/**
 * Unified high-speed OpenGL GlEffect that fuses:
 * 1. Edge-Preserving Anti-Compression Deblock (cleans H.264/HEVC blocks before upscaling)
 * 2. Combo FSR Edge (directional gradient edge reconstruction + RCAS anti-ringing) / CAS
 * 3. Midtone-neutral Vivid HDR + ColorToneManager anti-burnout highlight rolloff + Night warmth
 * 4. Creamy Wide-Radius Micro-Halo Bloom (1/8 + 1/16 res = 1.8% of 1080p pixels -> <0.15ms GPU)
 * 5. Dark-Scene 10-bit Debanding + Triangular Ordered IGN Dither
 * 6. Instant 0ms Before/After bypass preview with zero ExoPlayer restarts.
 */
@OptIn(UnstableApi::class)
class FusedVisualPostProcessEffect(
    private val fallbackSnapshot: LiveVideoEnhancementSnapshot,
    private val liveSnapshotProvider: (() -> LiveVideoEnhancementSnapshot)? = null,
    private val lightweightMode: Boolean = false,
    private val dlss4kEnabled: Boolean = false,
    private val isLowEndDevice: Boolean = false
) : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        if (liveSnapshotProvider != null) return false
        return fallbackSnapshot.hdrMode == HdrMode.OFF &&
            fallbackSnapshot.bloomMode == BloomMode.OFF &&
            fallbackSnapshot.dlssMode == DlssMode.OFF &&
            !fallbackSnapshot.dlss4kUpscale &&
            !dlss4kEnabled &&
            fallbackSnapshot.deblockMode == DeblockMode.OFF &&
            fallbackSnapshot.debandMode == DebandMode.OFF &&
            fallbackSnapshot.tuning.nightWarmth <= 0.01f
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return FusedVisualPostProcessShaderProgram(
            useHdr = useHdr,
            fallbackSnapshot = fallbackSnapshot,
            liveSnapshotProvider = liveSnapshotProvider,
            lightweightMode = lightweightMode,
            dlss4kEnabled = dlss4kEnabled || fallbackSnapshot.dlss4kUpscale,
            isLowEndDevice = isLowEndDevice
        )
    }
}

@OptIn(UnstableApi::class)
internal class FusedVisualPostProcessShaderProgram(
    useHdr: Boolean,
    private val fallbackSnapshot: LiveVideoEnhancementSnapshot,
    private val liveSnapshotProvider: (() -> LiveVideoEnhancementSnapshot)? = null,
    private val lightweightMode: Boolean = false,
    private val dlss4kEnabled: Boolean = false,
    private val isLowEndDevice: Boolean = false
) : BaseGlShaderProgram(useHdr, 6) {

    private data class MicroFbo(
        val texId: Int,
        val fboId: Int,
        val width: Int,
        val height: Int
    )

    private fun createQuadProgram(fragmentShader: String): GlProgram = try {
        GlProgram(VERTEX_SHADER, fragmentShader).apply {
            setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
        }
    } catch (e: Exception) {
        throw VideoFrameProcessingException.from(e)
    }

    private val glProgram: GlProgram = createQuadProgram(
        if (lightweightMode) LIGHTWEIGHT_FRAGMENT_SHADER else FRAGMENT_SHADER
    )
    private var microExtractProgram: GlProgram? = null
    private var microSpreadProgram: GlProgram? = null

    private var texWidth = 1
    private var texHeight = 1
    private var outputWidth = 1
    private var outputHeight = 1
    private var microConfiguredW = 0
    private var microConfiguredH = 0
    private var bloomMicroA: MicroFbo? = null
    private var bloomMicroB: MicroFbo? = null
    private var microBloomFailed = false
    private var dummyBloomTexId = 0

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texWidth = inputWidth.coerceAtLeast(1)
        texHeight = inputHeight.coerceAtLeast(1)
        val maxTexArr = IntArray(1)
        runCatching { GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexArr, 0) }
        val hwMaxTex = if (maxTexArr[0] >= 1024) maxTexArr[0] else 4096
        val targetSize = VideoEnhancementMath.computeDlssTargetSize(
            inputWidth = texWidth,
            inputHeight = texHeight,
            dlss4kEnabled = dlss4kEnabled,
            isLowEnd = isLowEndDevice || lightweightMode,
            maxGlTextureSize = hwMaxTex
        )
        outputWidth = targetSize.width
        outputHeight = targetSize.height
        return targetSize
    }

    private fun ensureDummyBloomTexture(): Int {
        if (dummyBloomTexId != 0) return dummyBloomTexId
        val texArr = IntArray(1)
        GLES20.glGenTextures(1, texArr, 0)
        val texId = texArr[0]
        if (texId != 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            val blackPixel = java.nio.ByteBuffer.allocateDirect(4).apply {
                put(0.toByte()); put(0.toByte()); put(0.toByte()); put(255.toByte())
                flip()
            }
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D,
                0,
                GLES20.GL_RGBA,
                1,
                1,
                0,
                GLES20.GL_RGBA,
                GLES20.GL_UNSIGNED_BYTE,
                blackPixel
            )
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            dummyBloomTexId = texId
        }
        return dummyBloomTexId
    }

    private fun allocateMicroFbo(width: Int, height: Int): MicroFbo {
        val safeW = width.coerceAtLeast(16)
        val safeH = height.coerceAtLeast(12)
        val prevFbo = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
        val fboArr = IntArray(1)
        GLES20.glGenFramebuffers(1, fboArr, 0)
        val fboId = fboArr[0]
        val texId = GlUtil.createTexture(safeW, safeH, false)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            texId,
            0
        )
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            runCatching { GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0) }
            runCatching { GLES20.glDeleteTextures(1, intArrayOf(texId), 0) }
            throw IllegalStateException("MicroBloom FBO incomplete: $status")
        }
        return MicroFbo(texId, fboId, safeW, safeH)
    }

    private fun ensureMicroBloomReady(): Boolean {
        if (microBloomFailed) return false
        return try {
            if (microExtractProgram == null) {
                microExtractProgram = createQuadProgram(MICRO_BLOOM_EXTRACT_SHADER)
            }
            if (microSpreadProgram == null) {
                microSpreadProgram = createQuadProgram(MICRO_BLOOM_SPREAD_SHADER)
            }
            if (microConfiguredW != texWidth || microConfiguredH != texHeight || bloomMicroA == null || bloomMicroB == null) {
                releaseMicroFbos()
                val wA = (texWidth / 3).coerceIn(96, 480)
                val hA = (texHeight / 3).coerceIn(54, 270)
                val wB = (wA / 2).coerceIn(48, 240)
                val hB = (hA / 2).coerceIn(27, 135)
                bloomMicroA = allocateMicroFbo(wA, hA)
                bloomMicroB = allocateMicroFbo(wB, hB)
                microConfiguredW = texWidth
                microConfiguredH = texHeight
            }
            bloomMicroA != null && bloomMicroB != null
        } catch (_: Exception) {
            microBloomFailed = true
            releaseMicroFbos()
            false
        }
    }

    private fun releaseMicroFbos() {
        listOfNotNull(bloomMicroA, bloomMicroB).forEach { buf ->
            runCatching { GLES20.glDeleteFramebuffers(1, intArrayOf(buf.fboId), 0) }
            runCatching { GLES20.glDeleteTextures(1, intArrayOf(buf.texId), 0) }
        }
        bloomMicroA = null
        bloomMicroB = null
        microConfiguredW = 0
        microConfiguredH = 0
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val snap = liveSnapshotProvider?.invoke() ?: fallbackSnapshot
        val color = snap.hdrColorConfig.normalized()
        val tuning = snap.tuning.normalized()

        val effectiveBloomIntensity = if (snap.bloomMode == BloomMode.OFF) {
            0.0f
        } else {
            (snap.bloomMode.intensity * tuning.bloomIntensity).coerceIn(0.0f, 1.85f)
        }
        val effectiveBloomThreshold = (snap.bloomMode.threshold + tuning.bloomThresholdOffset)
            .coerceIn(0.26f, 0.90f)
        val effectiveBloomRadius = snap.bloomMode.radiusPx.coerceIn(1.8f, 7.5f)
        val is4kActive = dlss4kEnabled && outputWidth > texWidth
        val baseDlssSharp = if (snap.dlssMode == DlssMode.OFF) {
            if (is4kActive) 0.85f else 0.0f
        } else {
            snap.dlssMode.sharpness
        }
        val effectiveDlssSharpness = (baseDlssSharp * tuning.dlssSharpness).coerceIn(0.0f, 1.90f)
        val effectiveUpscaleTech = snap.upscaleTech.shaderId
        val dlss4kScaleRatio = if (is4kActive) {
            (outputWidth.toFloat() / texWidth.toFloat()).coerceIn(1.0f, 4.5f)
        } else {
            1.0f
        }
        val effectiveDeblockStrength = if (snap.deblockMode == DeblockMode.OFF) {
            0.0f
        } else {
            (snap.deblockMode.strength * tuning.deblockStrength).coerceIn(0.0f, 1.45f)
        }
        val effectiveDebandStrength = if (snap.debandMode == DebandMode.OFF) {
            0.0f
        } else {
            (snap.debandMode.strength * tuning.debandStrength).coerceIn(0.0f, 1.50f)
        }

        // Run ultra-fast 1/8 + 1/16 micro-halo bloom passes ONLY when Bloom is enabled (< 1.8% of 1080p pixels!)
        var bloomHaloTexId = ensureDummyBloomTexture().takeIf { it != 0 } ?: inputTexId
        var hasMicroBloom = false
        if (!snap.bypassPreview && effectiveBloomIntensity > 0.005f && ensureMicroBloomReady()) {
            val fboA = bloomMicroA
            val fboB = bloomMicroB
            val extractProg = microExtractProgram
            val spreadProg = microSpreadProgram
            if (fboA != null && fboB != null && extractProg != null && spreadProg != null) {
                val prevFbo = IntArray(1)
                val prevViewport = IntArray(4)
                GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
                GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, prevViewport, 0)
                try {
                    // Micro-Pass 1 (W/8 x H/8): Karis anti-firefly soft-knee highlight extraction
                    GlUtil.focusFramebufferUsingCurrentContext(fboA.fboId, fboA.width, fboA.height)
                    extractProg.use()
                    extractProg.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                    extractProg.setFloatsUniform("uTexelSize", floatArrayOf(1.0f / texWidth, 1.0f / texHeight))
                    extractProg.setFloatUniform("uBloomThreshold", effectiveBloomThreshold)
                    extractProg.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                    // Micro-Pass 2 (W/12 x H/12): 9-tap silky wide Kawase halo spread
                    GlUtil.focusFramebufferUsingCurrentContext(fboB.fboId, fboB.width, fboB.height)
                    spreadProg.use()
                    spreadProg.setSamplerTexIdUniform("uTexSampler", fboA.texId, 0)
                    spreadProg.setFloatsUniform("uTexelSize", floatArrayOf(1.0f / fboA.width, 1.0f / fboA.height))
                    spreadProg.setFloatUniform("uSpreadScale", (effectiveBloomRadius / 2.8f).coerceIn(0.95f, 2.25f))
                    spreadProg.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

                    bloomHaloTexId = fboB.texId
                    hasMicroBloom = true
                } catch (_: Exception) {
                    microBloomFailed = true
                    releaseMicroFbos()
                    hasMicroBloom = false
                } finally {
                    // Always restore BaseGlShaderProgram's bound output FBO & full viewport
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
                    GLES20.glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3])
                }
            }
        }

        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.setSamplerTexIdUniform("uTexBloom", bloomHaloTexId, 1)
        glProgram.setFloatsUniform("uTexelSize", floatArrayOf(1.0f / texWidth, 1.0f / texHeight))
        glProgram.setFloatsUniform("uInputSize", floatArrayOf(texWidth.toFloat(), texHeight.toFloat()))
        glProgram.setFloatUniform("uDlss4kScale", dlss4kScaleRatio)
        glProgram.setFloatUniform("uBypassPreview", if (snap.bypassPreview) 1.0f else 0.0f)
        glProgram.setFloatUniform("uHasMicroBloom", if (hasMicroBloom) 1.0f else 0.0f)

        // HDR + ColorToneManager uniforms
        glProgram.setFloatUniform("uHdrContrast", snap.hdrMode.contrastBoost)
        glProgram.setFloatUniform("uHdrShadowLift", snap.hdrMode.shadowLift)
        glProgram.setFloatUniform("uHdrVibrance", snap.hdrMode.vibrance)
        glProgram.setFloatUniform("uHdrHeadroom", snap.hdrMode.highlightHeadroom)
        glProgram.setFloatUniform("uColorSaturation", color.saturation)
        glProgram.setFloatUniform("uColorBrightness", color.brightness)
        glProgram.setFloatUniform("uHighlightProtection", color.highlightProtection)
        glProgram.setFloatUniform("uToneMapMode", color.toneMappingFilter.shaderId.toFloat())
        glProgram.setFloatUniform("uDynamicToneMapping", if (color.dynamicToneMapping) 1.0f else 0.0f)
        glProgram.setFloatUniform("uDynamicHeadroom", color.dynamicHeadroomStrength)
        glProgram.setFloatUniform("uNightWarmth", tuning.nightWarmth)

        // Bloom uniforms
        glProgram.setFloatUniform("uBloomIntensity", effectiveBloomIntensity)
        glProgram.setFloatUniform("uBloomThreshold", effectiveBloomThreshold)
        glProgram.setFloatUniform("uBloomRadius", effectiveBloomRadius)

        // FSR Edge / DLSS + Deblock + Deband uniforms
        glProgram.setFloatUniform("uDlssSharpness", effectiveDlssSharpness)
        glProgram.setFloatUniform("uUpscaleTech", effectiveUpscaleTech)
        glProgram.setFloatUniform("uDeblockStrength", effectiveDeblockStrength)
        glProgram.setFloatUniform("uDebandStrength", effectiveDebandStrength)

        glProgram.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
        releaseMicroFbos()
        if (dummyBloomTexId != 0) {
            runCatching { GLES20.glDeleteTextures(1, intArrayOf(dummyBloomTexId), 0) }
            dummyBloomTexId = 0
        }
        runCatching { microExtractProgram?.delete() }
        runCatching { microSpreadProgram?.delete() }
        microExtractProgram = null
        microSpreadProgram = null
        glProgram.delete()
    }

    companion object {
        internal val VERTEX_SHADER = """
            #version 100
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_Position = aFramePosition;
                vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """.trimIndent()

        /**
         * Micro-Pass 1 (1/8 resolution): Karis-weighted anti-firefly soft-knee highlight extraction
         * preserving rich neon, gold, fire, and specular hues without gray washout.
         */
        internal val MICRO_BLOOM_EXTRACT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uBloomThreshold;
            varying vec2 vTexSamplingCoord;

            vec3 extractGlow(vec3 c, float threshold) {
                float effectiveThr = clamp(threshold, 0.30, 0.95);
                float br = max(c.r, max(c.g, c.b));
                float sat = br - min(c.r, min(c.g, c.b));
                float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
                float energy = max(br, luma * 0.90 + sat * 0.30);
                float knee = 0.34;
                float soft = clamp(energy - effectiveThr + knee, 0.0, 2.0 * knee);
                soft = (soft * soft) / max(4.0 * knee, 0.0001);
                float contrib = max(soft, energy - effectiveThr) / max(energy, 0.0001);
                vec3 raw = c * clamp(contrib * 1.25, 0.0, 1.75);
                // Mild Karis anti-firefly guard keeps bright neon/lamps luminous without sparkling artifacts
                float karis = 1.0 / (1.0 + max(raw.r, max(raw.g, raw.b)) * 0.18);
                return raw * karis;
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec2 texStep = uTexelSize * 1.35;
                vec3 g0 = extractGlow(texture2D(uTexSampler, clamp(uv + vec2(-texStep.x, -texStep.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                vec3 g1 = extractGlow(texture2D(uTexSampler, clamp(uv + vec2( texStep.x, -texStep.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                vec3 g2 = extractGlow(texture2D(uTexSampler, clamp(uv + vec2(-texStep.x,  texStep.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                vec3 g3 = extractGlow(texture2D(uTexSampler, clamp(uv + vec2( texStep.x,  texStep.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                vec3 gC = extractGlow(texture2D(uTexSampler, uv).rgb, uBloomThreshold);
                vec3 acc = gC * 0.28 + (g0 + g1 + g2 + g3) * 0.18;
                gl_FragColor = vec4(acc, 1.0);
            }
        """.trimIndent()

        /**
         * Micro-Pass 2 (1/16 resolution): Silky 9-tap tent/Kawase spread with subtle cinema anamorphic
         * horizontal warmth. Hardware bilinear filtering on readback produces a wide 40px+ dreamy halo.
         */
        internal val MICRO_BLOOM_SPREAD_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uSpreadScale;
            varying vec2 vTexSamplingCoord;

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec2 s = uTexelSize * vec2(1.85 * uSpreadScale, 1.45 * uSpreadScale);
                vec3 c  = texture2D(uTexSampler, uv).rgb * 0.24;
                vec3 n  = texture2D(uTexSampler, clamp(uv + vec2(0.0, -s.y), vec2(0.0), vec2(1.0))).rgb * 0.12;
                vec3 so = texture2D(uTexSampler, clamp(uv + vec2(0.0,  s.y), vec2(0.0), vec2(1.0))).rgb * 0.12;
                vec3 w  = texture2D(uTexSampler, clamp(uv + vec2(-s.x, 0.0), vec2(0.0), vec2(1.0))).rgb * 0.13;
                vec3 e  = texture2D(uTexSampler, clamp(uv + vec2( s.x, 0.0), vec2(0.0), vec2(1.0))).rgb * 0.13;
                vec3 nw = texture2D(uTexSampler, clamp(uv + vec2(-s.x, -s.y), vec2(0.0), vec2(1.0))).rgb * 0.065;
                vec3 ne = texture2D(uTexSampler, clamp(uv + vec2( s.x, -s.y), vec2(0.0), vec2(1.0))).rgb * 0.065;
                vec3 sw = texture2D(uTexSampler, clamp(uv + vec2(-s.x,  s.y), vec2(0.0), vec2(1.0))).rgb * 0.065;
                vec3 se = texture2D(uTexSampler, clamp(uv + vec2( s.x,  s.y), vec2(0.0), vec2(1.0))).rgb * 0.065;
                gl_FragColor = vec4(c + n + so + w + e + nw + ne + sw + se, 1.0);
            }
        """.trimIndent()

        /**
         * Ultra-fast 5-tap fused Deblock + FSR Edge / CAS + Vivid HDR + Micro-Halo Bloom +
         * Triangular IGN Deband shader for low-end GPUs and 90–144 Hz interpolation.
         * Zero extra texture fetches, zero transcendental math, 0ms Before/After bypass.
         */
        internal val LIGHTWEIGHT_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform sampler2D uTexBloom;
            uniform vec2 uTexelSize;
            uniform vec2 uInputSize;
            uniform float uDlss4kScale;
            uniform float uBypassPreview;
            uniform float uHasMicroBloom;
            uniform float uHdrContrast;
            uniform float uHdrShadowLift;
            uniform float uHdrVibrance;
            uniform float uHdrHeadroom;
            uniform float uColorSaturation;
            uniform float uColorBrightness;
            uniform float uHighlightProtection;
            uniform float uToneMapMode;
            uniform float uDynamicToneMapping;
            uniform float uDynamicHeadroom;
            uniform float uNightWarmth;
            uniform float uBloomIntensity;
            uniform float uBloomThreshold;
            uniform float uBloomRadius;
            uniform float uDlssSharpness;
            uniform float uUpscaleTech;
            uniform float uDeblockStrength;
            uniform float uDebandStrength;
            varying vec2 vTexSamplingCoord;

            float calcLuma(vec3 c) {
                return dot(c, vec3(0.2126, 0.7152, 0.0722));
            }

            vec3 softBloomExtract(vec3 c, float threshold) {
                float effectiveThr = clamp(threshold, 0.30, 0.95);
                float br = max(c.r, max(c.g, c.b));
                float knee = 0.34;
                float soft = clamp(br - effectiveThr + knee, 0.0, 2.0 * knee);
                soft = (soft * soft) / max(4.0 * knee, 0.0001);
                float w = max(soft, br - effectiveThr) / max(br, 0.0001);
                return c * clamp(w * 1.24, 0.0, 1.72);
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 baseSample = texture2D(uTexSampler, uv);
                if (uBypassPreview > 0.5 ||
                    (uHdrContrast <= 0.005 && abs(uColorSaturation - 1.0) <= 0.01 &&
                     uBloomIntensity <= 0.005 && uDlssSharpness <= 0.01 && uDlss4kScale <= 1.05 &&
                     uNightWarmth <= 0.01 && uDeblockStrength <= 0.01 && uDebandStrength <= 0.01)
                ) {
                    gl_FragColor = baseSample;
                    return;
                }

                bool use4kGrid = uDlss4kScale > 1.05;
                vec2 centerIdx = floor(uv * max(uInputSize, vec2(1.0)));
                vec2 subOffset = (uv * max(uInputSize, vec2(1.0))) - (centerIdx + 0.5);
                vec2 sampleUv = use4kGrid ? clamp((centerIdx + 0.5) * uTexelSize, vec2(0.0), vec2(1.0)) : uv;

                vec3 rgb = clamp(use4kGrid ? texture2D(uTexSampler, sampleUv).rgb : baseSample.rgb, 0.0, 1.0);
                vec2 dx = vec2(uTexelSize.x, 0.0);
                vec2 dy = vec2(0.0, uTexelSize.y);

                // Shared 4-cardinal fetch reused across Deblock + 4K Pattern EASU + FSR Edge/RCAS + HDR clarity
                vec3 cN = clamp(texture2D(uTexSampler, clamp(sampleUv - dy, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cS = clamp(texture2D(uTexSampler, clamp(sampleUv + dy, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cW = clamp(texture2D(uTexSampler, clamp(sampleUv - dx, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cE = clamp(texture2D(uTexSampler, clamp(sampleUv + dx, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);

                float lC = calcLuma(rgb);
                float lN = calcLuma(cN);
                float lS = calcLuma(cS);
                float lW = calcLuma(cW);
                float lE = calcLuma(cE);

                float minNbr0 = min(lC, min(min(lN, lS), min(lW, lE)));
                float maxNbr0 = max(lC, max(max(lN, lS), max(lW, lE)));
                float span = maxNbr0 - minNbr0;

                // Source-aware noise/compression guard: avoids amplifying blocky low-bitrate noise when upscaling to 4K
                float cleanSignalGuard = smoothstep(0.016, 0.085, span);

                // 0. Strictly Edge-Preserving Anti-Compression Deblock & Dark Band Pre-Smooth (0% bleed on real detail)
                float autoDeblock = use4kGrid ? max(uDeblockStrength, (1.0 - cleanSignalGuard) * 0.42) : uDeblockStrength;
                if (autoDeblock > 0.01 || uDebandStrength > 0.01) {
                    if (autoDeblock > 0.01) {
                        float thr = mix(0.018, 0.058, clamp(autoDeblock, 0.0, 1.25));
                        float invThr2 = 1.0 / max(thr * thr, 0.00015);
                        float dN = lN - lC;
                        float dS = lS - lC;
                        float dW = lW - lC;
                        float dE = lE - lC;
                        float wN = 1.0 / (1.0 + dN * dN * invThr2);
                        float wS = 1.0 / (1.0 + dS * dS * invThr2);
                        float wW = 1.0 / (1.0 + dW * dW * invThr2);
                        float wE = 1.0 / (1.0 + dE * dE * invThr2);
                        vec3 deblocked = (rgb + cN * wN + cS * wS + cW * wW + cE * wE) / (1.0 + wN + wS + wW + wE);
                        float flatMask = 1.0 - smoothstep(0.022, 0.135, span);
                        float flatArea = flatMask * flatMask;
                        rgb = mix(rgb, deblocked, clamp(autoDeblock * 0.80, 0.0, 0.84) * flatArea);
                        lC = calcLuma(rgb);
                    }
                    if (uDebandStrength > 0.01 && lC < 0.44) {
                        float bandFlat = (1.0 - smoothstep(0.005, 0.032, span)) * (1.0 - smoothstep(0.06, 0.44, lC));
                        vec3 avgCard = 0.25 * (cN + cS + cW + cE);
                        rgb = mix(rgb, avgCard, clamp(uDebandStrength * 0.42, 0.0, 0.50) * bandFlat);
                        lC = calcLuma(rgb);
                    }
                }

                // 0B. Real DLSS 4K Sub-Pixel Pattern Reconstruction when outputting enlarged pixel grid
                if (use4kGrid) {
                    float tx = subOffset.x;
                    float ty = subOffset.y;
                    vec3 reconX = (0.5 * tx * (tx - 1.0)) * cW + (1.0 - tx * tx) * rgb + (0.5 * tx * (tx + 1.0)) * cE;
                    vec3 reconY = (0.5 * ty * (ty - 1.0)) * cN + (1.0 - ty * ty) * rgb + (0.5 * ty * (ty + 1.0)) * cS;
                    vec3 recon4k = 0.5 * (reconX + reconY);
                    vec3 minC = min(rgb, min(min(cN, cS), min(cW, cE)));
                    vec3 maxC = max(rgb, max(max(cN, cS), max(cW, cE)));
                    vec3 ov = vec3(0.045 * cleanSignalGuard * min(uDlssSharpness, 1.35));
                    rgb = clamp(recon4k, minC - ov, maxC + ov);
                    lC = calcLuma(rgb);
                }

                // 1. Clean Perceptual FSR Edge (diagonal staircasing AA + punchy RCAS sharpening, zero text blur)
                if (uDlssSharpness > 0.01) {
                    float minL = min(lC, min(min(lN, lS), min(lW, lE)));
                    float maxL = max(lC, max(max(lN, lS), max(lW, lE)));
                    float contrast = maxL - minL;
                    float localAvgL = 0.25 * (lN + lS + lW + lE);
                    float gate = smoothstep(0.014, 0.072, contrast) * mix(0.65, 1.0, cleanSignalGuard);

                    if (uUpscaleTech >= 0.5) {
                        float gx = abs(lE - lW);
                        float gy = abs(lS - lN);
                        float edgeIso = abs(gx - gy) / max(gx + gy, 0.002);
                        float hAlign = clamp(gy / max(gx + gy, 0.002), 0.0, 1.0);
                        vec3 edgePair = mix(0.5 * (cN + cS), 0.5 * (cW + cE), hAlign);
                        float ultraScale = step(1.5, uUpscaleTech);
                        float strongEdge = smoothstep(0.055, 0.18, contrast) * smoothstep(0.55, 0.90, edgeIso);
                        float dirSmoothAmt = clamp(strongEdge * mix(0.04, 0.07, ultraScale), 0.0, 0.08);
                        rgb = mix(rgb, edgePair, dirSmoothAmt);
                        lC = calcLuma(rgb);

                        // Crisp proportional RCAS + texture clarity
                        float rcasAmp = sqrt(clamp(min(minL, 1.0 - maxL) / max(maxL, 0.001), 0.0, 1.0));
                        float rcasW = -rcasAmp * mix(0.22, mix(0.38, 0.45, ultraScale), clamp(uDlssSharpness * 0.72, 0.0, 1.0)) * gate;
                        float rcasL = (lC + rcasW * (lN + lS + lW + lE)) / max(1.0 + 4.0 * rcasW, 0.10);
                        float edgeDetail = (lC - localAvgL) * (mix(0.28, 0.42, ultraScale) * min(uDlssSharpness, 1.45)) * gate;
                        float rcasMargin = mix(0.068, 0.110, ultraScale) * min(uDlssSharpness, 1.40) * mix(0.70, 1.0, cleanSignalGuard);
                        float sharpL = clamp(rcasL + edgeDetail, minL - rcasMargin, maxL + rcasMargin);
                        float lumaRatio = clamp(sharpL / max(lC, 0.008), 0.74, 1.36);
                        rgb = mix(rgb, clamp(rgb * lumaRatio, 0.0, 1.0), smoothstep(0.012, 0.060, lC));
                    } else {
                        float amp = sqrt(clamp(min(minL, 1.0 - maxL) / max(maxL, 0.001), 0.0, 1.0));
                        float w = -amp * mix(0.22, 0.38, clamp(uDlssSharpness * 0.72, 0.0, 1.0)) * gate;
                        float casL = (lC + w * (lN + lS + lW + lE)) / max(1.0 + 4.0 * w, 0.10);
                        float detailLift = (lC - localAvgL) * (0.28 * min(uDlssSharpness, 1.45)) * gate;
                        float margin = 0.095 * min(uDlssSharpness, 1.40) * mix(0.70, 1.0, cleanSignalGuard);
                        float sharpL = clamp(casL + detailLift, minL - margin, maxL + margin);
                        float lumaRatio = clamp(sharpL / max(lC, 0.008), 0.74, 1.36);
                        rgb = mix(rgb, clamp(rgb * lumaRatio, 0.0, 1.0), smoothstep(0.012, 0.060, lC));
                    }
                }

                // 2. Vivid Midtone-Neutral HDR + Automatic Perceptual Saturation & Skin Protection
                if (uHdrContrast > 0.005) {
                    float luma = calcLuma(rgb);
                    float localAvg = 0.25 * (lN + lS + lW + lE);
                    float dynHazard = smoothstep(0.74, 0.97, localAvg) * uDynamicHeadroom * step(0.5, uDynamicToneMapping);

                    float shadowMask = smoothstep(0.02, 0.38, luma) * (1.0 - smoothstep(0.34, 0.80, luma));
                    float lifted = clamp(luma + uHdrShadowLift * shadowMask * 0.45, 0.0, 1.0);
                    float centered = lifted - 0.48;
                    float sCurve = clamp(0.48 + centered * (1.0 + uHdrContrast * 1.08 * (1.0 - 1.75 * centered * centered)), 0.0, 1.0);
                    float clarity = clamp((luma - localAvg) * (0.26 + 0.32 * uHdrContrast), -0.060, 0.060) * smoothstep(0.03, 0.14, luma);
                    float preGamma = clamp(sCurve + clarity, 0.0, 1.0);
                    float expScale = clamp(1.08 + uColorBrightness * 1.25, 0.65, 1.44) * (1.0 - dynHazard * 0.09);
                    float targetLuma = preGamma * expScale;

                    float knee = mix(0.95, 0.85, clamp(uHighlightProtection * 0.70 + dynHazard * 0.18, 0.0, 1.0));
                    float overL = max(targetLuma - knee, 0.0);
                    targetLuma = targetLuma - overL * (overL / (overL + mix(0.48, 0.26, uHighlightProtection)));

                    vec3 scaled = rgb * (targetLuma / max(luma, 0.008));
                    rgb = mix(rgb, scaled, smoothstep(0.01, 0.06, luma));

                    float maxCh = max(rgb.r, max(rgb.g, rgb.b));
                    float minCh = min(rgb.r, min(rgb.g, rgb.b));
                    float sat = maxCh - minCh;
                    float isSkin = smoothstep(0.03, 0.18, rgb.r - rgb.g) * smoothstep(0.02, 0.16, rgb.g - rgb.b);
                    float skinShield = 1.0 - 0.46 * isSkin;
                    float shadowSatGuard = smoothstep(0.016, 0.075, targetLuma);
                    float hiSatGuard = 1.0 - 0.12 * smoothstep(0.90, 0.99, maxCh);
                    float vib = clamp(uColorSaturation, 0.50, 1.60) *
                        (1.0 + uHdrVibrance * (0.64 + 0.60 * (1.0 - sat)) * skinShield * shadowSatGuard * hiSatGuard);
                    rgb = clamp(mix(vec3(calcLuma(rgb)), rgb, vib), 0.0, 1.0);
                } else if (abs(uColorSaturation - 1.0) > 0.01) {
                    rgb = clamp(mix(vec3(calcLuma(rgb)), rgb, clamp(uColorSaturation, 0.50, 1.60)), 0.0, 1.0);
                }

                // 3. Creamy Wide-Radius Micro-Halo Cinema Bloom (hardware bilinear 1/6 halo + crisp inner glow)
                if (uBloomIntensity > 0.005) {
                    vec3 halo;
                    if (uHasMicroBloom > 0.5) {
                        vec3 wideHalo = texture2D(uTexBloom, uv).rgb;
                        vec3 innerGlow = softBloomExtract(rgb, uBloomThreshold) * 0.52;
                        halo = wideHalo * 1.00 + innerGlow * 0.30;
                    } else {
                        vec2 wide = uTexelSize * (uBloomRadius * 2.8);
                        vec3 b0 = softBloomExtract(texture2D(uTexSampler, clamp(uv + vec2(-wide.x, -wide.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                        vec3 b1 = softBloomExtract(texture2D(uTexSampler, clamp(uv + vec2( wide.x, -wide.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                        vec3 b2 = softBloomExtract(texture2D(uTexSampler, clamp(uv + vec2(-wide.x,  wide.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                        vec3 b3 = softBloomExtract(texture2D(uTexSampler, clamp(uv + vec2( wide.x,  wide.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                        halo = softBloomExtract(rgb, uBloomThreshold) * 0.30 + (b0 + b1 + b2 + b3) * 0.25;
                    }
                    float haloL = calcLuma(halo);
                    vec3 vividHalo = max(mix(vec3(haloL), halo, 1.18), vec3(0.0));
                    vec3 glow = vividHalo * uBloomIntensity;
                    glow = glow / (vec3(1.0) + glow * 0.28);
                    rgb = clamp(rgb + glow * (vec3(1.0) - rgb * 0.22), 0.0, 1.0);
                }

                // 4. Optional Night Mode eye-comfort warmth
                if (uNightWarmth > 0.01) {
                    vec3 warmTint = vec3(1.02, 0.96, 0.84);
                    rgb = clamp(mix(rgb, rgb * warmTint, uNightWarmth), 0.0, 1.0);
                }

                // 5. Ultra-fine Dark-Scene Triangular Ordered Dither Debanding (zero visible pixel grain)
                if (uDebandStrength > 0.01) {
                    float outL = calcLuma(rgb);
                    float darkFocus = 1.0 - smoothstep(0.05, 0.42, outL);
                    float blackGuard = smoothstep(0.006, 0.028, outL);
                    float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
                    float tri = ign * 2.0 - 1.0;
                    float triNoise = sign(tri) * (1.0 - sqrt(max(1.0 - abs(tri), 0.0)));
                    float ditherAmp = (mix(0.15, 0.68, darkFocus) / 255.0) * clamp(uDebandStrength, 0.0, 1.25) * blackGuard;
                    rgb = clamp(rgb + vec3(triNoise * ditherAmp), 0.0, 1.0);
                }

                gl_FragColor = vec4(rgb, baseSample.a);
            }
        """.trimIndent()

        /**
         * High-quality fused Edge-Preserving Deblock + Combo FSR Edge (9-tap directional gradient & RCAS) +
         * Midtone-Neutral Vivid HDR + Creamy Micro-Halo Bloom + Dark-Scene Deband & Triangular Dither shader.
         * Zero stutters and zero transcendental math.
         */
        internal val FRAGMENT_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexSampler;
            uniform sampler2D uTexBloom;
            uniform vec2 uTexelSize;
            uniform vec2 uInputSize;
            uniform float uDlss4kScale;
            uniform float uBypassPreview;
            uniform float uHasMicroBloom;
            uniform float uHdrContrast;
            uniform float uHdrShadowLift;
            uniform float uHdrVibrance;
            uniform float uHdrHeadroom;
            uniform float uColorSaturation;
            uniform float uColorBrightness;
            uniform float uHighlightProtection;
            uniform float uToneMapMode;
            uniform float uDynamicToneMapping;
            uniform float uDynamicHeadroom;
            uniform float uNightWarmth;
            uniform float uBloomIntensity;
            uniform float uBloomThreshold;
            uniform float uBloomRadius;
            uniform float uDlssSharpness;
            uniform float uUpscaleTech;
            uniform float uDeblockStrength;
            uniform float uDebandStrength;
            varying vec2 vTexSamplingCoord;

            float calcLuma(vec3 c) {
                return dot(c, vec3(0.2126, 0.7152, 0.0722));
            }

            float hableCurve(float v) {
                return ((v * (0.15 * v + 0.05) + 0.004) / (v * (0.15 * v + 0.30) + 0.06)) - 0.06667;
            }

            // Midtone-neutral HDR tone mapping: keeps 0.18-0.65 midtones bright, crisp and lively
            // while gently compressing overexposed highlights (> 0.70) to prevent clipping/burnout.
            float applyToneMap(float x, float protect, float modeId) {
                float p = clamp(protect, 0.0, 1.0);
                float mapped = x;
                if (modeId < 0.5) {
                    // Vivid midtone-preserved ACES shoulder
                    float drive = x * mix(1.18, 1.08, p);
                    float rawAces = (drive * (2.51 * drive + 0.03)) / (drive * (2.43 * drive + 0.59) + 0.14);
                    float scaled = clamp(rawAces * mix(1.22, 1.10, p), 0.0, 0.99);
                    float upperWeight = smoothstep(0.22, 0.88, x);
                    mapped = mix(x, scaled, upperWeight * (0.48 + 0.44 * p));
                } else if (modeId < 1.5) {
                    // Reinhard Luma with bright midtone anchor
                    float whitePt = mix(1.65, 3.60, p);
                    float rein = x * (1.0 + x / (whitePt * whitePt)) / (1.0 + x);
                    float boosted = clamp(rein * 1.32, 0.0, 0.99);
                    mapped = mix(x, boosted, smoothstep(0.25, 0.92, x));
                } else if (modeId < 2.5) {
                    // Uncharted 2 Hable filmic curve
                    float whitePt = mix(1.85, 3.00, p);
                    float drive = x * (1.58 - 0.16 * p);
                    float hMapped = clamp(hableCurve(drive) / max(hableCurve(whitePt), 0.001), 0.0, 0.99);
                    mapped = mix(x, hMapped, smoothstep(0.18, 0.85, x));
                } else {
                    // BT.2390 EETF: 100% untouched shadows/midtones, silky soft knee on bright peaks
                    float knee = mix(0.88, 0.64, p);
                    float maxOut = mix(0.99, 0.93, p);
                    float t = clamp((x - knee) / max(1.50 - knee, 0.1), 0.0, 1.0);
                    float roll = knee + (maxOut - knee) * (t * (2.0 - t));
                    mapped = (x <= knee) ? x : roll;
                }
                return clamp(mapped, 0.0, 0.995 - 0.030 * p);
            }

            vec3 softBloomExtract(vec3 c, float threshold) {
                float effectiveThr = clamp(threshold, 0.30, 0.95);
                float br = max(c.r, max(c.g, c.b));
                float knee = 0.34;
                float soft = clamp(br - effectiveThr + knee, 0.0, 2.0 * knee);
                soft = (soft * soft) / max(4.0 * knee, 0.0001);
                float contrib = max(soft, br - effectiveThr) / max(br, 0.0001);
                return c * clamp(contrib * 1.24, 0.0, 1.72);
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 baseSample = texture2D(uTexSampler, uv);
                if (uBypassPreview > 0.5 ||
                    (uHdrContrast <= 0.005 && abs(uColorSaturation - 1.0) <= 0.01 &&
                     uBloomIntensity <= 0.005 && uDlssSharpness <= 0.01 && uDlss4kScale <= 1.05 &&
                     uNightWarmth <= 0.01 && uDeblockStrength <= 0.01 && uDebandStrength <= 0.01)
                ) {
                    gl_FragColor = baseSample;
                    return;
                }

                bool use4kGrid = uDlss4kScale > 1.05;
                vec2 centerIdx = floor(uv * max(uInputSize, vec2(1.0)));
                vec2 subOffset = (uv * max(uInputSize, vec2(1.0))) - (centerIdx + 0.5);
                vec2 sampleUv = use4kGrid ? clamp((centerIdx + 0.5) * uTexelSize, vec2(0.0), vec2(1.0)) : uv;

                vec3 rgb = clamp(use4kGrid ? texture2D(uTexSampler, sampleUv).rgb : baseSample.rgb, 0.0, 1.0);
                vec2 dx = vec2(uTexelSize.x, 0.0);
                vec2 dy = vec2(0.0, uTexelSize.y);

                // Cache-coherent shared 3x3 neighborhood reused across Deblock, 4K EASU Reconstruction, FSR Edge & HDR clarity
                vec3 cN  = clamp(texture2D(uTexSampler, clamp(sampleUv - dy, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cS  = clamp(texture2D(uTexSampler, clamp(sampleUv + dy, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cW  = clamp(texture2D(uTexSampler, clamp(sampleUv - dx, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cE  = clamp(texture2D(uTexSampler, clamp(sampleUv + dx, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cNW = clamp(texture2D(uTexSampler, clamp(sampleUv - dx - dy, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cNE = clamp(texture2D(uTexSampler, clamp(sampleUv + dx - dy, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cSW = clamp(texture2D(uTexSampler, clamp(sampleUv - dx + dy, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);
                vec3 cSE = clamp(texture2D(uTexSampler, clamp(sampleUv + dx + dy, vec2(0.0), vec2(1.0))).rgb, 0.0, 1.0);

                float lC  = calcLuma(rgb);
                float lN  = calcLuma(cN);
                float lS  = calcLuma(cS);
                float lW  = calcLuma(cW);
                float lE  = calcLuma(cE);
                float lNW = calcLuma(cNW);
                float lNE = calcLuma(cNE);
                float lSW = calcLuma(cSW);
                float lSE = calcLuma(cSE);

                float minCard0 = min(lC, min(min(lN, lS), min(lW, lE)));
                float maxCard0 = max(lC, max(max(lN, lS), max(lW, lE)));
                float flatSpan = maxCard0 - minCard0;

                // Source-aware noise/compression guard: avoids sharpening compression artifacts on low-bitrate streams
                float gxBase = (lNE + 2.0 * lE + lSE) - (lNW + 2.0 * lW + lSW);
                float gyBase = (lSW + 2.0 * lS + lSE) - (lNW + 2.0 * lN + lNE);
                float edgeMag = abs(gxBase) + abs(gyBase);
                float cleanSignalGuard = smoothstep(0.018, 0.11, flatSpan + edgeMag * 0.25);

                // 0. Strictly Edge-Preserving Anti-Compression Deblock & Dark Band Pre-Smooth (zero bleed onto sharp details)
                float autoDeblock = use4kGrid ? max(uDeblockStrength, (1.0 - cleanSignalGuard) * 0.48) : uDeblockStrength;
                if (autoDeblock > 0.01 || uDebandStrength > 0.01) {
                    if (autoDeblock > 0.01) {
                        float thr = mix(0.018, 0.060, clamp(autoDeblock, 0.0, 1.25));
                        float invThr2 = 1.0 / max(thr * thr, 0.00015);
                        float dN  = lN  - lC;
                        float dS  = lS  - lC;
                        float dW  = lW  - lC;
                        float dE  = lE  - lC;
                        float dNW = lNW - lC;
                        float dNE = lNE - lC;
                        float dSW = lSW - lC;
                        float dSE = lSE - lC;
                        float wN  = 1.0 / (1.0 + dN  * dN  * invThr2);
                        float wS  = 1.0 / (1.0 + dS  * dS  * invThr2);
                        float wW  = 1.0 / (1.0 + dW  * dW  * invThr2);
                        float wE  = 1.0 / (1.0 + dE  * dE  * invThr2);
                        float wNW = 0.65 / (1.0 + dNW * dNW * invThr2);
                        float wNE = 0.65 / (1.0 + dNE * dNE * invThr2);
                        float wSW = 0.65 / (1.0 + dSW * dSW * invThr2);
                        float wSE = 0.65 / (1.0 + dSE * dSE * invThr2);
                        float wSum = 1.0 + wN + wS + wW + wE + wNW + wNE + wSW + wSE;
                        vec3 deblocked = (rgb + cN * wN + cS * wS + cW * wW + cE * wE +
                            cNW * wNW + cNE * wNE + cSW * wSW + cSE * wSE) / wSum;
                        float flatMask = 1.0 - smoothstep(0.022, 0.140, flatSpan);
                        float flatArea = flatMask * flatMask;
                        rgb = mix(rgb, deblocked, clamp(autoDeblock * 0.82, 0.0, 0.86) * flatArea);
                        lC = calcLuma(rgb);
                    }

                    if (uDebandStrength > 0.01 && lC < 0.44) {
                        float bandMask = (1.0 - smoothstep(0.005, 0.032, flatSpan)) * (1.0 - smoothstep(0.06, 0.44, lC));
                        vec3 smoothGrad = (cN + cS + cW + cE) * 0.20 + (cNW + cNE + cSW + cSE) * 0.05;
                        rgb = mix(rgb, smoothGrad, clamp(uDebandStrength * 0.44, 0.0, 0.52) * bandMask);
                        lC = calcLuma(rgb);
                    }
                }

                // 0B. Pattern-Analyzed DLSS 4K Sub-Pixel Grid Reconstruction (Directional 3x3 Lanczos-EASU)
                if (use4kGrid) {
                    float tx = subOffset.x;
                    float ty = subOffset.y;
                    float wx0 = 0.5 * tx * (tx - 1.0);
                    float wx1 = 1.0 - tx * tx;
                    float wx2 = 0.5 * tx * (tx + 1.0);
                    float wy0 = 0.5 * ty * (ty - 1.0);
                    float wy1 = 1.0 - ty * ty;
                    float wy2 = 0.5 * ty * (ty + 1.0);

                    vec3 rowN = wx0 * cNW + wx1 * cN  + wx2 * cNE;
                    vec3 rowC = wx0 * cW  + wx1 * rgb + wx2 * cE;
                    vec3 rowS = wx0 * cSW + wx1 * cS  + wx2 * cSE;
                    vec3 reconstruct4kPattern = wy0 * rowN + wy1 * rowC + wy2 * rowS;

                    // Steerable directional edge projection reduces diagonal staircasing on the 3840x2160 grid
                    float gLenSq = gxBase * gxBase + gyBase * gyBase + 0.0002;
                    vec2 edgeDir = vec2(-gyBase, gxBase) / sqrt(gLenSq);
                    float dirDiag = clamp(abs(edgeDir.x * edgeDir.y) * 2.0, 0.0, 1.0);
                    vec3 diagSample = mix(0.5 * (cNW + cSE), 0.5 * (cNE + cSW), step(0.0, edgeDir.x * edgeDir.y));
                    vec3 dlssBlended = mix(reconstruct4kPattern, mix(reconstruct4kPattern, diagSample, 0.16), dirDiag * cleanSignalGuard);

                    vec3 minBox = min(rgb, min(min(cN, cS), min(cW, cE)));
                    vec3 maxBox = max(rgb, max(max(cN, cS), max(cW, cE)));
                    vec3 safeOver = vec3(0.055 * cleanSignalGuard * min(uDlssSharpness, 1.40));
                    rgb = clamp(dlssBlended, minBox - safeOver, maxBox + safeOver);
                    lC = calcLuma(rgb);
                }

                // 1. Clean Perceptual FSR Edge (diagonal staircasing AA + punchy RCAS, zero text/detail softness)
                if (uDlssSharpness > 0.01) {
                    float minCard = min(lC, min(min(lN, lS), min(lW, lE)));
                    float maxCard = max(lC, max(max(lN, lS), max(lW, lE)));
                    float minDiag = min(min(lNW, lNE), min(lSW, lSE));
                    float maxDiag = max(max(lNW, lNE), max(lSW, lSE));
                    float minL = 0.5 * (minCard + min(minCard, minDiag));
                    float maxL = 0.5 * (maxCard + max(maxCard, maxDiag));
                    float contrast = maxL - minL;
                    float signalGate = smoothstep(0.014, 0.072, contrast) * mix(0.62, 1.0, cleanSignalGuard);
                    float avgRing = (lN + lS + lW + lE) * 0.20 + (lNW + lNE + lSW + lSE) * 0.05;

                    if (uUpscaleTech >= 0.5) {
                        float gx = (lNE + 2.0 * lE + lSE) - (lNW + 2.0 * lW + lSW);
                        float gy = (lSW + 2.0 * lS + lSE) - (lNW + 2.0 * lN + lNE);
                        float lenSq = gx * gx + gy * gy + 0.0001;
                        float aH = (gy * gy) / lenSq;
                        float aV = (gx * gx) / lenSq;
                        float aNESW = 0.5 * ((gx + gy) * (gx + gy)) / lenSq;
                        float aNWSE = 0.5 * ((gx - gy) * (gx - gy)) / lenSq;
                        float wTotal = max(aH + aV + aNESW + aNWSE, 0.001);
                        vec3 edgeTangent = (
                            0.5 * (cW + cE) * aH +
                            0.5 * (cN + cS) * aV +
                            0.5 * (cNE + cSW) * aNESW +
                            0.5 * (cNW + cSE) * aNWSE
                        ) / wTotal;
                        float maxAxis = max(max(aH, aV), max(aNESW, aNWSE));
                        float minAxis = min(min(aH, aV), min(aNESW, aNWSE));
                        float anisotropy = clamp((maxAxis - minAxis) * 1.35, 0.0, 1.0);
                        float ultraBoost = step(1.5, uUpscaleTech);
                        float strongEdge = smoothstep(0.055, 0.18, contrast) * smoothstep(0.55, 0.90, anisotropy);
                        float edgeReconAmt = strongEdge * mix(0.04, 0.075, ultraBoost);
                        rgb = mix(rgb, edgeTangent, edgeReconAmt);
                        lC = calcLuma(rgb);

                        // Crisp proportional luma RCAS sharpening + micro-texture clarity
                        float rcasAmp = sqrt(clamp(min(minL, 1.0 - maxL) / max(maxL, 0.001), 0.0, 1.0));
                        float rcasW = -rcasAmp * mix(0.24, mix(0.40, 0.46, ultraBoost), clamp(uDlssSharpness * 0.72, 0.0, 1.0)) * signalGate;
                        float rcasL = (lC + rcasW * 4.0 * avgRing) / max(1.0 + 4.0 * rcasW, 0.10);
                        float microDetail = (lC - avgRing) * (mix(0.30, 0.46, ultraBoost) * min(uDlssSharpness, 1.45)) * signalGate;
                        float rcasMargin = mix(0.070, 0.118, ultraBoost) * min(uDlssSharpness, 1.40) * mix(0.68, 1.0, cleanSignalGuard);
                        float sharpL = clamp(rcasL + microDetail, minL - rcasMargin, maxL + rcasMargin);
                        float lumaRatio = clamp(sharpL / max(lC, 0.008), 0.72, 1.38);
                        rgb = mix(rgb, clamp(rgb * lumaRatio, 0.0, 1.0), smoothstep(0.012, 0.060, lC));
                        lC = calcLuma(rgb);
                    } else {
                        float casAmp = sqrt(clamp(min(minL, 1.0 - maxL) / max(maxL, 0.001), 0.0, 1.0));
                        float peakW = -casAmp * mix(0.24, 0.40, clamp(uDlssSharpness * 0.72, 0.0, 1.0)) * signalGate;
                        float casL = (lC + peakW * 4.0 * avgRing) / max(1.0 + 4.0 * peakW, 0.10);
                        float microDetail = (lC - avgRing) * (0.30 * min(uDlssSharpness, 1.45)) * signalGate;
                        float margin = 0.098 * min(uDlssSharpness, 1.40) * mix(0.68, 1.0, cleanSignalGuard);
                        float sharpL = clamp(casL + microDetail, minL - margin, maxL + margin);
                        float lumaRatio = clamp(sharpL / max(lC, 0.008), 0.72, 1.38);
                        rgb = mix(rgb, clamp(rgb * lumaRatio, 0.0, 1.0), smoothstep(0.012, 0.060, lC));
                        lC = calcLuma(rgb);
                    }
                }

                // 2. Vivid Midtone-Neutral HDR + Automatic Perceptual Saturation & Skin Protection
                if (uHdrContrast > 0.005) {
                    float localAvg = 0.25 * (lN + lS + lW + lE);
                    float dynHazard = smoothstep(0.74, 0.97, localAvg) * clamp(uDynamicHeadroom, 0.0, 1.0) * step(0.5, uDynamicToneMapping);

                    float shadowMask = smoothstep(0.02, 0.38, lC) * (1.0 - smoothstep(0.34, 0.80, lC));
                    float lifted = clamp(lC + uHdrShadowLift * shadowMask * 0.45, 0.0, 1.0);
                    float centered = lifted - 0.48;
                    float sCurve = clamp(0.48 + centered * (1.0 + uHdrContrast * 1.08 * (1.0 - 1.75 * centered * centered)), 0.0, 1.0);
                    float rawClarity = (lC - localAvg) * (0.28 + 0.34 * uHdrContrast);
                    float microClarity = clamp(rawClarity, -0.072, 0.072) * smoothstep(0.03, 0.14, lC);
                    float preToneGamma = clamp(sCurve + microClarity, 0.0, 1.0);

                    float expScale = clamp(1.08 + uColorBrightness * 1.28, 0.62, 1.44) * (1.0 - dynHazard * 0.10);
                    float effectiveProtect = clamp(uHighlightProtection * 0.72 + dynHazard * 0.18, 0.0, 1.0);
                    float mappedLin = applyToneMap(preToneGamma * preToneGamma * expScale, effectiveProtect, uToneMapMode);
                    float targetLuma = sqrt(max(mappedLin, 0.0));

                    vec3 darkSafeScaled = rgb * (targetLuma / max(lC + 0.014, 0.014));
                    vec3 cleanScaled = rgb * (targetLuma / max(lC, 0.001));
                    vec3 toned = mix(darkSafeScaled, cleanScaled, smoothstep(0.015, 0.08, lC));

                    float maxCh = max(toned.r, max(toned.g, toned.b));
                    float minCh = min(toned.r, min(toned.g, toned.b));
                    float sat = maxCh - minCh;
                    float isSkinHue = smoothstep(0.03, 0.18, toned.r - toned.g) * smoothstep(0.02, 0.16, toned.g - toned.b);
                    float skinShield = 1.0 - 0.46 * isSkinHue;
                    float shadowSatGuard = smoothstep(0.016, 0.075, targetLuma);
                    float highlightSatGuard = 1.0 - mix(0.06, 0.18, effectiveProtect) * smoothstep(0.90, 0.99, maxCh);
                    float vibScale = clamp(uColorSaturation, 0.50, 1.60) *
                        (1.0 + uHdrVibrance * (0.68 + 0.62 * (1.0 - sat)) * skinShield * shadowSatGuard * highlightSatGuard);
                    rgb = clamp(mix(vec3(calcLuma(toned)), toned, vibScale), 0.0, 1.0);
                } else if (abs(uColorSaturation - 1.0) > 0.01) {
                    rgb = clamp(mix(vec3(calcLuma(rgb)), rgb, clamp(uColorSaturation, 0.50, 1.60)), 0.0, 1.0);
                }

                // 3. Creamy Wide-Radius Cinema Micro-Halo Bloom (1/6 hardware-filtered glow + crisp core)
                if (uBloomIntensity > 0.005) {
                    vec3 bloomCol;
                    if (uHasMicroBloom > 0.5) {
                        vec3 wideHalo = texture2D(uTexBloom, uv).rgb;
                        vec3 innerHalo = (
                            softBloomExtract(cN, uBloomThreshold) +
                            softBloomExtract(cS, uBloomThreshold) +
                            softBloomExtract(cW, uBloomThreshold) +
                            softBloomExtract(cE, uBloomThreshold)
                        ) * 0.25;
                        bloomCol = wideHalo * 1.00 + innerHalo * 0.30 + softBloomExtract(rgb, uBloomThreshold) * 0.24;
                    } else {
                        vec2 wideR = uTexelSize * (uBloomRadius * 2.8);
                        vec3 w0 = softBloomExtract(texture2D(uTexSampler, clamp(uv + vec2(-wideR.x, -wideR.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                        vec3 w1 = softBloomExtract(texture2D(uTexSampler, clamp(uv + vec2( wideR.x, -wideR.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                        vec3 w2 = softBloomExtract(texture2D(uTexSampler, clamp(uv + vec2(-wideR.x,  wideR.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                        vec3 w3 = softBloomExtract(texture2D(uTexSampler, clamp(uv + vec2( wideR.x,  wideR.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                        bloomCol = softBloomExtract(rgb, uBloomThreshold) * 0.30 + (w0 + w1 + w2 + w3) * 0.25;
                    }

                    // Preserve rich neon/fire chromaticity and let luminous halos shine clearly without dimming out
                    float bloomL = calcLuma(bloomCol);
                    vec3 vividHalo = max(mix(vec3(bloomL), bloomCol, 1.18), vec3(0.0));
                    vec3 rawGlow = vividHalo * uBloomIntensity;
                    vec3 filmicGlow = rawGlow / (vec3(1.0) + rawGlow * 0.26);
                    rgb = clamp(rgb + filmicGlow * (vec3(1.0) - rgb * 0.20), 0.0, 1.0);
                }

                // 4. Optional Night Mode warm eye-comfort tint
                if (uNightWarmth > 0.01) {
                    vec3 warmTint = vec3(1.02, 0.96, 0.84);
                    rgb = clamp(mix(rgb, rgb * warmTint, uNightWarmth), 0.0, 1.0);
                }

                // 5. Ultra-fine Dark-Scene 10-bit Debanding + Triangular Ordered IGN Dither (zero visible pixel grain)
                if (uDebandStrength > 0.01) {
                    float outL = calcLuma(rgb);
                    float darkFocus = 1.0 - smoothstep(0.05, 0.42, outL);
                    float blackGuard = smoothstep(0.005, 0.025, outL);
                    float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
                    float tri = ign * 2.0 - 1.0;
                    float triNoise = sign(tri) * (1.0 - sqrt(max(1.0 - abs(tri), 0.0)));
                    float ditherAmp = (mix(0.18, 0.72, darkFocus) / 255.0) * clamp(uDebandStrength, 0.0, 1.25) * blackGuard;
                    rgb = clamp(rgb + vec3(triNoise * ditherAmp), 0.0, 1.0);
                }

                gl_FragColor = vec4(rgb, baseSample.a);
            }
        """.trimIndent()
    }
}
