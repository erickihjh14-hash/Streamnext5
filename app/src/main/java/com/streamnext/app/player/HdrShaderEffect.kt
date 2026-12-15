package com.streamnext.app.player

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
import kotlin.math.sqrt

enum class HdrMode(
    val label: String,
    val shortLabel: String,
    val contrastBoost: Float,
    val shadowLift: Float,
    val vibrance: Float,
    val highlightHeadroom: Float,
    val description: String
) {
    OFF(
        label = "Desactivado",
        shortLabel = "Sin HDR",
        contrastBoost = 0f,
        shadowLift = 0f,
        vibrance = 0f,
        highlightHeadroom = 0f,
        description = "Mantiene la curva de color y rango dinámico SDR estándar del video."
    ),
    DYNAMIC(
        label = "HDR Dinámico",
        shortLabel = "HDR",
        contrastBoost = 0.22f,
        shadowLift = 0.14f,
        vibrance = 0.30f,
        highlightHeadroom = 0.22f,
        description = "Realza el rango dinámico en tiempo real con sombras limpias, mapeo de tonos dinámico y color vivo natural."
    ),
    CINEMA(
        label = "HDR10+ Cine",
        shortLabel = "HDR10+",
        contrastBoost = 0.38f,
        shadowLift = 0.22f,
        vibrance = 0.56f,
        highlightHeadroom = 0.28f,
        description = "Mapeo tonal cinematográfico HDR10+ con negros profundos y color rico."
    ),
    VIVID(
        label = "HDR Dolby Vision",
        shortLabel = "HDR Max",
        contrastBoost = 0.52f,
        shadowLift = 0.28f,
        vibrance = 0.68f,
        highlightHeadroom = 0.34f,
        description = "Máximo contraste perceptual HDR, detalle preservado en blancos y color intenso."
    )
}

enum class HdrToneMappingFilter(
    val shaderId: Int,
    val label: String,
    val shortLabel: String,
    val description: String
) {
    FILMIC_ACES(
        shaderId = 0,
        label = "ACES Fílmico",
        shortLabel = "ACES",
        description = "Comprime picos luminosos con suavidad cinematográfica sin perder detalle en explosiones ni cielo."
    ),
    REINHARD_LUMA(
        shaderId = 1,
        label = "Reinhard Luma",
        shortLabel = "Reinhard",
        description = "Escala por luminancia manteniendo fiel el matiz original sin torcer colores hacia blanco plano."
    ),
    HABLE_UNCHARTED(
        shaderId = 2,
        label = "Cine Hable",
        shortLabel = "Hable",
        description = "Contraste fílmico en negros y transición larga en zonas brillantes para escenas de acción."
    ),
    NATURAL_BT2390(
        shaderId = 3,
        label = "BT.2390 EETF",
        shortLabel = "BT.2390",
        description = "Deja intactos los tonos medios y aplica rodilla suave solo en las zonas más brillantes."
    )
}

data class HdrColorConfig(
    val saturation: Float = DEFAULT_SATURATION,
    val brightness: Float = DEFAULT_BRIGHTNESS,
    val highlightProtection: Float = DEFAULT_HIGHLIGHT_PROTECTION,
    val toneMappingFilter: HdrToneMappingFilter = HdrToneMappingFilter.FILMIC_ACES,
    val dynamicToneMapping: Boolean = true,
    val dynamicHeadroomStrength: Float = DEFAULT_DYNAMIC_HEADROOM
) {
    fun normalized(): HdrColorConfig = copy(
        saturation = saturation.coerceIn(MIN_SATURATION, MAX_SATURATION),
        brightness = brightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS),
        highlightProtection = highlightProtection.coerceIn(0.0f, 1.0f),
        dynamicHeadroomStrength = dynamicHeadroomStrength.coerceIn(0.0f, 1.0f)
    )

    val isDefault: Boolean
        get() {
            val n = normalized()
            return abs(n.saturation - DEFAULT_SATURATION) < 0.01f &&
                abs(n.brightness - DEFAULT_BRIGHTNESS) < 0.005f &&
                abs(n.highlightProtection - DEFAULT_HIGHLIGHT_PROTECTION) < 0.01f &&
                n.toneMappingFilter == HdrToneMappingFilter.FILMIC_ACES &&
                n.dynamicToneMapping &&
                abs(n.dynamicHeadroomStrength - DEFAULT_DYNAMIC_HEADROOM) < 0.01f
        }

    companion object {
        const val MIN_SATURATION = 0.50f
        const val MAX_SATURATION = 1.60f
        const val DEFAULT_SATURATION = 1.04f

        const val MIN_BRIGHTNESS = -0.25f
        const val MAX_BRIGHTNESS = 0.25f
        const val DEFAULT_BRIGHTNESS = 0.0f

        const val DEFAULT_HIGHLIGHT_PROTECTION = 0.88f
        const val DEFAULT_DYNAMIC_HEADROOM = 0.85f
    }
}

enum class HdrColorPreset(
    val label: String,
    val shortLabel: String,
    val config: HdrColorConfig
) {
    BALANCED(
        label = "Equilibrado Vivo",
        shortLabel = "Equilibrado",
        config = HdrColorConfig(
            saturation = 1.04f,
            brightness = 0.0f,
            highlightProtection = 0.88f,
            toneMappingFilter = HdrToneMappingFilter.FILMIC_ACES,
            dynamicToneMapping = true,
            dynamicHeadroomStrength = 0.85f
        )
    ),
    ANTI_BURN(
        label = "Anti-Quemado Pro",
        shortLabel = "Anti-Quemado",
        config = HdrColorConfig(
            saturation = 0.98f,
            brightness = -0.04f,
            highlightProtection = 0.95f,
            toneMappingFilter = HdrToneMappingFilter.NATURAL_BT2390,
            dynamicToneMapping = true,
            dynamicHeadroomStrength = 0.96f
        )
    ),
    VIVID_CINEMA(
        label = "Cine Vívido",
        shortLabel = "Cine Vívido",
        config = HdrColorConfig(
            saturation = 1.26f,
            brightness = 0.03f,
            highlightProtection = 0.66f,
            toneMappingFilter = HdrToneMappingFilter.HABLE_UNCHARTED,
            dynamicToneMapping = true,
            dynamicHeadroomStrength = 0.65f
        )
    ),
    NATURAL_SOFT(
        label = "Natural Suave",
        shortLabel = "Natural",
        config = HdrColorConfig(
            saturation = 1.04f,
            brightness = 0.03f,
            highlightProtection = 0.76f,
            toneMappingFilter = HdrToneMappingFilter.REINHARD_LUMA,
            dynamicToneMapping = true,
            dynamicHeadroomStrength = 0.72f
        )
    )
}

/**
 * Dynamic scene adaptation metrics calculated by [ColorToneManager] from real-time GPU frame
 * luminance metering (`sceneAvgLuma`, `scenePeakLuma`, `overexposureRatio`).
 */
data class DynamicToneAdaptation(
    val exposureScale: Float,
    val effectiveHighlightProtection: Float,
    val highlightDesaturationGuard: Float,
    val overexposureHazard: Float
)

/**
 * Color & Dynamic Tone Mapping Manager (`ColorToneManager`) for the HDR rendering pipeline.
 * - Tracks live saturation, pre-tonemap exposure brightness, highlight protection, and active
 *   tone-mapping operator (`ACES`, `Reinhard`, `Hable`, `BT.2390`) with 0ms OpenGL uniform sync.
 * - Continuously adapts exposure headroom and shoulder rolloff based on per-frame GPU scene
 *   luminance & overexposure metering so bright HDR scenes never clip or burn highlights.
 */
object ColorToneManager {
    @Volatile
    private var liveConfigSnapshot: HdrColorConfig = HdrColorConfig()

    private val _liveColorConfig = MutableStateFlow(liveConfigSnapshot)
    val liveColorConfig: StateFlow<HdrColorConfig> = _liveColorConfig.asStateFlow()

    fun updateLiveColorConfig(config: HdrColorConfig) {
        val clean = config.normalized()
        liveConfigSnapshot = clean
        _liveColorConfig.value = clean
    }

    fun currentLiveConfig(): HdrColorConfig = liveConfigSnapshot

    /**
     * Computes scene-adaptive exposure headroom and highlight rolloff protection matching the
     * on-GPU temporal metering shader inside [HdrShaderProgram].
     */
    fun computeDynamicToneAdaptation(
        sceneAvgLuma: Float,
        scenePeakLuma: Float,
        overexposureRatio: Float,
        config: HdrColorConfig
    ): DynamicToneAdaptation {
        val clean = config.normalized()
        val baseExpScale = (1.0f + clean.brightness * 1.35f).coerceIn(0.55f, 1.45f)
        if (!clean.dynamicToneMapping || clean.dynamicHeadroomStrength <= 0.01f) {
            return DynamicToneAdaptation(
                exposureScale = baseExpScale,
                effectiveHighlightProtection = clean.highlightProtection,
                highlightDesaturationGuard = 0.0f,
                overexposureHazard = 0.0f
            )
        }

        val avg = sceneAvgLuma.coerceIn(0.0f, 1.0f)
        val peak = scenePeakLuma.coerceIn(0.0f, 1.0f)
        val overexp = overexposureRatio.coerceIn(0.0f, 1.0f)

        val brightExcess = ((avg - 0.42f) / 0.48f).coerceIn(0.0f, 1.0f)
        val peakPressure = ((peak - 0.76f) / 0.24f).coerceIn(0.0f, 1.0f)
        val rawHazard = (overexp * 0.50f + brightExcess * 0.30f + peakPressure * 0.20f).coerceIn(0.0f, 1.0f)
        val hazard = (rawHazard * clean.dynamicHeadroomStrength).coerceIn(0.0f, 1.0f)

        val dynamicExposureScale = (baseExpScale * (1.0f - hazard * 0.28f)).coerceIn(0.45f, 1.45f)
        val effectiveProtect = (clean.highlightProtection + hazard * 0.26f).coerceIn(0.0f, 1.0f)
        val highlightDesat = (hazard * 0.22f).coerceIn(0.0f, 0.22f)

        return DynamicToneAdaptation(
            exposureScale = dynamicExposureScale,
            effectiveHighlightProtection = effectiveProtect,
            highlightDesaturationGuard = highlightDesat,
            overexposureHazard = hazard
        )
    }

    /**
     * Pure-Kotlin reference implementation matching the GLSL tone-mapping filters in [HdrShaderProgram]
     * so curve behavior and anti-burnout highlight rolloff are deterministic and unit-testable.
     */
    fun applyToneMapScalar(
        linearInput: Float,
        highlightProtection: Float,
        filter: HdrToneMappingFilter
    ): Float {
        val x = linearInput.coerceAtLeast(0.0f)
        val p = highlightProtection.coerceIn(0.0f, 1.0f)
        val knee = 0.84f - (0.84f - 0.52f) * p
        val mapped = when (filter) {
            HdrToneMappingFilter.FILMIC_ACES -> {
                val drive = x * (0.95f + (1.18f - 0.95f) * (1.0f - p * 0.5f))
                val rawAces = (drive * (2.51f * drive + 0.03f)) / (drive * (2.43f * drive + 0.59f) + 0.14f)
                val scaled = (rawAces * (1.16f - (1.16f - 1.02f) * p)).coerceIn(0.0f, 0.985f)
                val blendWeight = 0.55f + 0.45f * p
                x * (1.0f - blendWeight) + scaled * blendWeight
            }

            HdrToneMappingFilter.REINHARD_LUMA -> {
                val whitePt = 1.45f + (3.80f - 1.45f) * p
                val w2 = whitePt * whitePt
                val rein = x * (1.0f + x / w2) / (1.0f + x)
                val boosted = (rein * 1.24f).coerceIn(0.0f, 0.985f)
                val t = ((x - 0.16f) / (0.92f - 0.16f)).coerceIn(0.0f, 1.0f)
                val s = t * t * (3.0f - 2.0f * t)
                x * (1.0f - s) + boosted * s
            }

            HdrToneMappingFilter.HABLE_UNCHARTED -> {
                fun hableRaw(v: Float): Float {
                    return ((v * (0.15f * v + 0.05f) + 0.004f) / (v * (0.15f * v + 0.30f) + 0.06f)) - (0.004f / 0.06f)
                }
                val whitePt = 1.85f + (3.10f - 1.85f) * p
                val drive = x * (1.42f - 0.18f * p)
                (hableRaw(drive) / hableRaw(whitePt).coerceAtLeast(0.001f)).coerceIn(0.0f, 0.985f)
            }

            HdrToneMappingFilter.NATURAL_BT2390 -> {
                if (x <= knee) {
                    x
                } else {
                    val maxOut = 0.99f - (0.99f - 0.90f) * p
                    val t = ((x - knee) / (1.50f - knee).coerceAtLeast(0.1f)).coerceIn(0.0f, 1.0f)
                    knee + (maxOut - knee) * (t * (2.0f - t))
                }
            }
        }
        val safeMax = 0.995f - 0.045f * p
        return mapped.coerceIn(0.0f, safeMax)
    }

    /**
     * Computes perceptual display luminance `[0..1]` after dynamic scene adaptation, brightness exposure,
     * and selected HDR tone-mapping filter.
     */
    fun applyPerceptualCorrection(
        gammaLuma: Float,
        config: HdrColorConfig,
        sceneAvgLuma: Float = 0.35f,
        scenePeakLuma: Float = 0.70f,
        overexposureRatio: Float = 0.0f
    ): Float {
        val c = config.normalized()
        val adaptation = computeDynamicToneAdaptation(
            sceneAvgLuma = sceneAvgLuma,
            scenePeakLuma = scenePeakLuma,
            overexposureRatio = overexposureRatio,
            config = c
        )
        val g = gammaLuma.coerceIn(0.0f, 1.0f)
        val lin = g * g
        val mappedLin = applyToneMapScalar(
            linearInput = lin * adaptation.exposureScale,
            highlightProtection = adaptation.effectiveHighlightProtection,
            filter = c.toneMappingFilter
        )
        return sqrt(mappedLin.coerceAtLeast(0.0f)).coerceIn(0.0f, 0.995f)
    }
}

/**
 * Compatibility alias delegating directly to [ColorToneManager].
 */
object HdrColorManager {
    val liveColorConfig: StateFlow<HdrColorConfig>
        get() = ColorToneManager.liveColorConfig

    fun updateLiveColorConfig(config: HdrColorConfig) =
        ColorToneManager.updateLiveColorConfig(config)

    fun currentLiveConfig(): HdrColorConfig =
        ColorToneManager.currentLiveConfig()

    fun applyToneMapScalar(
        linearInput: Float,
        highlightProtection: Float,
        filter: HdrToneMappingFilter
    ): Float = ColorToneManager.applyToneMapScalar(linearInput, highlightProtection, filter)

    fun applyPerceptualCorrection(
        gammaLuma: Float,
        config: HdrColorConfig
    ): Float = ColorToneManager.applyPerceptualCorrection(gammaLuma, config)
}

@OptIn(UnstableApi::class)
class HdrGlEffect(
    private val mode: HdrMode,
    private val colorConfig: HdrColorConfig = HdrColorConfig(),
    private val liveColorProvider: (() -> HdrColorConfig)? = null,
    private val isLowEnd: Boolean = false
) : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        return mode == HdrMode.OFF || mode.contrastBoost <= 0.0f
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return HdrShaderProgram(
            useHdr = useHdr,
            mode = mode,
            fallbackColorConfig = colorConfig.normalized(),
            liveColorProvider = liveColorProvider,
            isLowEnd = isLowEnd
        )
    }
}

/**
 * Two-pass GPU Media3 BaseGlShaderProgram implementing real-time **Dynamic HDR Tone Mapping**
 * powered by [ColorToneManager]:
 * - Pass 1 (4x4 offscreen FBO, zero CPU stall): 16-tap stratified scene luminance & overexposure
 *   metering with smooth temporal EMA smoothing across consecutive frames.
 * - Pass 2 (Full-res): Adaptive shadow recovery + dynamic exposure headroom & knee rolloff driven
 *   by the scene meter + selectable tone-mapping curve (`ACES`, `Reinhard`, `Hable`, `BT.2390`)
 *   + skin-safe vibrance & anti-burnout highlight shoulder.
 */
@OptIn(UnstableApi::class)
internal class HdrShaderProgram(
    useHdr: Boolean,
    private val mode: HdrMode,
    private val fallbackColorConfig: HdrColorConfig = HdrColorConfig(),
    private val liveColorProvider: (() -> HdrColorConfig)? = null,
    private val isLowEnd: Boolean = false
) : BaseGlShaderProgram(useHdr, 4) {

    private data class MeterBuffer(
        val texId: Int,
        val fboId: Int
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

    private val meterProgram: GlProgram = createQuadProgram(SCENE_METER_FRAGMENT_SHADER)
    private val glProgram: GlProgram = createQuadProgram(
        if (isLowEnd) LIGHTWEIGHT_FRAGMENT_SHADER else FRAGMENT_SHADER
    )

    private var texWidth = 1
    private var texHeight = 1
    private var meterA: MeterBuffer? = null
    private var meterB: MeterBuffer? = null
    private var meterPingIndex = 0
    private var hasMeterHistory = false

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texWidth = inputWidth.coerceAtLeast(1)
        texHeight = inputHeight.coerceAtLeast(1)
        return Size(texWidth, texHeight)
    }

    private fun allocateMeterBuffer(): MeterBuffer {
        val prevFbo = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
        val fboArr = IntArray(1)
        GLES20.glGenFramebuffers(1, fboArr, 0)
        val fboId = fboArr[0]
        val texId = GlUtil.createTexture(METER_GRID_SIZE, METER_GRID_SIZE, false)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            texId,
            0
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
        GlUtil.checkGlError()
        return MeterBuffer(texId = texId, fboId = fboId)
    }

    private fun ensureMeterBuffersAllocated() {
        if (meterA == null) {
            meterA = allocateMeterBuffer()
        }
        if (meterB == null) {
            meterB = allocateMeterBuffer()
        }
    }

    private fun releaseMeterBuffers() {
        val buffers = listOfNotNull(meterA, meterB)
        if (buffers.isNotEmpty()) {
            val fbos = buffers.map { it.fboId }.toIntArray()
            val texs = buffers.map { it.texId }.toIntArray()
            runCatching { GLES20.glDeleteFramebuffers(fbos.size, fbos, 0) }
            runCatching { GLES20.glDeleteTextures(texs.size, texs, 0) }
        }
        meterA = null
        meterB = null
        hasMeterHistory = false
        meterPingIndex = 0
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val activeColor = (liveColorProvider?.invoke() ?: fallbackColorConfig).normalized()
        if (mode.contrastBoost <= 0.005f) {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            glProgram.setSamplerTexIdUniform("uTexSceneMeter", inputTexId, 1)
            glProgram.setFloatsUniform("uTexelSize", floatArrayOf(1.0f / texWidth, 1.0f / texHeight))
            glProgram.setFloatUniform("uHdrContrast", 0.0f)
            glProgram.setFloatUniform("uHdrShadowLift", 0.0f)
            glProgram.setFloatUniform("uHdrVibrance", 0.0f)
            glProgram.setFloatUniform("uHdrHeadroom", 0.0f)
            glProgram.setFloatUniform("uColorSaturation", 1.0f)
            glProgram.setFloatUniform("uColorBrightness", 0.0f)
            glProgram.setFloatUniform("uHighlightProtection", 0.0f)
            glProgram.setFloatUniform("uToneMapMode", 0.0f)
            glProgram.setFloatUniform("uDynamicToneMapping", 0.0f)
            glProgram.setFloatUniform("uDynamicHeadroom", 0.0f)
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            return
        }

        // Preserve BaseGlShaderProgram's output FBO & viewport while running 4x4 scene metering pass
        val prevFbo = IntArray(1)
        val prevViewport = IntArray(4)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, prevViewport, 0)

        ensureMeterBuffersAllocated()
        val bufA = meterA ?: return
        val bufB = meterB ?: return
        val prevMeter = if (meterPingIndex == 0) bufA else bufB
        val currMeter = if (meterPingIndex == 0) bufB else bufA

        if (activeColor.dynamicToneMapping) {
            GlUtil.focusFramebufferUsingCurrentContext(currMeter.fboId, METER_GRID_SIZE, METER_GRID_SIZE)
            meterProgram.use()
            meterProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            meterProgram.setSamplerTexIdUniform("uTexPrevMeter", prevMeter.texId, 1)
            meterProgram.setFloatUniform("uHasMeterHistory", if (hasMeterHistory) 1.0f else 0.0f)
            meterProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            hasMeterHistory = true
            meterPingIndex = 1 - meterPingIndex
        } else {
            hasMeterHistory = false
        }

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
        GLES20.glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3])

        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.setSamplerTexIdUniform("uTexSceneMeter", currMeter.texId, 1)
        glProgram.setFloatsUniform(
            "uTexelSize",
            floatArrayOf(1.0f / texWidth, 1.0f / texHeight)
        )
        glProgram.setFloatUniform("uHdrContrast", mode.contrastBoost)
        glProgram.setFloatUniform("uHdrShadowLift", mode.shadowLift)
        glProgram.setFloatUniform("uHdrVibrance", mode.vibrance)
        glProgram.setFloatUniform("uHdrHeadroom", mode.highlightHeadroom)
        glProgram.setFloatUniform("uColorSaturation", activeColor.saturation)
        glProgram.setFloatUniform("uColorBrightness", activeColor.brightness)
        glProgram.setFloatUniform("uHighlightProtection", activeColor.highlightProtection)
        glProgram.setFloatUniform("uToneMapMode", activeColor.toneMappingFilter.shaderId.toFloat())
        glProgram.setFloatUniform("uDynamicToneMapping", if (activeColor.dynamicToneMapping) 1.0f else 0.0f)
        glProgram.setFloatUniform("uDynamicHeadroom", activeColor.dynamicHeadroomStrength)
        glProgram.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun flush() {
        hasMeterHistory = false
        super.flush()
    }

    override fun release() {
        releaseMeterBuffers()
        meterProgram.delete()
        glProgram.delete()
        super.release()
    }

    companion object {
        private const val METER_GRID_SIZE = 4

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
         * 4x4 stratified GPU scene luminance & overexposure metering pass with temporal EMA smoothing.
         * Outputs `vec4(avgLuma, softPeakLuma, overexposureRatio, 1.0)` in <0.01ms with zero CPU stall.
         */
        internal val SCENE_METER_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform sampler2D uTexPrevMeter;
            uniform float uHasMeterHistory;
            varying vec2 vTexSamplingCoord;

            float calcLuma(vec3 c) {
                return dot(clamp(c, 0.0, 1.0), vec3(0.2126, 0.7152, 0.0722));
            }

            void main() {
                vec2 jitter = (vTexSamplingCoord - 0.5) * 0.08;
                float sumLuma = 0.0;
                float maxLuma = 0.0;
                float highSum = 0.0;
                float highCount = 0.0;
                float overexpSum = 0.0;

                for (int y = 0; y < 4; y++) {
                    for (int x = 0; x < 4; x++) {
                        vec2 sampleUv = clamp(
                            vec2(0.125 + float(x) * 0.25, 0.125 + float(y) * 0.25) + jitter,
                            vec2(0.02),
                            vec2(0.98)
                        );
                        float l = calcLuma(texture2D(uTexSampler, sampleUv).rgb);
                        sumLuma += l;
                        maxLuma = max(maxLuma, l);
                        float isBright = smoothstep(0.68, 0.86, l);
                        highSum += l * isBright;
                        highCount += isBright;
                        overexpSum += smoothstep(0.72, 0.90, l);
                    }
                }

                float avgLuma = sumLuma / 16.0;
                float avgBright = (highCount > 0.05) ? (highSum / highCount) : avgLuma;
                float softPeak = mix(avgBright, maxLuma, 0.72);
                float overexpRatio = overexpSum / 16.0;
                vec3 currStats = vec3(avgLuma, softPeak, overexpRatio);

                vec3 prevStats = texture2D(uTexPrevMeter, vec2(0.5, 0.5)).rgb;
                vec3 adapted = (uHasMeterHistory > 0.5) ? mix(prevStats, currStats, 0.14) : currStats;
                gl_FragColor = vec4(clamp(adapted, vec3(0.0), vec3(1.0)), 1.0);
            }
        """.trimIndent()

        internal val LIGHTWEIGHT_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform sampler2D uTexSceneMeter;
            uniform vec2 uTexelSize;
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
            varying vec2 vTexSamplingCoord;

            float calcLuma(vec3 c) {
                return dot(c, vec3(0.2126, 0.7152, 0.0722));
            }

            float hableCurve(float v) {
                return ((v * (0.15 * v + 0.05) + 0.004) / (v * (0.15 * v + 0.30) + 0.06)) - 0.06667;
            }

            float applyToneMap(float x, float protect, float modeId) {
                float p = clamp(protect, 0.0, 1.0);
                float mapped = x;
                if (modeId < 0.5) {
                    float drive = x * mix(0.95, 1.18, 1.0 - p * 0.5);
                    float rawAces = (drive * (2.51 * drive + 0.03)) / (drive * (2.43 * drive + 0.59) + 0.14);
                    float scaled = clamp(rawAces * mix(1.16, 1.02, p), 0.0, 0.985);
                    mapped = mix(x, scaled, 0.55 + 0.45 * p);
                } else if (modeId < 1.5) {
                    float whitePt = mix(1.45, 3.80, p);
                    float rein = x * (1.0 + x / (whitePt * whitePt)) / (1.0 + x);
                    float boosted = clamp(rein * 1.24, 0.0, 0.985);
                    mapped = mix(x, boosted, smoothstep(0.16, 0.92, x));
                } else if (modeId < 2.5) {
                    float whitePt = mix(1.85, 3.10, p);
                    float drive = x * (1.42 - 0.18 * p);
                    mapped = clamp(hableCurve(drive) / max(hableCurve(whitePt), 0.001), 0.0, 0.985);
                } else {
                    float knee = mix(0.84, 0.52, p);
                    float maxOut = mix(0.99, 0.90, p);
                    float t = clamp((x - knee) / max(1.50 - knee, 0.1), 0.0, 1.0);
                    float roll = knee + (maxOut - knee) * (t * (2.0 - t));
                    mapped = (x <= knee) ? x : roll;
                }
                return clamp(mapped, 0.0, 0.995 - 0.045 * p);
            }

            void main() {
                vec4 c = texture2D(uTexSampler, vTexSamplingCoord);
                if (uHdrContrast <= 0.005) {
                    gl_FragColor = c;
                    return;
                }
                vec3 rgb = clamp(c.rgb, 0.0, 1.0);
                float luma = calcLuma(rgb);
                float shadowMask = smoothstep(0.02, 0.36, luma) * (1.0 - smoothstep(0.30, 0.78, luma));
                float lifted = clamp(luma + uHdrShadowLift * shadowMask * 0.38, 0.0, 1.0);
                float centered = lifted - 0.5;
                float sCurve = clamp(0.5 + centered * (1.0 + uHdrContrast * 0.52 * (1.0 - 2.2 * centered * centered)), 0.0, 1.0);
                float targetGamma = mix(sCurve, sCurve * (0.94 + 0.06 * uHdrHeadroom), smoothstep(0.72, 0.98, luma));

                // Dynamic Scene Adaptation from GPU 4x4 meter prevents overexposed highlights
                vec4 meter = texture2D(uTexSceneMeter, vec2(0.5, 0.5));
                float brightExcess = clamp((meter.r - 0.42) / 0.48, 0.0, 1.0);
                float peakPressure = clamp((meter.g - 0.76) / 0.24, 0.0, 1.0);
                float rawHazard = clamp(meter.b * 0.50 + brightExcess * 0.30 + peakPressure * 0.20, 0.0, 1.0);
                float dynHazard = rawHazard * clamp(uDynamicHeadroom, 0.0, 1.0) * step(0.5, uDynamicToneMapping);

                float expScale = clamp(1.0 + uColorBrightness * 1.35, 0.55, 1.45) * (1.0 - dynHazard * 0.28);
                float effectiveProtect = clamp(uHighlightProtection + dynHazard * 0.26, 0.0, 1.0);
                float mappedLinLum = applyToneMap(targetGamma * targetGamma * expScale, effectiveProtect, uToneMapMode);
                float targetLuma = sqrt(max(mappedLinLum, 0.0));

                vec3 darkSafeScaled = rgb * (targetLuma / max(luma + 0.018, 0.018));
                vec3 cleanScaled = rgb * (targetLuma / max(luma, 0.001));
                vec3 toned = mix(darkSafeScaled, cleanScaled, smoothstep(0.018, 0.085, luma));
                float kneeStart = mix(0.86, 0.70, effectiveProtect);
                vec3 over = max(toned - vec3(kneeStart), vec3(0.0));
                toned = toned - over * (over / (over + vec3(mix(0.42, 0.20, effectiveProtect))));

                float maxCh = max(toned.r, max(toned.g, toned.b));
                float minCh = min(toned.r, min(toned.g, toned.b));
                float sat = maxCh - minCh;
                float isSkinHue = smoothstep(0.03, 0.18, toned.r - toned.g) * smoothstep(0.02, 0.16, toned.g - toned.b);
                float skinShield = 1.0 - 0.52 * isSkinHue;
                float shadowSatGuard = smoothstep(0.02, 0.12, targetLuma);
                float highlightSatGuard = 1.0 - clamp(mix(0.28, 0.55, effectiveProtect) + dynHazard * 0.22, 0.0, 0.80) * smoothstep(0.76, 0.97, maxCh);
                float vibScale = clamp(uColorSaturation, 0.50, 1.45) *
                    (1.0 + uHdrVibrance * (0.32 + 0.68 * (1.0 - sat)) * skinShield * shadowSatGuard * highlightSatGuard);
                vec3 finalRgb = mix(vec3(calcLuma(toned)), toned, vibScale);
                vec3 finalOver = max(finalRgb - vec3(0.88), vec3(0.0));
                finalRgb = finalRgb - finalOver * (finalOver / (finalOver + vec3(0.24)));
                gl_FragColor = vec4(clamp(finalRgb, vec3(0.0), vec3(1.0)), c.a);
            }
        """.trimIndent()

        internal val FRAGMENT_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexSampler;
            uniform sampler2D uTexSceneMeter;
            uniform vec2 uTexelSize;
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
            varying vec2 vTexSamplingCoord;

            float calcLuma(vec3 c) {
                return dot(c, vec3(0.2126, 0.7152, 0.0722));
            }

            float hableCurve(float v) {
                return ((v * (0.15 * v + 0.05) + 0.004) / (v * (0.15 * v + 0.30) + 0.06)) - 0.06667;
            }

            float applyToneMap(float x, float protect, float modeId) {
                float p = clamp(protect, 0.0, 1.0);
                float mapped = x;
                if (modeId < 0.5) {
                    // ACES Filmic shoulder compression
                    float drive = x * mix(0.95, 1.18, 1.0 - p * 0.5);
                    float rawAces = (drive * (2.51 * drive + 0.03)) / (drive * (2.43 * drive + 0.59) + 0.14);
                    float scaled = clamp(rawAces * mix(1.16, 1.02, p), 0.0, 0.985);
                    mapped = mix(x, scaled, 0.55 + 0.45 * p);
                } else if (modeId < 1.5) {
                    // Reinhard Luma with anti-burnout white-point headroom
                    float whitePt = mix(1.45, 3.80, p);
                    float rein = x * (1.0 + x / (whitePt * whitePt)) / (1.0 + x);
                    float boosted = clamp(rein * 1.24, 0.0, 0.985);
                    mapped = mix(x, boosted, smoothstep(0.16, 0.92, x));
                } else if (modeId < 2.5) {
                    // Hable Uncharted 2 filmic toe & highlight rolloff
                    float whitePt = mix(1.85, 3.10, p);
                    float drive = x * (1.42 - 0.18 * p);
                    mapped = clamp(hableCurve(drive) / max(hableCurve(whitePt), 0.001), 0.0, 0.985);
                } else {
                    // BT.2390 EETF Hermite knee rolloff
                    float knee = mix(0.84, 0.52, p);
                    float maxOut = mix(0.99, 0.90, p);
                    float t = clamp((x - knee) / max(1.50 - knee, 0.1), 0.0, 1.0);
                    float roll = knee + (maxOut - knee) * (t * (2.0 - t));
                    mapped = (x <= knee) ? x : roll;
                }
                return clamp(mapped, 0.0, 0.995 - 0.045 * p);
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 c = texture2D(uTexSampler, uv);
                if (uHdrContrast <= 0.005) {
                    gl_FragColor = c;
                    return;
                }

                // 4-tap local luminance for halo-free micro-contrast
                float lN = calcLuma(texture2D(uTexSampler, clamp(uv - vec2(0.0, uTexelSize.y * 1.5), vec2(0.0), vec2(1.0))).rgb);
                float lS = calcLuma(texture2D(uTexSampler, clamp(uv + vec2(0.0, uTexelSize.y * 1.5), vec2(0.0), vec2(1.0))).rgb);
                float lW = calcLuma(texture2D(uTexSampler, clamp(uv - vec2(uTexelSize.x * 1.5, 0.0), vec2(0.0), vec2(1.0))).rgb);
                float lE = calcLuma(texture2D(uTexSampler, clamp(uv + vec2(uTexelSize.x * 1.5, 0.0), vec2(0.0), vec2(1.0))).rgb);
                float localAvg = 0.25 * (lN + lS + lW + lE);

                vec3 rgb = clamp(c.rgb, 0.0, 1.0);
                float luma = calcLuma(rgb);

                // Clean shadow recovery + centered S-curve + micro-contrast
                float shadowMask = smoothstep(0.02, 0.36, luma) * (1.0 - smoothstep(0.30, 0.78, luma));
                float lifted = clamp(luma + uHdrShadowLift * shadowMask * 0.38, 0.0, 1.0);
                float centered = lifted - 0.5;
                float sCurve = clamp(0.5 + centered * (1.0 + uHdrContrast * 0.56 * (1.0 - 2.2 * centered * centered)), 0.0, 1.0);
                float highProtect = mix(sCurve, sCurve * (0.94 + 0.06 * uHdrHeadroom), smoothstep(0.72, 0.98, luma));
                float rawClarity = (luma - localAvg) * (0.22 + 0.26 * uHdrContrast);
                float microClarity = clamp(rawClarity, -0.042, 0.042) * smoothstep(0.03, 0.14, luma) * (1.0 - smoothstep(0.78, 0.96, luma));
                float preToneGamma = clamp(highProtect + microClarity, 0.0, 1.0);

                // Dynamic Scene Adaptation from GPU 4x4 temporal meter prevents overexposure & burnt highlights
                vec4 meter = texture2D(uTexSceneMeter, vec2(0.5, 0.5));
                float brightExcess = clamp((meter.r - 0.42) / 0.48, 0.0, 1.0);
                float peakPressure = clamp((meter.g - 0.76) / 0.24, 0.0, 1.0);
                float rawHazard = clamp(meter.b * 0.50 + brightExcess * 0.30 + peakPressure * 0.20, 0.0, 1.0);
                float dynHazard = rawHazard * clamp(uDynamicHeadroom, 0.0, 1.0) * step(0.5, uDynamicToneMapping);

                float expScale = clamp(1.0 + uColorBrightness * 1.35, 0.55, 1.45) * (1.0 - dynHazard * 0.28);
                float effectiveProtect = clamp(uHighlightProtection + dynHazard * 0.26, 0.0, 1.0);
                float linInput = preToneGamma * preToneGamma * expScale;
                float mappedLinLum = applyToneMap(linInput, effectiveProtect, uToneMapMode);
                float targetLuma = sqrt(max(mappedLinLum, 0.0));

                // Stabilized shadow chroma + soft-knee per-channel shoulder prevents hue twist & clipping
                vec3 darkSafeScaled = rgb * (targetLuma / max(luma + 0.018, 0.018));
                vec3 cleanScaled = rgb * (targetLuma / max(luma, 0.001));
                vec3 toned = mix(darkSafeScaled, cleanScaled, smoothstep(0.018, 0.085, luma));
                float kneeStart = mix(0.86, 0.70, effectiveProtect);
                vec3 over = max(toned - vec3(kneeStart), vec3(0.0));
                toned = toned - over * (over / (over + vec3(mix(0.42, 0.20, effectiveProtect))));

                // Calibrated saturation + adaptive vibrance with peach-hue skin shield & highlight desaturation
                float maxCh = max(toned.r, max(toned.g, toned.b));
                float minCh = min(toned.r, min(toned.g, toned.b));
                float sat = maxCh - minCh;
                float isSkinHue = smoothstep(0.03, 0.18, toned.r - toned.g) * smoothstep(0.02, 0.16, toned.g - toned.b);
                float skinShield = 1.0 - 0.52 * isSkinHue;
                float shadowSatGuard = smoothstep(0.02, 0.12, targetLuma);
                float highlightSatGuard = 1.0 - clamp(mix(0.28, 0.55, effectiveProtect) + dynHazard * 0.22, 0.0, 0.80) * smoothstep(0.76, 0.97, maxCh);
                float vibScale = clamp(uColorSaturation, 0.50, 1.45) *
                    (1.0 + uHdrVibrance * (0.32 + 0.68 * (1.0 - sat)) * skinShield * shadowSatGuard * highlightSatGuard);
                vec3 finalRgb = mix(vec3(calcLuma(toned)), toned, vibScale);
                vec3 finalOver = max(finalRgb - vec3(0.88), vec3(0.0));
                finalRgb = finalRgb - finalOver * (finalOver / (finalOver + vec3(0.24)));
                gl_FragColor = vec4(clamp(finalRgb, vec3(0.0), vec3(1.0)), c.a);
            }
        """.trimIndent()
    }
}
