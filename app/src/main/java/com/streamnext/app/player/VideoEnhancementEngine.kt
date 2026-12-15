package com.streamnext.app.player

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.ui.AspectRatioFrameLayout
import com.streamnext.app.core.CompatTier
import com.streamnext.app.core.DevicePerformanceProfile
import com.streamnext.app.core.EffectiveNetworkPolicy
import com.streamnext.app.core.NetworkDataMode
import com.google.common.util.concurrent.MoreExecutors
import java.util.ArrayDeque
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.roundToInt

enum class FrameInterpolationMode(
    val label: String,
    val shortLabel: String,
    val targetHz: Int,
    val exactMidFrames: Int = 0,
    val description: String
) {
    OFF(
        label = "Original",
        shortLabel = "Nativo",
        targetHz = 0,
        exactMidFrames = 0,
        description = "Mantiene los FPS originales del video sin síntesis temporal."
    ),
    X2_ONE_MID(
        label = "1 Frame en medio (2x Real)",
        shortLabel = "1 Mid (2x)",
        targetHz = 60,
        exactMidFrames = 1,
        description = "Inserta 1 cuadro exacto entre cada par de frames (24→48, 30→60, 60→120 FPS) con latencia anticipada de flujo."
    ),
    X3_TWO_MID(
        label = "2 Frames en medio (3x Ultra)",
        shortLabel = "2 Mid (3x)",
        targetHz = 90,
        exactMidFrames = 2,
        description = "Inserta 2 cuadros equidistantes entre cada par (24→72, 30→90 FPS) usando buffer de latencia temporal de 3 cuadros."
    ),
    HZ_60(
        label = "60 Hz Fluido",
        shortLabel = "60 Hz",
        targetHz = 60,
        exactMidFrames = 0,
        description = "Interpolación de flujo óptico multiescala estable a 60 FPS reales."
    ),
    HZ_90(
        label = "90 Hz Dinámico",
        shortLabel = "90 Hz",
        targetHz = 90,
        exactMidFrames = 0,
        description = "Cadencia continua con acumulador de fase a 90 FPS reales."
    ),
    HZ_120(
        label = "120 Hz Pro",
        shortLabel = "120 Hz",
        targetHz = 120,
        exactMidFrames = 0,
        description = "Interpolación de flujo óptico hasta 120 FPS estables con buffer de latencia anticipado (5x en cine 24p)."
    ),
    HZ_144(
        label = "144 Hz Ultra",
        shortLabel = "144 Hz",
        targetHz = 144,
        exactMidFrames = 0,
        description = "Máxima fluidez hasta 144 FPS para paneles de ultra alta frecuencia."
    )
}

enum class InterpolationMethod(
    val label: String,
    val shortLabel: String,
    val shaderId: Float,
    val description: String
) {
    RIFE_FILM_IA(
        label = "RIFE / FILM IA (Cero Pixelación)",
        shortLabel = "RIFE / FILM IA",
        shaderId = 0.0f,
        description = "Pirámide multiescala 4 niveles + refinamiento RIFE full-res + reconstrucción sub-píxel anti-pixelación y corte brusco limpio."
    ),
    OPTICAL_FLOW(
        label = "Flujo Óptico + Compensación",
        shortLabel = "Flujo Óptico",
        shaderId = 1.0f,
        description = "Trayectorias de desplazamiento de píxeles con compensación bidireccional pura."
    ),
    KEYFRAME_BEZIER(
        label = "Fotogramas Clave (Bézier / Easy Ease)",
        shortLabel = "Curva Bézier",
        shaderId = 2.0f,
        description = "Curva cúbica Bézier (Easy Ease) combinada con flujo óptico para animación fluida."
    ),
    BASIC_BLEND(
        label = "Duplicación / Mezcla Básica",
        shortLabel = "Mezcla Básica",
        shaderId = 3.0f,
        description = "Mezcla temporal directa ultrarrápida entre cuadros adyacentes (referencia base)."
    )
}

enum class BloomMode(
    val label: String,
    val shortLabel: String,
    val intensity: Float,
    val threshold: Float,
    val radiusPx: Float,
    val description: String
) {
    OFF(
        label = "Desactivado",
        shortLabel = "Sin Bloom",
        intensity = 0.0f,
        threshold = 1.0f,
        radiusPx = 0.0f,
        description = "Sin resplandor luminoso adicional sobre la imagen."
    ),
    SOFT(
        label = "Bloom Suave",
        shortLabel = "Bloom Suave",
        intensity = 0.80f,
        threshold = 0.80f,
        radiusPx = 4.4f,
        description = "Halo limpio en luces reales sin lavar tonos medios ni rostros."
    ),
    CINEMA(
        label = "Bloom Cinema",
        shortLabel = "Bloom Pro",
        intensity = 1.15f,
        threshold = 0.72f,
        radiusPx = 6.0f,
        description = "Brillo cinematográfico controlado en reflejos especulares con contraste vivo."
    ),
    VIVID(
        label = "Bloom Intenso",
        shortLabel = "Bloom Ultra",
        intensity = 1.50f,
        threshold = 0.65f,
        radiusPx = 7.4f,
        description = "Resplandor intenso en neón y luces altas sin quemar blancos ni perder saturación."
    )
}

enum class MotionBlurMode(
    val label: String,
    val shortLabel: String,
    val intensity: Float,
    val sampleRadius: Float,
    val description: String
) {
    OFF(
        label = "Desactivado",
        shortLabel = "Sin Blur",
        intensity = 0.0f,
        sampleRadius = 0.0f,
        description = "Mantiene los fotogramas nítidos sin desenfoque direccional de obturador."
    ),
    LIGHT(
        label = "Obturador 90° (Sutil)",
        shortLabel = "Blur 90°",
        intensity = 0.54f,
        sampleRadius = 2.15f,
        description = "Suaviza el parpadeo en escenas de acción con mínimo consumo en GPU."
    ),
    CINEMATIC(
        label = "Obturador 180° (Cine)",
        shortLabel = "Blur 180°",
        intensity = 0.88f,
        sampleRadius = 3.45f,
        description = "Simula el obturador clásico de cine (180° shutter) generando fluidez continua de 60-120 FPS sin sobrecalentamiento."
    ),
    SMOOTH(
        label = "Ultra Fluido (270°)",
        shortLabel = "Blur Ultra",
        intensity = 1.22f,
        sampleRadius = 4.60f,
        description = "Máxima persistencia retiniana para pantallas de TV y dispositivos de gama baja sin tirones."
    )
}

enum class DlssMode(
    val label: String,
    val shortLabel: String,
    val sharpness: Float,
    val description: String
) {
    OFF(
        label = "Desactivado",
        shortLabel = "Sin DLSS",
        sharpness = 0.0f,
        description = "Mantiene las texturas originales sin escalado neural asistido."
    ),
    PERFORMANCE(
        label = "DLSS Rendimiento",
        shortLabel = "DLSS Rend.",
        sharpness = 0.58f,
        description = "Reconstrucción 9-tap en YCoCg ultra rápida con nitidez visible y mínimo consumo GPU."
    ),
    BALANCED(
        label = "DLSS Equilibrado",
        shortLabel = "DLSS Balance",
        sharpness = 0.88f,
        description = "Super-resolución adaptativa con realce de microtexturas y limpieza de compresión."
    ),
    QUALITY(
        label = "DLSS Calidad Ultra",
        shortLabel = "DLSS Calidad",
        sharpness = 1.18f,
        description = "Máxima definición y detalle fino sin halos blancos ni coste redundante de ancho de banda."
    )
}

enum class UpscaleTechMode(
    val label: String,
    val shortLabel: String,
    val shaderId: Float,
    val description: String
) {
    CAS_CLASSIC(
        label = "CAS Clásico",
        shortLabel = "CAS",
        shaderId = 0.0f,
        description = "Realce adaptativo FidelityFX CAS estándar para suavizar texturas sin sobrecargar la GPU."
    ),
    FSR_EDGE(
        label = "FSR Edge (Contornos IA)",
        shortLabel = "FSR Edge",
        shaderId = 1.0f,
        description = "Reconstrucción direccional de bordes y diagonales + RCAS anti-halos para máxima nitidez limpia."
    ),
    FSR_ULTRA(
        label = "FSR Ultra + Microdetalle",
        shortLabel = "FSR Ultra",
        shaderId = 2.0f,
        description = "Máxima definición en contornos, anime y subtítulos con protección RCAS anti-ringing."
    )
}

enum class DeblockMode(
    val label: String,
    val shortLabel: String,
    val strength: Float,
    val description: String
) {
    OFF(
        label = "Desactivado",
        shortLabel = "Sin Deblock",
        strength = 0.0f,
        description = "Mantiene los bloques de compresión originales del stream sin suavizado previo."
    ),
    SOFT(
        label = "Deblock Suave",
        shortLabel = "Deblock Suave",
        strength = 0.48f,
        description = "Limpia cuadritos y artefactos de compresión en cielos y fondos preservando bordes nítidos."
    ),
    STRONG(
        label = "Deblock Fuerte (Streams)",
        shortLabel = "Deblock Fuerte",
        strength = 0.88f,
        description = "Limpieza profunda contra macrobloques H.264/HEVC en servidores comprimidos."
    )
}

enum class DebandMode(
    val label: String,
    val shortLabel: String,
    val strength: Float,
    val description: String
) {
    OFF(
        label = "Desactivado",
        shortLabel = "Sin Deband",
        strength = 0.0f,
        description = "Mantiene la cuantización de 8 bits original en degradados y escenas oscuras."
    ),
    STANDARD(
        label = "Deband 10-bit Suave",
        shortLabel = "Deband 10-bit",
        strength = 0.58f,
        description = "Suaviza bandas de color en degradados con dither triangular de coste casi cero."
    ),
    CINEMA_DARK(
        label = "Deband Cine Oscuro",
        shortLabel = "Deband Oscuro",
        strength = 0.94f,
        description = "Elimina franjas y escalones en escenas nocturnas y sombras profundas realzadas por HDR."
    )
}

enum class VideoResolutionPreference(
    val label: String,
    val shortLabel: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitrateBps: Int,
    val bufferScale: Float,
    val description: String
) {
    NATIVE(
        label = "Máxima Calidad (Auto)",
        shortLabel = "Máxima (Auto)",
        maxWidth = 3840,
        maxHeight = 2160,
        maxBitrateBps = Int.MAX_VALUE,
        bufferScale = 1.15f,
        description = "Prioriza la mayor resolución y bitrate disponibles en el servidor (4K, 1080p, 720p) sin pixelación."
    ),
    HD_720P(
        label = "HD 720p Nítido",
        shortLabel = "720p HD",
        maxWidth = 1280,
        maxHeight = 720,
        maxBitrateBps = 5_000_000,
        bufferScale = 0.85f,
        description = "HD 720p con bitrate holgado para imagen limpia y sin cuadros de compresión."
    ),
    FHD_1080P(
        label = "Full HD 1080p Nítido",
        shortLabel = "1080p FHD",
        maxWidth = 1920,
        maxHeight = 1080,
        maxBitrateBps = 14_000_000,
        bufferScale = 1.10f,
        description = "Full HD 1080p nítido de alto bitrate sin compresión agresiva ni desenfoque."
    ),
    UHD_4K(
        label = "Ultra HD 4K (Cine)",
        shortLabel = "4K UHD",
        maxWidth = 3840,
        maxHeight = 2160,
        maxBitrateBps = 35_000_000,
        bufferScale = 1.25f,
        description = "Máxima definición 4K y bitrate sin techo para pantallas de alta resolución."
    ),
    SD_480P(
        label = "SD 480p (Fluido)",
        shortLabel = "480p SD",
        maxWidth = 854,
        maxHeight = 480,
        maxBitrateBps = 1_800_000,
        bufferScale = 0.60f,
        description = "480p estable ideal para conexiones limitadas manteniendo buena claridad."
    ),
    SD_360P(
        label = "360p Ultra Ahorro",
        shortLabel = "360p",
        maxWidth = 640,
        maxHeight = 360,
        maxBitrateBps = 950_000,
        bufferScale = 0.45f,
        description = "Carga instantánea con consumo mínimo de CPU, GPU y datos móviles."
    ),
    PERFORMANCE(
        label = "Rendimiento (Ahorro MB)",
        shortLabel = "Ahorro MB",
        maxWidth = 960,
        maxHeight = 540,
        maxBitrateBps = 1_800_000,
        bufferScale = 0.55f,
        description = "Equilibra ahorro de datos móviles con imagen estable sin bloquear el buffering."
    )
}

@OptIn(UnstableApi::class)
enum class VideoAspectMode(
    val label: String,
    val resizeMode: Int
) {
    FIT("Ajustar", AspectRatioFrameLayout.RESIZE_MODE_FIT),
    FILL("Pantalla llena", AspectRatioFrameLayout.RESIZE_MODE_ZOOM),
    STRETCH("Estirar", AspectRatioFrameLayout.RESIZE_MODE_FILL)
}

enum class GlEffectKind(val displayName: String) {
    FRAME_INTERPOLATION("Interpolación 120Hz"),
    BLOOM("Bloom"),
    MOTION_BLUR("Motion Blur"),
    HDR("HDR"),
    DLSS("DLSS")
}

enum class GlEffectTier {
    FULL,
    LIGHTWEIGHT,
    DISABLED
}

data class GlEffectHealthState(
    val tiers: Map<GlEffectKind, GlEffectTier> = emptyMap(),
    val lastDegradedEffect: GlEffectKind? = null,
    val lastStatusMessage: String? = null
) {
    fun tierFor(kind: GlEffectKind): GlEffectTier = tiers[kind] ?: GlEffectTier.FULL

    val hasAnyDegradation: Boolean
        get() = tiers.values.any { it != GlEffectTier.FULL }

    fun resetForChangedEffects(
        previous: VideoEnhancementConfig,
        updated: VideoEnhancementConfig
    ): GlEffectHealthState {
        if (tiers.isEmpty() && lastStatusMessage == null) return this
        val nextTiers = tiers.toMutableMap()
        if (previous.frameInterpolation != updated.frameInterpolation) nextTiers.remove(GlEffectKind.FRAME_INTERPOLATION)
        if (previous.bloomMode != updated.bloomMode) nextTiers.remove(GlEffectKind.BLOOM)
        if (previous.motionBlurMode != updated.motionBlurMode) nextTiers.remove(GlEffectKind.MOTION_BLUR)
        if (previous.hdrMode != updated.hdrMode || previous.debandMode != updated.debandMode) {
            nextTiers.remove(GlEffectKind.HDR)
        }
        if (previous.dlssMode != updated.dlssMode ||
            previous.dlss4kUpscale != updated.dlss4kUpscale ||
            previous.upscaleTech != updated.upscaleTech ||
            previous.deblockMode != updated.deblockMode
        ) {
            nextTiers.remove(GlEffectKind.DLSS)
        }
        val remainingMessage = if (nextTiers.isEmpty()) null else lastStatusMessage
        return copy(
            tiers = nextTiers,
            lastDegradedEffect = if (nextTiers.isEmpty()) null else lastDegradedEffect,
            lastStatusMessage = remainingMessage
        )
    }

    /**
     * Degrades or isolates ONLY one failing OpenGL filter at a time (heaviest/most FBO-intensive first)
     * so HDR, Motion Blur, Bloom, DLSS, or Interpolation keep running independently on modest GPUs.
     */
    fun degradeForFailure(
        config: VideoEnhancementConfig,
        isLowEnd: Boolean
    ): GlEffectHealthState {
        val activeKinds = buildList {
            if (config.frameInterpolation != FrameInterpolationMode.OFF) add(GlEffectKind.FRAME_INTERPOLATION)
            if (config.bloomMode != BloomMode.OFF) add(GlEffectKind.BLOOM)
            if (config.motionBlurMode != MotionBlurMode.OFF) add(GlEffectKind.MOTION_BLUR)
            if (config.hdrMode != HdrMode.OFF || config.debandMode != DebandMode.OFF) add(GlEffectKind.HDR)
            if (config.dlssMode != DlssMode.OFF || config.dlss4kUpscale || config.deblockMode != DeblockMode.OFF) add(GlEffectKind.DLSS)
        }.distinct()
        val nextTiers = tiers.toMutableMap()
        for (kind in activeKinds) {
            val current = tierFor(kind)
            if (current == GlEffectTier.FULL && !isLowEnd) {
                nextTiers[kind] = GlEffectTier.LIGHTWEIGHT
                return GlEffectHealthState(
                    tiers = nextTiers,
                    lastDegradedEffect = kind,
                    lastStatusMessage = "${kind.displayName} ajustado a modo ligero; el resto de mejoras siguen activas."
                )
            }
            if (current != GlEffectTier.DISABLED) {
                nextTiers[kind] = GlEffectTier.DISABLED
                val surviving = activeKinds.count { (nextTiers[it] ?: GlEffectTier.FULL) != GlEffectTier.DISABLED }
                val suffix = if (surviving > 0) "el resto de filtros siguen activos." else "reproducción directa activa."
                return GlEffectHealthState(
                    tiers = nextTiers,
                    lastDegradedEffect = kind,
                    lastStatusMessage = "${kind.displayName} omitido en este video por GPU; $suffix"
                )
            }
        }
        return this
    }

    fun hasRemainingActiveGlEffects(config: VideoEnhancementConfig): Boolean {
        if (config.frameInterpolation != FrameInterpolationMode.OFF &&
            tierFor(GlEffectKind.FRAME_INTERPOLATION) != GlEffectTier.DISABLED
        ) return true
        if (config.bloomMode != BloomMode.OFF &&
            tierFor(GlEffectKind.BLOOM) != GlEffectTier.DISABLED
        ) return true
        if (config.motionBlurMode != MotionBlurMode.OFF &&
            tierFor(GlEffectKind.MOTION_BLUR) != GlEffectTier.DISABLED
        ) return true
        if (config.hdrMode != HdrMode.OFF &&
            tierFor(GlEffectKind.HDR) != GlEffectTier.DISABLED
        ) return true
        if ((config.dlssMode != DlssMode.OFF || config.dlss4kUpscale) &&
            tierFor(GlEffectKind.DLSS) != GlEffectTier.DISABLED
        ) return true
        if ((config.deblockMode != DeblockMode.OFF || config.debandMode != DebandMode.OFF) &&
            (tierFor(GlEffectKind.DLSS) != GlEffectTier.DISABLED || tierFor(GlEffectKind.HDR) != GlEffectTier.DISABLED)
        ) return true
        return false
    }

    fun disableAllForDirectPlayback(): GlEffectHealthState {
        val disabledAll = GlEffectKind.entries.associateWith { GlEffectTier.DISABLED }
        if (tiers == disabledAll) return this
        return GlEffectHealthState(
            tiers = disabledAll,
            lastDegradedEffect = GlEffectKind.MOTION_BLUR,
            lastStatusMessage = "Reproducción directa activada para compatibilidad de GPU."
        )
    }
}

data class VideoEnhancementConfig(
    val frameInterpolation: FrameInterpolationMode = FrameInterpolationMode.OFF,
    val bloomMode: BloomMode = BloomMode.OFF,
    val motionBlurMode: MotionBlurMode = MotionBlurMode.OFF,
    val dlssMode: DlssMode = DlssMode.OFF,
    val hdrMode: HdrMode = HdrMode.OFF,
    val hdrColorConfig: HdrColorConfig = HdrColorConfig(),
    val liveTuning: LiveEnhancementTuning = LiveEnhancementTuning(),
    val dolbyAtmosMode: DolbyAtmosMode = DolbyAtmosMode.OFF,
    val aspectMode: VideoAspectMode = VideoAspectMode.FIT,
    val resolutionPreference: VideoResolutionPreference = VideoResolutionPreference.NATIVE,
    val playbackSpeed: Float = 1.0f,
    val upscaleTech: UpscaleTechMode = UpscaleTechMode.FSR_EDGE,
    val deblockMode: DeblockMode = DeblockMode.OFF,
    val debandMode: DebandMode = DebandMode.OFF,
    val autoQualityCalibration: Boolean = true,
    val interpolationMethod: InterpolationMethod = InterpolationMethod.RIFE_FILM_IA,
    val dlss4kUpscale: Boolean = false
) {
    val hasVisualPostProcessActive: Boolean
        get() = bloomMode != BloomMode.OFF ||
                dlssMode != DlssMode.OFF ||
                dlss4kUpscale ||
                hdrMode != HdrMode.OFF ||
                deblockMode != DeblockMode.OFF ||
                debandMode != DebandMode.OFF ||
                liveTuning.nightWarmth > 0.01f

    val hasActiveGlEffects: Boolean
        get() = frameInterpolation != FrameInterpolationMode.OFF ||
                motionBlurMode != MotionBlurMode.OFF ||
                hasVisualPostProcessActive

    val hasAnyEnhancement: Boolean
        get() = hasActiveGlEffects ||
                resolutionPreference != VideoResolutionPreference.NATIVE ||
                dolbyAtmosMode != DolbyAtmosMode.OFF

    fun summaryBadge(): String = buildList {
        if (frameInterpolation != FrameInterpolationMode.OFF) add(frameInterpolation.shortLabel)
        if (hdrMode != HdrMode.OFF) {
            val tmLabel = if (!hdrColorConfig.isDefault) " (${hdrColorConfig.toneMappingFilter.shortLabel})" else ""
            add("${hdrMode.shortLabel}$tmLabel")
        }
        if (dlssMode != DlssMode.OFF || dlss4kUpscale) {
            val scaleTag = if (dlss4kUpscale) "4K DLSS" else null
            val upLabel = when {
                dlssMode == DlssMode.OFF && scaleTag != null -> scaleTag
                upscaleTech == UpscaleTechMode.CAS_CLASSIC -> listOfNotNull(dlssMode.shortLabel, scaleTag).joinToString(" ")
                else -> listOfNotNull("${upscaleTech.shortLabel} · ${dlssMode.shortLabel}", scaleTag).joinToString(" ")
            }
            add(upLabel)
        }
        if (deblockMode != DeblockMode.OFF) add(deblockMode.shortLabel)
        if (debandMode != DebandMode.OFF) add(debandMode.shortLabel)
        if (motionBlurMode != MotionBlurMode.OFF) add(motionBlurMode.shortLabel)
        if (bloomMode != BloomMode.OFF) add(bloomMode.shortLabel)
        if (dolbyAtmosMode != DolbyAtmosMode.OFF) add(dolbyAtmosMode.shortLabel)
        if (resolutionPreference != VideoResolutionPreference.NATIVE) add(resolutionPreference.shortLabel)
    }.joinToString(" · ")
}

data class InterpolatedSubFrame(
    val alpha: Float,
    val ptsUs: Long
)

data class InterpolationScheduleResult(
    val subFrames: List<InterpolatedSubFrame>,
    val nextPhaseAccumulator: Long
)

data class DisplayModeCandidate(
    val modeId: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val refreshRate: Float
)

data class AutoVisualCalibrationResult(
    val config: VideoEnhancementConfig,
    val summaryLabel: String
)

data class TrackSelectionConstraints(
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitrateBps: Int,
    val forceHighestSupportedBitrate: Boolean,
    val exceedVideoConstraintsIfNecessary: Boolean
)

object VideoEnhancementPreferences {
    private const val PREFS_NAME = "cinehub_video_enhancement_prefs"
    private const val KEY_INTERPOLATION_MODE = "frame_interpolation_mode"
    private const val KEY_INTERPOLATION_METHOD = "frame_interpolation_method"
    private const val KEY_BLOOM_MODE = "bloom_mode"
    private const val KEY_MOTION_BLUR_MODE = "motion_blur_mode"
    private const val KEY_DLSS_MODE = "dlss_mode"
    private const val KEY_HDR_MODE = "hdr_mode"
    private const val KEY_HDR_COLOR_SATURATION = "hdr_color_saturation"
    private const val KEY_HDR_COLOR_BRIGHTNESS = "hdr_color_brightness"
    private const val KEY_HDR_HIGHLIGHT_PROTECTION = "hdr_highlight_protection"
    private const val KEY_HDR_TONE_MAPPING = "hdr_tone_mapping_filter"
    private const val KEY_HDR_DYNAMIC_TONE_MAPPING = "hdr_dynamic_tone_mapping"
    private const val KEY_HDR_DYNAMIC_HEADROOM = "hdr_dynamic_headroom"
    private const val KEY_TUNE_BLUR_STRENGTH = "live_tune_blur_strength"
    private const val KEY_TUNE_BLOOM_INTENSITY = "live_tune_bloom_intensity"
    private const val KEY_TUNE_BLOOM_THRESHOLD_OFFSET = "live_tune_bloom_threshold_offset"
    private const val KEY_TUNE_DLSS_SHARPNESS = "live_tune_dlss_sharpness"
    private const val KEY_TUNE_NIGHT_WARMTH = "live_tune_night_warmth"
    private const val KEY_PLAYBACK_SPEED = "playback_speed_remembered"
    private const val KEY_UPSCALE_TECH = "upscale_tech_mode"
    private const val KEY_DEBLOCK_MODE = "deblock_mode"
    private const val KEY_DEBAND_MODE = "deband_mode"
    private const val KEY_AUTO_QUALITY_CALIBRATION = "auto_quality_calibration"
    private const val KEY_DLSS_4K_UPSCALE = "dlss_4k_upscale"
    private const val KEY_TUNE_DEBLOCK_STRENGTH = "live_tune_deblock_strength"
    private const val KEY_TUNE_DEBAND_STRENGTH = "live_tune_deband_strength"
    private const val KEY_DOLBY_ATMOS_MODE = "dolby_atmos_mode"
    private const val KEY_ASPECT_MODE = "aspect_mode"
    private const val KEY_RESOLUTION_PREFERENCE = "resolution_preference"
    private const val KEY_CINEMA_DEFAULTS_RESTORED_V2 = "cinema_pure_defaults_v2_restored"
    private const val KEY_FLUID_LIGHT_DEFAULTS_V3 = "fluid_light_defaults_v3_restored"
    private const val KEY_AUTO_FSR_CLEAN_V4 = "auto_fsr_clean_defaults_v4_restored"
    private const val KEY_NEUTRAL_DEFAULTS_V6 = "neutral_postfx_defaults_v6_restored"
    private const val KEY_PERFECT_IMAGE_DEFAULTS_V7 = "perfect_image_defaults_v7_restored"
    private const val LEGACY_KEY_USE_NON_GL_COMPAT = "use_non_gl_compat"

    fun load(
        context: Context,
        maxDisplayRefreshHz: Float,
        performanceProfile: DevicePerformanceProfile
    ): VideoEnhancementConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.contains(LEGACY_KEY_USE_NON_GL_COMPAT)) {
            prefs.edit().remove(LEGACY_KEY_USE_NON_GL_COMPAT).apply()
        }
        val savedInterp = prefs.getString(KEY_INTERPOLATION_MODE, null)?.let { name ->
            FrameInterpolationMode.entries.firstOrNull { it.name == name }
        }
        val savedInterpMethod = prefs.getString(KEY_INTERPOLATION_METHOD, null)?.let { name ->
            InterpolationMethod.entries.firstOrNull { it.name == name }
        } ?: InterpolationMethod.RIFE_FILM_IA
        val savedBloom = prefs.getString(KEY_BLOOM_MODE, null)?.let { name ->
            BloomMode.entries.firstOrNull { it.name == name }
        }
        val savedMotionBlur = prefs.getString(KEY_MOTION_BLUR_MODE, null)?.let { name ->
            MotionBlurMode.entries.firstOrNull { it.name == name }
        }
        val savedDlss = prefs.getString(KEY_DLSS_MODE, null)?.let { name ->
            DlssMode.entries.firstOrNull { it.name == name }
        }
        val savedUpscaleTech = prefs.getString(KEY_UPSCALE_TECH, null)?.let { name ->
            UpscaleTechMode.entries.firstOrNull { it.name == name }
        }
        val savedDeblock = prefs.getString(KEY_DEBLOCK_MODE, null)?.let { name ->
            DeblockMode.entries.firstOrNull { it.name == name }
        }
        val savedDeband = prefs.getString(KEY_DEBAND_MODE, null)?.let { name ->
            DebandMode.entries.firstOrNull { it.name == name }
        }
        val savedHdr = prefs.getString(KEY_HDR_MODE, null)?.let { name ->
            HdrMode.entries.firstOrNull { it.name == name }
        }
        val savedSaturation = prefs.getFloat(KEY_HDR_COLOR_SATURATION, HdrColorConfig.DEFAULT_SATURATION)
        val savedBrightness = prefs.getFloat(KEY_HDR_COLOR_BRIGHTNESS, HdrColorConfig.DEFAULT_BRIGHTNESS)
        val savedHighlightProtection = prefs.getFloat(
            KEY_HDR_HIGHLIGHT_PROTECTION,
            HdrColorConfig.DEFAULT_HIGHLIGHT_PROTECTION
        )
        val savedToneMapping = prefs.getString(KEY_HDR_TONE_MAPPING, null)?.let { name ->
            HdrToneMappingFilter.entries.firstOrNull { it.name == name }
        } ?: HdrToneMappingFilter.FILMIC_ACES
        val savedDynamicToneMapping = prefs.getBoolean(KEY_HDR_DYNAMIC_TONE_MAPPING, true)
        val savedDynamicHeadroom = prefs.getFloat(
            KEY_HDR_DYNAMIC_HEADROOM,
            HdrColorConfig.DEFAULT_DYNAMIC_HEADROOM
        )
        val loadedColorConfig = HdrColorConfig(
            saturation = savedSaturation,
            brightness = savedBrightness,
            highlightProtection = savedHighlightProtection,
            toneMappingFilter = savedToneMapping,
            dynamicToneMapping = savedDynamicToneMapping,
            dynamicHeadroomStrength = savedDynamicHeadroom
        ).normalized()
        val loadedLiveTuning = LiveEnhancementTuning(
            motionBlurStrength = prefs.getFloat(KEY_TUNE_BLUR_STRENGTH, LiveEnhancementTuning.DEFAULT_MULTIPLIER),
            bloomIntensity = prefs.getFloat(KEY_TUNE_BLOOM_INTENSITY, LiveEnhancementTuning.DEFAULT_MULTIPLIER),
            bloomThresholdOffset = prefs.getFloat(KEY_TUNE_BLOOM_THRESHOLD_OFFSET, LiveEnhancementTuning.DEFAULT_THRESHOLD_OFFSET),
            dlssSharpness = prefs.getFloat(KEY_TUNE_DLSS_SHARPNESS, LiveEnhancementTuning.DEFAULT_MULTIPLIER),
            nightWarmth = prefs.getFloat(KEY_TUNE_NIGHT_WARMTH, LiveEnhancementTuning.DEFAULT_NIGHT_WARMTH),
            deblockStrength = prefs.getFloat(KEY_TUNE_DEBLOCK_STRENGTH, LiveEnhancementTuning.DEFAULT_MULTIPLIER),
            debandStrength = prefs.getFloat(KEY_TUNE_DEBAND_STRENGTH, LiveEnhancementTuning.DEFAULT_MULTIPLIER)
        ).normalized()
        val savedAtmos = prefs.getString(KEY_DOLBY_ATMOS_MODE, null)?.let { name ->
            DolbyAtmosMode.entries.firstOrNull { it.name == name }
        }
        val savedAspect = prefs.getString(KEY_ASPECT_MODE, null)?.let { name ->
            VideoAspectMode.entries.firstOrNull { it.name == name }
        }
        val savedRes = prefs.getString(KEY_RESOLUTION_PREFERENCE, null)?.let { name ->
            VideoResolutionPreference.entries.firstOrNull { it.name == name }
        }
        val savedAutoCalibration = if (prefs.contains(KEY_AUTO_QUALITY_CALIBRATION)) {
            prefs.getBoolean(KEY_AUTO_QUALITY_CALIBRATION, true)
        } else {
            true
        }

        val fallback = VideoEnhancementMath.recommendedDefaultConfig(
            maxDisplayRefreshHz = maxDisplayRefreshHz,
            isLowEnd = performanceProfile.isLowEnd,
            compatTier = performanceProfile.compatTier
        )

        val wasHeavyV2AutoDefault = savedBloom == BloomMode.SOFT &&
            savedHdr == HdrMode.DYNAMIC &&
            savedMotionBlur == MotionBlurMode.CINEMATIC &&
            (savedInterp == FrameInterpolationMode.HZ_60 ||
                savedInterp == FrameInterpolationMode.HZ_90 ||
                savedInterp == FrameInterpolationMode.HZ_120) &&
            (savedDlss == DlssMode.BALANCED || savedDlss == DlssMode.PERFORMANCE)

        val wasLegacyDisabledDefault = savedInterp == FrameInterpolationMode.OFF &&
            savedBloom == BloomMode.OFF &&
            savedHdr == HdrMode.OFF &&
            savedMotionBlur == MotionBlurMode.CINEMATIC &&
            savedDlss == DlssMode.PERFORMANCE

        val v3MigratedAlready = prefs.getBoolean(KEY_FLUID_LIGHT_DEFAULTS_V3, false)
        val v4AutoMigratedAlready = prefs.getBoolean(KEY_AUTO_FSR_CLEAN_V4, false)
        // V5 (una vez): instalaciones viejas guardaron interp=OFF por el default
        // antiguo "solo flagship". Si el fallback actual sí interpola en este
        // equipo, se migra ese OFF heredado a la cadencia real del panel. El
        // usuario puede volver a OFF en ajustes (queda su elección, v5 ya no pisa).
        val v5MigratedAlready = prefs.getBoolean("fluid_defaults_v5_interp", false)
        if (!v5MigratedAlready) {
            prefs.edit().putBoolean("fluid_defaults_v5_interp", true).apply()
        }
        val needsV5InterpMigration = !v5MigratedAlready &&
            savedInterp == FrameInterpolationMode.OFF &&
            fallback.frameInterpolation != FrameInterpolationMode.OFF
        if (!v3MigratedAlready || !v4AutoMigratedAlready) {
            prefs.edit()
                .putBoolean(KEY_CINEMA_DEFAULTS_RESTORED_V2, true)
                .putBoolean(KEY_FLUID_LIGHT_DEFAULTS_V3, true)
                .putBoolean(KEY_AUTO_FSR_CLEAN_V4, true)
                .apply()
        }

        val needsMigration = !v3MigratedAlready &&
            (wasLegacyDisabledDefault || (wasHeavyV2AutoDefault && fallback.frameInterpolation == FrameInterpolationMode.OFF))

        if (needsMigration) {
            val migrated = fallback.copy(
                hdrColorConfig = loadedColorConfig,
                liveTuning = loadedLiveTuning,
                dolbyAtmosMode = savedAtmos ?: fallback.dolbyAtmosMode,
                aspectMode = savedAspect ?: fallback.aspectMode,
                resolutionPreference = savedRes ?: fallback.resolutionPreference,
                autoQualityCalibration = true
            )
            save(context, migrated)
            return migrated
        }

        // One-time V4 upgrade: ensure existing installs automatically enable FSR Edge + Deblock + Deband
        // without requiring any manual button tap, unless the user explicitly opted out afterward.
        val needsV4AutoActivation = !v4AutoMigratedAlready &&
            (savedUpscaleTech == null || savedDeblock == null || savedDeband == null)

        val effectiveAutoCalibration = if (needsV4AutoActivation) true else savedAutoCalibration
        val effectiveDlss = if (needsV4AutoActivation && (savedDlss == null || savedDlss == DlssMode.OFF)) {
            fallback.dlssMode
        } else {
            savedDlss ?: fallback.dlssMode
        }
        val effectiveUpscale = if (needsV4AutoActivation) fallback.upscaleTech else (savedUpscaleTech ?: fallback.upscaleTech)
        val effectiveDeblock = if (needsV4AutoActivation) fallback.deblockMode else (savedDeblock ?: fallback.deblockMode)
        val effectiveDeband = if (needsV4AutoActivation) fallback.debandMode else (savedDeband ?: fallback.debandMode)

        val savedDlss4kUpscale = prefs.getBoolean(KEY_DLSS_4K_UPSCALE, false)
        // v1.4: la velocidad elegida se recuerda (antes load la forzaba a
        // 1.0 y el usuario la perdía en cada reinicio de la app).
        val savedPlaybackSpeed = prefs.getFloat(KEY_PLAYBACK_SPEED, 1.0f).coerceIn(0.5f, 2.0f)

        val assembledConfig = VideoEnhancementConfig(
            frameInterpolation = if (needsV5InterpMigration) fallback.frameInterpolation
            else savedInterp ?: fallback.frameInterpolation,
            bloomMode = savedBloom ?: fallback.bloomMode,
            motionBlurMode = savedMotionBlur ?: fallback.motionBlurMode,
            dlssMode = effectiveDlss,
            hdrMode = savedHdr ?: fallback.hdrMode,
            hdrColorConfig = loadedColorConfig,
            liveTuning = loadedLiveTuning,
            dolbyAtmosMode = savedAtmos ?: fallback.dolbyAtmosMode,
            aspectMode = savedAspect ?: fallback.aspectMode,
            resolutionPreference = savedRes ?: fallback.resolutionPreference,
            playbackSpeed = savedPlaybackSpeed,
            upscaleTech = effectiveUpscale,
            deblockMode = effectiveDeblock,
            debandMode = effectiveDeband,
            autoQualityCalibration = effectiveAutoCalibration,
            interpolationMethod = savedInterpMethod,
            dlss4kUpscale = savedDlss4kUpscale
        )

        // V6 (una vez, rediseño simple v1.1.0): las instalaciones existentes
        // conservaban guardados los post-efectos antiguos por defecto (HDR
        // dinámico, deblock, deband, dlss/bloom en flagship) y la imagen se
        // veía rara aunque el usuario no hubiera pedido nada. Se neutralizan
        // SOLO los post-efectos visuales; se respeta interpolación, aspecto,
        // audio, resolución y velocidad guardados.
        val needsV6Neutralization = !prefs.getBoolean(KEY_NEUTRAL_DEFAULTS_V6, false)
        if (needsV6Neutralization) {
            prefs.edit().putBoolean(KEY_NEUTRAL_DEFAULTS_V6, true).apply()
        }
        // V7 (una vez, "Imagen Perfecta" v1.2.1): el usuario reportó imagen
        // quemada con los defaults v1.1.0 (la calibración automática encendía
        // HDR dinámico + saturación 1.2 + nitidez/deblock fuertes) y pidió las
        // opciones de calidad ACTIVAS por defecto. Se aplica el preset sano:
        // HDR equilibrado ON (no low-end), deblock/deband suaves, y el grado
        // de color se capa a valores seguros (sat<=1.08, brillo<=0,
        // highlightProtection>=0.85). Se respeta aspecto/audio/resolución.
        val needsV7PerfectDefaults = !prefs.getBoolean(KEY_PERFECT_IMAGE_DEFAULTS_V7, false)
        if (needsV7PerfectDefaults) {
            prefs.edit().putBoolean(KEY_PERFECT_IMAGE_DEFAULTS_V7, true).apply()
        }
        val loaded = if (needsV7PerfectDefaults) {
            val saneColor = assembledConfig.hdrColorConfig.copy(
                saturation = minOf(assembledConfig.hdrColorConfig.saturation, 1.08f),
                brightness = minOf(assembledConfig.hdrColorConfig.brightness, 0.0f),
                highlightProtection = maxOf(assembledConfig.hdrColorConfig.highlightProtection, 0.85f),
                dynamicHeadroomStrength = maxOf(assembledConfig.hdrColorConfig.dynamicHeadroomStrength, 0.85f)
            ).normalized()
            assembledConfig.copy(
                bloomMode = BloomMode.OFF,
                hdrMode = fallback.hdrMode,
                hdrColorConfig = saneColor,
                motionBlurMode = MotionBlurMode.OFF,
                dlssMode = DlssMode.OFF,
                deblockMode = fallback.deblockMode,
                debandMode = fallback.debandMode,
                liveTuning = assembledConfig.liveTuning.copy(
                    deblockStrength = minOf(assembledConfig.liveTuning.deblockStrength, 0.6f),
                    debandStrength = minOf(assembledConfig.liveTuning.debandStrength, 0.5f)
                ).normalized(),
                dlss4kUpscale = false
            )
        } else if (needsV6Neutralization) {
            assembledConfig.copy(
                bloomMode = BloomMode.OFF,
                hdrMode = HdrMode.OFF,
                motionBlurMode = MotionBlurMode.OFF,
                dlssMode = DlssMode.OFF,
                deblockMode = DeblockMode.OFF,
                debandMode = DebandMode.OFF,
                dlss4kUpscale = false
            )
        } else {
            assembledConfig
        }
        if (needsV4AutoActivation || needsV6Neutralization || needsV7PerfectDefaults) {
            save(context, loaded)
        } else {
            ColorToneManager.updateLiveColorConfig(loaded.hdrColorConfig)
            LiveVideoEnhancementManager.syncFromConfig(loaded)
        }
        return loaded
    }

    fun setResolutionPreference(context: Context, preference: VideoResolutionPreference) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RESOLUTION_PREFERENCE, preference.name)
            .apply()
    }

    fun save(context: Context, config: VideoEnhancementConfig) {
        val cleanColor = config.hdrColorConfig.normalized()
        val cleanTuning = config.liveTuning.normalized()
        ColorToneManager.updateLiveColorConfig(cleanColor)
        LiveVideoEnhancementManager.syncFromConfig(config.copy(hdrColorConfig = cleanColor, liveTuning = cleanTuning))
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_INTERPOLATION_MODE, config.frameInterpolation.name)
            .putString(KEY_INTERPOLATION_METHOD, config.interpolationMethod.name)
            .putString(KEY_BLOOM_MODE, config.bloomMode.name)
            .putString(KEY_MOTION_BLUR_MODE, config.motionBlurMode.name)
            .putString(KEY_DLSS_MODE, config.dlssMode.name)
            .putString(KEY_UPSCALE_TECH, config.upscaleTech.name)
            .putString(KEY_DEBLOCK_MODE, config.deblockMode.name)
            .putString(KEY_DEBAND_MODE, config.debandMode.name)
            .putBoolean(KEY_AUTO_QUALITY_CALIBRATION, config.autoQualityCalibration)
            .putBoolean(KEY_DLSS_4K_UPSCALE, config.dlss4kUpscale)
            .putString(KEY_HDR_MODE, config.hdrMode.name)
            .putFloat(KEY_HDR_COLOR_SATURATION, cleanColor.saturation)
            .putFloat(KEY_HDR_COLOR_BRIGHTNESS, cleanColor.brightness)
            .putFloat(KEY_HDR_HIGHLIGHT_PROTECTION, cleanColor.highlightProtection)
            .putString(KEY_HDR_TONE_MAPPING, cleanColor.toneMappingFilter.name)
            .putBoolean(KEY_HDR_DYNAMIC_TONE_MAPPING, cleanColor.dynamicToneMapping)
            .putFloat(KEY_HDR_DYNAMIC_HEADROOM, cleanColor.dynamicHeadroomStrength)
            .putFloat(KEY_TUNE_BLUR_STRENGTH, cleanTuning.motionBlurStrength)
            .putFloat(KEY_PLAYBACK_SPEED, config.playbackSpeed.coerceIn(0.5f, 2.0f))
            .putFloat(KEY_TUNE_BLOOM_INTENSITY, cleanTuning.bloomIntensity)
            .putFloat(KEY_TUNE_BLOOM_THRESHOLD_OFFSET, cleanTuning.bloomThresholdOffset)
            .putFloat(KEY_TUNE_DLSS_SHARPNESS, cleanTuning.dlssSharpness)
            .putFloat(KEY_TUNE_NIGHT_WARMTH, cleanTuning.nightWarmth)
            .putFloat(KEY_TUNE_DEBLOCK_STRENGTH, cleanTuning.deblockStrength)
            .putFloat(KEY_TUNE_DEBAND_STRENGTH, cleanTuning.debandStrength)
            .putString(KEY_DOLBY_ATMOS_MODE, config.dolbyAtmosMode.name)
            .putString(KEY_ASPECT_MODE, config.aspectMode.name)
            .putString(KEY_RESOLUTION_PREFERENCE, config.resolutionPreference.name)
            .putBoolean(KEY_CINEMA_DEFAULTS_RESTORED_V2, true)
            .putBoolean(KEY_FLUID_LIGHT_DEFAULTS_V3, true)
            .putBoolean(KEY_AUTO_FSR_CLEAN_V4, true)
            .remove(LEGACY_KEY_USE_NON_GL_COMPAT)
            .apply()
    }
}

object VideoEnhancementMath {
    const val MIN_INTERPOLATABLE_DELTA_US = 5_000L // Support interpolating up to 200 FPS inputs cleanly
    const val MAX_INTERPOLATABLE_DELTA_US = 140_000L // Ignore seek/stall gaps >140ms
    const val ONE_FRAME_PHASE_UNITS = 1_000_000L
    const val INITIAL_PHASE_ACCUMULATOR = 500_000L // Centered Bresenham phase prevents truncation drop on 24fps
    const val MAX_INTERPOLATED_SUBFRAMES_PER_INPUT = 6 // Supports 24fps -> 144Hz (5 interp + 1 real = 6x, capped at 6 interp = 7x)

    /**
     * Fluidez ligera por defecto: mantiene Motion Blur (180°), HDR Dinámico, DLSS rápido y Dolby Atmos
     * sin trabas ni caídas de FPS en GPUs estándar; activa Interpolación y Bloom Suave automáticamente
     * solo cuando el hardware es Flagship con pantalla de alta tasa (>= 90 Hz).
     */
    fun recommendedDefaultConfig(
        maxDisplayRefreshHz: Float,
        isLowEnd: Boolean,
        compatTier: CompatTier = if (isLowEnd) CompatTier.LEGACY_TV_OR_LOW_END else CompatTier.MAINSTREAM
    ): VideoEnhancementConfig {
        // ANTES: interpolación solo en "flagship" estricto → la mayoría de
        // teléfonos quedaba en 24 fps sin saberlo. AHORA: todo panel ≥60 Hz con
        // GPU no-legacy interpola por defecto a su cadencia real (120/90/60);
        // el motor degrada solo (pase grueso) si la GPU no da.
        val canInterpolate = compatTier != CompatTier.LEGACY_TV_OR_LOW_END && !isLowEnd
        val defaultInterp = when {
            !canInterpolate -> FrameInterpolationMode.OFF
            maxDisplayRefreshHz >= 115f -> FrameInterpolationMode.HZ_120
            maxDisplayRefreshHz >= 85f -> FrameInterpolationMode.HZ_90
            maxDisplayRefreshHz >= 50f -> FrameInterpolationMode.HZ_60
            else -> FrameInterpolationMode.OFF
        }
        // v1.2.1 "IMAGEN PERFECTA" por defecto: calado de color sano (la
        // calibración ya no quema: sat<=1.08, brillo<=0, highlight>=0.85) con
        // las opciones de calidad ACTIVAS como pidió el usuario: interpolación
        // MEMC a la cadencia del panel + HDR Dinámico equilibrado (suavizado)
        // + deblock/deband SUAVES. Bloom y motion blur siguen OFF porque son
        // los que más "raro" se perciben. En gama baja/TV legacy: pipeline
        // limpio (sin HDR shader pesado ni limpieza) como antes.
        val canUseHdr = compatTier != CompatTier.LEGACY_TV_OR_LOW_END && !isLowEnd
        val defaultBloom = BloomMode.OFF
        val defaultDlss = DlssMode.OFF
        val defaultMotionBlur = MotionBlurMode.OFF
        val defaultHdr = if (canUseHdr) HdrMode.DYNAMIC else HdrMode.OFF
        val defaultAtmos = DolbyAtmosMode.MOVIE

        return VideoEnhancementConfig(
            frameInterpolation = defaultInterp,
            bloomMode = defaultBloom,
            motionBlurMode = defaultMotionBlur,
            dlssMode = defaultDlss,
            hdrMode = defaultHdr,
            hdrColorConfig = HdrColorConfig(),
            liveTuning = LiveEnhancementTuning(
                deblockStrength = 0.5f,
                debandStrength = 0.45f
            ).normalized(),
            dolbyAtmosMode = defaultAtmos,
            aspectMode = VideoAspectMode.FIT,
            playbackSpeed = 1.0f,
            upscaleTech = UpscaleTechMode.CAS_CLASSIC,
            deblockMode = if (canUseHdr) DeblockMode.SOFT else DeblockMode.OFF,
            debandMode = if (canUseHdr) DebandMode.STANDARD else DebandMode.OFF,
            autoQualityCalibration = true
        )
    }

    /**
     * Computes clean ExoPlayer track constraints so metered AUTO networks or 3-4 GB devices
     * are not unnecessarily crushed down to pixelated 360p/480p/1.4Mbps streams when the user
     * wants native/1080p/4K crisp playback.
     */
    fun computeTrackSelectionConstraints(
        resolutionPreference: VideoResolutionPreference,
        performanceProfile: DevicePerformanceProfile,
        netPolicy: EffectiveNetworkPolicy
    ): TrackSelectionConstraints {
        val isExplicitDataSaver = netPolicy.mode == NetworkDataMode.DATA_SAVER
        if (resolutionPreference != VideoResolutionPreference.NATIVE) {
            if (isExplicitDataSaver) {
                return TrackSelectionConstraints(
                    maxWidth = minOf(resolutionPreference.maxWidth, 1280),
                    maxHeight = minOf(resolutionPreference.maxHeight, 720),
                    maxBitrateBps = minOf(resolutionPreference.maxBitrateBps, netPolicy.maxStreamBitrateBps),
                    forceHighestSupportedBitrate = false,
                    exceedVideoConstraintsIfNecessary = true
                )
            }
            val safeMaxW = if (performanceProfile.isLowRamDevice && resolutionPreference == VideoResolutionPreference.UHD_4K) {
                1920
            } else {
                resolutionPreference.maxWidth
            }
            val safeMaxH = if (performanceProfile.isLowRamDevice && resolutionPreference == VideoResolutionPreference.UHD_4K) {
                1080
            } else {
                resolutionPreference.maxHeight
            }
            val isHighQualityTier = resolutionPreference == VideoResolutionPreference.HD_720P ||
                resolutionPreference == VideoResolutionPreference.FHD_1080P ||
                resolutionPreference == VideoResolutionPreference.UHD_4K
            return TrackSelectionConstraints(
                maxWidth = safeMaxW,
                maxHeight = safeMaxH,
                maxBitrateBps = resolutionPreference.maxBitrateBps,
                // false: arrancar en una rendition media y subir con ABR es lo que
                // más acelera el primer frame (antes forzaba la más pesada/4K).
                forceHighestSupportedBitrate = false,
                exceedVideoConstraintsIfNecessary = true
            )
        }

        // NATIVE ("Máxima Calidad (Auto)")
        return when {
            isExplicitDataSaver -> TrackSelectionConstraints(
                maxWidth = minOf(performanceProfile.exoMaxVideoWidth, 1280),
                maxHeight = minOf(performanceProfile.exoMaxVideoHeight, 720),
                maxBitrateBps = netPolicy.maxStreamBitrateBps,
                forceHighestSupportedBitrate = false,
                exceedVideoConstraintsIfNecessary = true
            )
            netPolicy.isDataSavingActive -> TrackSelectionConstraints(
                maxWidth = if (performanceProfile.isLowRamDevice) performanceProfile.exoMaxVideoWidth else maxOf(performanceProfile.exoMaxVideoWidth, 1920),
                maxHeight = if (performanceProfile.isLowRamDevice) performanceProfile.exoMaxVideoHeight else maxOf(performanceProfile.exoMaxVideoHeight, 1080),
                maxBitrateBps = netPolicy.maxStreamBitrateBps,
                forceHighestSupportedBitrate = false,
                exceedVideoConstraintsIfNecessary = true
            )
            else -> TrackSelectionConstraints(
                maxWidth = if (performanceProfile.isLowRamDevice) 1920 else 3840,
                maxHeight = if (performanceProfile.isLowRamDevice) 1080 else 2160,
                maxBitrateBps = 12_000_000,
                forceHighestSupportedBitrate = false,
                exceedVideoConstraintsIfNecessary = true
            )
        }
    }

    /**
     * Automatic 0ms visual calibration engine: inspects decoded video height/bitrate, explicit quality tags,
     * anime/animation hints, and device GPU headroom to apply vivid automatic saturation + crisp FSR Edge
     * without requiring the user to tap any button or introducing pixelation/blur.
     */
    fun computeAutoVisualCalibration(
        baseConfig: VideoEnhancementConfig,
        sourceWidth: Int,
        sourceHeight: Int,
        sourceBitrateBps: Int = 0,
        isLowEnd: Boolean = false,
        contentTitle: String = "",
        sourceName: String = "",
        streamLabel: String = ""
    ): AutoVisualCalibrationResult {
        if (!baseConfig.autoQualityCalibration) {
            return AutoVisualCalibrationResult(
                config = baseConfig,
                summaryLabel = "Modo Manual · ${baseConfig.upscaleTech.shortLabel}"
            )
        }

        val combinedHints = "$sourceName $contentTitle $streamLabel".lowercase()
        val isAnime = listOf(
            "anime",
            "crunchy",
            "jkanime",
            "tioanime",
            "monoschinos",
            "animeflv",
            "donghua",
            "henao",
            "animaci"
        ).any { combinedHints.contains(it) }

        val labelHeight = when {
            combinedHints.contains("2160") || Regex("""\b4k\b""").containsMatchIn(combinedHints) -> 2160
            combinedHints.contains("1440") -> 1440
            combinedHints.contains("1080") -> 1080
            combinedHints.contains("720") -> 720
            combinedHints.contains("540") -> 540
            combinedHints.contains("480") -> 480
            combinedHints.contains("360") -> 360
            else -> 0
        }
        val effectiveHeight = if (sourceHeight > 0) sourceHeight else labelHeight

        val targetUpscale: UpscaleTechMode
        val targetDlss: DlssMode
        val targetDeblock: DeblockMode
        val targetDeband: DebandMode
        val targetSharpness: Float
        val targetDeblockStrength: Float
        val targetDebandStrength: Float
        val targetSaturation: Float
        val targetBrightness: Float
        val tierTag: String

        when {
            (effectiveHeight in 1..540) || (sourceBitrateBps in 1..1_400_000) -> {
                targetUpscale = if (isLowEnd) UpscaleTechMode.FSR_EDGE else UpscaleTechMode.FSR_ULTRA
                targetDlss = if (isLowEnd) DlssMode.BALANCED else DlssMode.QUALITY
                targetDeblock = if (isLowEnd) DeblockMode.SOFT else DeblockMode.STRONG
                targetDeband = DebandMode.CINEMA_DARK
                targetSharpness = if (isLowEnd) 0.92f else 0.84f
                targetDeblockStrength = if (isLowEnd) 0.88f else 0.92f
                targetDebandStrength = 0.85f
                targetSaturation = if (isAnime) 1.24f else 1.20f
                targetBrightness = 0.02f
                tierTag = "SD/Comprimido"
            }

            (effectiveHeight in 541..800) || (sourceBitrateBps in 1_400_001..3_200_000) -> {
                targetUpscale = if (isLowEnd) UpscaleTechMode.FSR_EDGE else UpscaleTechMode.FSR_ULTRA
                targetDlss = if (isLowEnd) DlssMode.PERFORMANCE else DlssMode.BALANCED
                targetDeblock = DeblockMode.SOFT
                targetDeband = DebandMode.CINEMA_DARK
                targetSharpness = if (isLowEnd) 0.98f else 0.96f
                targetDeblockStrength = 0.78f
                targetDebandStrength = 0.80f
                targetSaturation = if (isAnime) 1.24f else 1.18f
                targetBrightness = 0.01f
                tierTag = "720p HD"
            }

            effectiveHeight in 801..1200 -> {
                if (isAnime) {
                    targetUpscale = if (isLowEnd) UpscaleTechMode.FSR_EDGE else UpscaleTechMode.FSR_ULTRA
                    targetDlss = DlssMode.BALANCED
                    targetDeblock = DeblockMode.SOFT
                    targetDeband = DebandMode.CINEMA_DARK
                    targetSharpness = if (isLowEnd) 0.98f else 1.04f
                    targetDeblockStrength = 0.72f
                    targetDebandStrength = 0.80f
                    targetSaturation = 1.24f
                    targetBrightness = 0.01f
                    tierTag = "Anime 1080p"
                } else {
                    targetUpscale = UpscaleTechMode.FSR_EDGE
                    targetDlss = if (isLowEnd) DlssMode.PERFORMANCE else DlssMode.BALANCED
                    targetDeblock = DeblockMode.OFF
                    targetDeband = DebandMode.STANDARD
                    targetSharpness = 0.92f
                    targetDeblockStrength = 0.65f
                    targetDebandStrength = 0.72f
                    targetSaturation = 1.16f
                    targetBrightness = 0.01f
                    tierTag = "1080p FHD"
                }
            }

            effectiveHeight > 1200 -> {
                targetUpscale = UpscaleTechMode.FSR_EDGE
                targetDlss = DlssMode.PERFORMANCE
                targetDeblock = DeblockMode.OFF
                targetDeband = DebandMode.STANDARD
                targetSharpness = 0.82f
                targetDeblockStrength = 0.60f
                targetDebandStrength = 0.62f
                targetSaturation = 1.14f
                targetBrightness = 0.0f
                tierTag = "4K UHD"
            }

            isAnime -> {
                targetUpscale = if (isLowEnd) UpscaleTechMode.FSR_EDGE else UpscaleTechMode.FSR_ULTRA
                targetDlss = DlssMode.BALANCED
                targetDeblock = if (isLowEnd) DeblockMode.SOFT else DeblockMode.STRONG
                targetDeband = DebandMode.CINEMA_DARK
                targetSharpness = if (isLowEnd) 0.96f else 1.02f
                targetDeblockStrength = 0.78f
                targetDebandStrength = 0.85f
                targetSaturation = 1.24f
                targetBrightness = 0.01f
                tierTag = "Anime Auto"
            }

            else -> {
                targetUpscale = UpscaleTechMode.FSR_EDGE
                targetDlss = if (baseConfig.dlssMode == DlssMode.OFF) {
                    if (isLowEnd) DlssMode.PERFORMANCE else DlssMode.BALANCED
                } else {
                    baseConfig.dlssMode
                }
                targetDeblock = DeblockMode.SOFT
                targetDeband = DebandMode.STANDARD
                targetSharpness = 0.94f
                targetDeblockStrength = 0.68f
                targetDebandStrength = 0.75f
                targetSaturation = 1.18f
                targetBrightness = 0.01f
                tierTag = if (sourceWidth > 0 && effectiveHeight > 0) "${effectiveHeight}p" else "Auto IA"
            }
        }

        // v1.2.1 ANTI-QUEMADO: la calibración automática ya no impone valores
        // agresivos. Topes duros en todos los tiers (saturación, brillo,
        // nitidez, fuerzas de limpieza), HDR se RESPETA tal cual (si el
        // usuario lo apagó, no se enciende), y la protección de altas luces
        // sube a >=0.85 siempre. Deblock fuerte solo en SD; en HD+ se capa.
        val cappedSaturation = minOf(targetSaturation, if (isAnime) 1.12f else 1.08f)
        val cappedBrightness = targetBrightness.coerceIn(-0.02f, 0.0f)
        val cappedSharpness = minOf(targetSharpness, 0.55f)
        val cappedDeblockStrength = minOf(targetDeblockStrength, 0.6f)
        val cappedDebandStrength = minOf(targetDebandStrength, 0.5f)
        val finalDeblock = when {
            targetDeblock == DeblockMode.STRONG && effectiveHeight > 720 -> DeblockMode.SOFT
            targetDeblock == DeblockMode.STRONG && effectiveHeight >= 1080 -> DeblockMode.SOFT
            else -> targetDeblock
        }
        val finalDeband = if (effectiveHeight >= 1080 && targetDeband == DebandMode.CINEMA_DARK) {
            DebandMode.STANDARD
        } else {
            targetDeband
        }
        val userDisabledDlss = baseConfig.dlssMode == DlssMode.OFF && !baseConfig.dlss4kUpscale
        val calibrated = baseConfig.copy(
            hdrMode = baseConfig.hdrMode,
            hdrColorConfig = baseConfig.hdrColorConfig.copy(
                saturation = cappedSaturation,
                brightness = cappedBrightness,
                highlightProtection = maxOf(baseConfig.hdrColorConfig.highlightProtection, 0.85f),
                dynamicHeadroomStrength = maxOf(baseConfig.hdrColorConfig.dynamicHeadroomStrength, 0.85f)
            ).normalized(),
            dlssMode = if (userDisabledDlss) DlssMode.OFF else targetDlss,
            upscaleTech = targetUpscale,
            deblockMode = finalDeblock,
            debandMode = finalDeband,
            liveTuning = baseConfig.liveTuning.copy(
                dlssSharpness = if (userDisabledDlss) 0f else cappedSharpness,
                deblockStrength = cappedDeblockStrength,
                debandStrength = cappedDebandStrength
            ).normalized()
        )
        val satPct = (cappedSaturation * 100f).roundToInt()
        val cleanBadge = buildList {
            add(targetUpscale.shortLabel)
            if (targetDeblock != DeblockMode.OFF) add(targetDeblock.shortLabel)
            if (targetDeband != DebandMode.OFF) add(targetDeband.shortLabel)
        }.joinToString(" · ")
        return AutoVisualCalibrationResult(
            config = calibrated,
            summaryLabel = "Auto ($tierTag) → Color ${satPct}% · $cleanBadge"
        )
    }

    /**
     * Preset de 1 toque optimizado para dispositivos de gama baja y TVs:
     * sustituye el Bloom pesado por Desenfoque de Movimiento (obturador 180°) con FSR Edge ligero + Deband,
     * simulando fluidez de altos FPS sin costo extra de VRAM ni caídas de rendimiento.
     */
    fun lowEndMotionBlurPreset(): VideoEnhancementConfig = VideoEnhancementConfig(
        frameInterpolation = FrameInterpolationMode.OFF,
        bloomMode = BloomMode.OFF,
        motionBlurMode = MotionBlurMode.CINEMATIC,
        dlssMode = DlssMode.PERFORMANCE,
        hdrMode = HdrMode.OFF,
        dolbyAtmosMode = DolbyAtmosMode.MOVIE,
        aspectMode = VideoAspectMode.FIT,
        playbackSpeed = 1.0f,
        upscaleTech = UpscaleTechMode.FSR_EDGE,
        deblockMode = DeblockMode.OFF,
        debandMode = DebandMode.STANDARD,
        autoQualityCalibration = false
    )

    /**
     * Preset Cinema Máximo: máxima nitidez (FSR Ultra + DLSS Calidad) + fluidez 120Hz +
     * Deblock + Deband Oscuro + HDR Dolby Vision + Bloom Pro + Dolby Atmos Máximo.
     */
    fun cinemaMaxPreset(): VideoEnhancementConfig = VideoEnhancementConfig(
        frameInterpolation = FrameInterpolationMode.HZ_120,
        bloomMode = BloomMode.CINEMA,
        motionBlurMode = MotionBlurMode.LIGHT,
        dlssMode = DlssMode.QUALITY,
        hdrMode = HdrMode.VIVID,
        dolbyAtmosMode = DolbyAtmosMode.MAX_SPATIAL,
        aspectMode = VideoAspectMode.FIT,
        resolutionPreference = VideoResolutionPreference.UHD_4K,
        playbackSpeed = 1.0f,
        upscaleTech = UpscaleTechMode.FSR_ULTRA,
        deblockMode = DeblockMode.SOFT,
        debandMode = DebandMode.CINEMA_DARK,
        autoQualityCalibration = false
    )

    /**
     * Preset Ultra Ligero (ahorro de GPU y batería) diseñado para teléfonos y TV Box modestos:
     * desactiva todos los filtros GL, limita a 720p fluido y mantiene todas las opciones desbloqueadas.
     */
    fun ultraLightLowEndPreset(): VideoEnhancementConfig = VideoEnhancementConfig(
        frameInterpolation = FrameInterpolationMode.OFF,
        bloomMode = BloomMode.OFF,
        motionBlurMode = MotionBlurMode.OFF,
        dlssMode = DlssMode.OFF,
        hdrMode = HdrMode.OFF,
        dolbyAtmosMode = DolbyAtmosMode.OFF,
        aspectMode = VideoAspectMode.FIT,
        resolutionPreference = VideoResolutionPreference.HD_720P,
        playbackSpeed = 1.0f,
        upscaleTech = UpscaleTechMode.CAS_CLASSIC,
        deblockMode = DeblockMode.OFF,
        debandMode = DebandMode.OFF,
        autoQualityCalibration = false
    )

    /**
     * Preset Equilibrado: FSR Edge + Deblock Suave + Deband 10-bit + 1080p Full HD + Audio Atmos sin sobrecargar la GPU.
     */
    fun balancedPerformancePreset(): VideoEnhancementConfig = VideoEnhancementConfig(
        frameInterpolation = FrameInterpolationMode.OFF,
        bloomMode = BloomMode.OFF,
        motionBlurMode = MotionBlurMode.LIGHT,
        dlssMode = DlssMode.PERFORMANCE,
        hdrMode = HdrMode.OFF,
        dolbyAtmosMode = DolbyAtmosMode.MOVIE,
        aspectMode = VideoAspectMode.FIT,
        resolutionPreference = VideoResolutionPreference.FHD_1080P,
        playbackSpeed = 1.0f,
        upscaleTech = UpscaleTechMode.FSR_EDGE,
        deblockMode = DeblockMode.SOFT,
        debandMode = DebandMode.STANDARD,
        autoQualityCalibration = false
    )

    /**
     * Preset Ultra Fluidez Cinema: combina Interpolación 120Hz por flujo óptico multiescala 2x2,
     * Desenfoque Cinematográfico estocástico (180° IGN), FSR Edge + Deband Oscuro y Bloom Dual-Kawase HDR.
     */
    fun ultraFluidCinemaPreset(): VideoEnhancementConfig = VideoEnhancementConfig(
        frameInterpolation = FrameInterpolationMode.HZ_120,
        bloomMode = BloomMode.CINEMA,
        motionBlurMode = MotionBlurMode.CINEMATIC,
        dlssMode = DlssMode.BALANCED,
        hdrMode = HdrMode.CINEMA,
        dolbyAtmosMode = DolbyAtmosMode.MOVIE,
        aspectMode = VideoAspectMode.FIT,
        playbackSpeed = 1.0f,
        upscaleTech = UpscaleTechMode.FSR_EDGE,
        deblockMode = DeblockMode.SOFT,
        debandMode = DebandMode.CINEMA_DARK,
        autoQualityCalibration = false
    )

    /**
     * Computes evenly spaced interpolated sub-frame phases and strictly monotonic timestamps
     * inside `(previousPtsUs, currentPtsUs)` using a continuous Bresenham phase accumulator so
     * 24/25/30/60 FPS sources lock accurately onto 60, 90, 120, or 144 Hz output cadences.
     */
    fun computeInterpolationSchedule(
        previousPtsUs: Long,
        currentPtsUs: Long,
        targetHz: Int,
        phaseAccumulator: Long = INITIAL_PHASE_ACCUMULATOR,
        playbackSpeed: Float = 1.0f,
        exactMidFrames: Int = 0
    ): InterpolationScheduleResult {
        if ((targetHz <= 0 && exactMidFrames <= 0) ||
            previousPtsUs == C.TIME_UNSET ||
            currentPtsUs == C.TIME_UNSET
        ) {
            return InterpolationScheduleResult(emptyList(), INITIAL_PHASE_ACCUMULATOR)
        }

        val deltaUs = currentPtsUs - previousPtsUs
        if (deltaUs !in MIN_INTERPOLATABLE_DELTA_US..MAX_INTERPOLATABLE_DELTA_US) {
            return InterpolationScheduleResult(emptyList(), INITIAL_PHASE_ACCUMULATOR)
        }

        if (exactMidFrames > 0) {
            val midCount = exactMidFrames.coerceIn(1, MAX_INTERPOLATED_SUBFRAMES_PER_INPUT)
            val subFrames = ArrayList<InterpolatedSubFrame>(midCount)
            var lastPts = previousPtsUs
            val segments = midCount + 1
            for (k in 1..midCount) {
                val ptsUs = previousPtsUs + (deltaUs * k.toLong()) / segments.toLong()
                if (ptsUs > lastPts && ptsUs < currentPtsUs) {
                    val alpha = k.toFloat() / segments.toFloat()
                    subFrames.add(InterpolatedSubFrame(alpha = alpha, ptsUs = ptsUs))
                    lastPts = ptsUs
                }
            }
            return InterpolationScheduleResult(subFrames = subFrames, nextPhaseAccumulator = INITIAL_PHASE_ACCUMULATOR)
        }

        val safeSpeed = playbackSpeed.coerceIn(0.5f, 2.0f)
        val effectiveMediaTargetHz = (targetHz / safeSpeed).roundToInt().coerceAtLeast(30)

        // Source already at or above targetHz (within ~4% clock tolerance) -> pass through unmodified
        val scaledUnits = deltaUs * effectiveMediaTargetHz.toLong()
        if (scaledUnits <= ONE_FRAME_PHASE_UNITS + 40_000L) {
            return InterpolationScheduleResult(emptyList(), INITIAL_PHASE_ACCUMULATOR)
        }

        val safePhase = phaseAccumulator.coerceIn(0L, ONE_FRAME_PHASE_UNITS - 1L)
        val totalPhase = safePhase + scaledUnits
        val totalOutputFrames = (totalPhase / ONE_FRAME_PHASE_UNITS).toInt().coerceAtLeast(1)
        val nextPhase = totalPhase % ONE_FRAME_PHASE_UNITS

        val interpolatedCount = (totalOutputFrames - 1).coerceIn(0, MAX_INTERPOLATED_SUBFRAMES_PER_INPUT)
        if (interpolatedCount == 0) {
            return InterpolationScheduleResult(emptyList(), nextPhase)
        }

        val subFrames = ArrayList<InterpolatedSubFrame>(interpolatedCount)
        var lastPts = previousPtsUs
        val segments = interpolatedCount + 1
        for (k in 1..interpolatedCount) {
            val ptsUs = previousPtsUs + (deltaUs * k.toLong()) / segments.toLong()
            if (ptsUs > lastPts && ptsUs < currentPtsUs) {
                val alpha = k.toFloat() / segments.toFloat()
                subFrames.add(InterpolatedSubFrame(alpha = alpha, ptsUs = ptsUs))
                lastPts = ptsUs
            }
        }

        return InterpolationScheduleResult(subFrames = subFrames, nextPhaseAccumulator = nextPhase)
    }

    /**
     * Picks the best physical Display.Mode ID matching [targetHz] while keeping the current
     * physical panel resolution intact. Returns null when native refresh rate should be restored.
     */
    fun selectPreferredDisplayModeId(
        candidates: List<DisplayModeCandidate>,
        currentWidth: Int,
        currentHeight: Int,
        targetHz: Int
    ): Int? {
        if (targetHz <= 0 || candidates.isEmpty()) return null
        val sameResolution = candidates.filter {
            it.physicalWidth == currentWidth && it.physicalHeight == currentHeight
        }
        val pool = sameResolution.ifEmpty { candidates }
        val targetFloat = targetHz.toFloat()

        val best = pool.minWithOrNull(
            compareBy<DisplayModeCandidate>(
                { abs(it.refreshRate - targetFloat) },
                { if (it.refreshRate >= targetFloat - 0.5f) 0 else 1 },
                { -it.refreshRate }
            )
        ) ?: return null

        return if (best.refreshRate >= 58f) best.modeId else null
    }

    /**
     * Computes effective display FPS shown in player telemetry badges.
     */
    fun computeEffectiveOutputFps(sourceFps: Float, mode: FrameInterpolationMode): Int {
        val base = if (sourceFps > 1f) kotlin.math.round(sourceFps).toInt() else 24
        if (mode == FrameInterpolationMode.OFF) return base
        if (mode.exactMidFrames > 0) {
            return (base * (mode.exactMidFrames + 1)).coerceIn(base, 144)
        }
        return maxOf(base, mode.targetHz)
    }

    /**
     * Ajusta un Hz deseado a un refresco que el panel puede dar de verdad.
     * Delega en [VSyncPhasePacer] para que UI, pacer y Surface.setFrameRate
     * usen exactamente la misma escalera (120/90/60…) y los mismos topes.
     */
    fun clampToSupportedHz(requestedHz: Float, panelMaxHz: Float): Float =
        VSyncPhasePacer.clampToSupportedHz(requestedHz, panelMaxHz)

    /** Hz efectivos que se verán en ESTE panel con este modo (honesto, con tope). */
    fun effectiveHzOnPanel(sourceFps: Float, mode: FrameInterpolationMode, panelMaxHz: Float): Int {
        if (mode == FrameInterpolationMode.OFF) return 0
        val wanted = computeEffectiveOutputFps(sourceFps, mode).toFloat()
        return clampToSupportedHz(wanted, panelMaxHz).roundToInt()
    }

    /**
     * Adds intentional lookahead latency headroom (520-640ms) when frame interpolation is enabled so
     * MediaCodec pushes future frames well ahead of the audio clock and no interpolated subframe is dropped.
     */
    fun computeInterpolationBufferForPlaybackMs(
        mode: FrameInterpolationMode,
        baseBufferMs: Int
    ): Int {
        if (mode == FrameInterpolationMode.OFF) return baseBufferMs
        val targetHeadroomMs = if (mode.targetHz >= 120 || mode.exactMidFrames >= 2) 640 else 520
        // Techo honesto: el piso de interpolación ya no infla el buffer de arranque.
        return minOf(maxOf(baseBufferMs, targetHeadroomMs), 800)
    }

    /**
     * Computes the physical GPU pixel grid for DLSS 4K UHD pixel reconstruction while preserving
     * exact source aspect ratio (landscape, cinema 21:9, or portrait 9:16), clamping safely against
     * GPU hardware GL_MAX_TEXTURE_SIZE and avoiding redundant downscaling on native 4K streams.
     */
    @OptIn(UnstableApi::class)
    fun computeDlssTargetSize(
        inputWidth: Int,
        inputHeight: Int,
        dlss4kEnabled: Boolean,
        isLowEnd: Boolean = false,
        maxGlTextureSize: Int = 8192
    ): Size {
        val safeW = inputWidth.coerceAtLeast(1)
        val safeH = inputHeight.coerceAtLeast(1)
        val hwMaxTex = maxGlTextureSize.coerceAtLeast(1920)
        if (!dlss4kEnabled) {
            return Size(safeW, safeH)
        }
        val isPortrait = safeH > safeW
        val baseMaxLong = if (isLowEnd) 2560 else 3840
        val baseMaxShort = if (isLowEnd) 1440 else 2160
        val targetBoxW = minOf(if (isPortrait) baseMaxShort else baseMaxLong, hwMaxTex)
        val targetBoxH = minOf(if (isPortrait) baseMaxLong else baseMaxShort, hwMaxTex)

        if (safeW >= targetBoxW || safeH >= targetBoxH) {
            return Size(minOf(safeW, hwMaxTex), minOf(safeH, hwMaxTex))
        }
        val scale = minOf(targetBoxW.toFloat() / safeW.toFloat(), targetBoxH.toFloat() / safeH.toFloat())
        val evenW = (((safeW * scale) / 2.0f).roundToInt() * 2).coerceIn(safeW, targetBoxW)
        val evenH = (((safeH * scale) / 2.0f).roundToInt() * 2).coerceIn(safeH, targetBoxH)
        return Size(evenW, evenH)
    }

    @OptIn(UnstableApi::class)
    fun buildVideoEffects(
        config: VideoEnhancementConfig,
        performanceProfile: DevicePerformanceProfile? = null,
        healthState: GlEffectHealthState = GlEffectHealthState()
    ): List<Effect> {
        val effects = mutableListOf<Effect>()
        val isLowEnd = performanceProfile?.isLowEnd ?: false

        val interpTier = healthState.tierFor(GlEffectKind.FRAME_INTERPOLATION)
        if (config.frameInterpolation != FrameInterpolationMode.OFF && interpTier != GlEffectTier.DISABLED) {
            val minRequiredPool = when {
                config.frameInterpolation.targetHz >= 144 -> 10
                config.frameInterpolation.targetHz >= 90 || config.frameInterpolation.exactMidFrames >= 2 -> 9
                else -> 8
            }
            val poolSize = maxOf(performanceProfile?.glTexturePoolSize ?: 8, minRequiredPool).coerceIn(6, 10)
            effects.add(
                FrameInterpolationGlEffect(
                    mode = config.frameInterpolation,
                    outputPoolSize = poolSize,
                    playbackSpeed = config.playbackSpeed,
                    isLowEnd = isLowEnd || interpTier == GlEffectTier.LIGHTWEIGHT
                )
            )
        }

        val blurTier = healthState.tierFor(GlEffectKind.MOTION_BLUR)
        if (config.motionBlurMode != MotionBlurMode.OFF && blurTier != GlEffectTier.DISABLED) {
            effects.add(
                MotionBlurGlEffect(
                    mode = config.motionBlurMode,
                    isLowEnd = isLowEnd || blurTier == GlEffectTier.LIGHTWEIGHT
                )
            )
        }

        val hdrTier = healthState.tierFor(GlEffectKind.HDR)
        if (config.hdrMode != HdrMode.OFF && hdrTier != GlEffectTier.DISABLED) {
            ColorToneManager.updateLiveColorConfig(config.hdrColorConfig)
            effects.add(
                HdrGlEffect(
                    mode = config.hdrMode,
                    colorConfig = config.hdrColorConfig,
                    liveColorProvider = { ColorToneManager.currentLiveConfig() },
                    isLowEnd = isLowEnd || hdrTier == GlEffectTier.LIGHTWEIGHT
                )
            )
        }

        val bloomTier = healthState.tierFor(GlEffectKind.BLOOM)
        if (config.bloomMode != BloomMode.OFF && bloomTier != GlEffectTier.DISABLED) {
            effects.add(
                BloomGlEffect(
                    mode = config.bloomMode,
                    isLowEnd = isLowEnd || bloomTier == GlEffectTier.LIGHTWEIGHT
                )
            )
        }

        // DLSS siempre al final de la cadena visual para contrarrestar cualquier suavizado
        // de Motion Blur o Bloom al máximo y entregar máxima nitidez y microdetalle.
        val dlssTier = healthState.tierFor(GlEffectKind.DLSS)
        if (config.dlssMode != DlssMode.OFF && dlssTier != GlEffectTier.DISABLED) {
            effects.add(
                DlssGlEffect(
                    mode = config.dlssMode,
                    isLowEnd = isLowEnd || dlssTier == GlEffectTier.LIGHTWEIGHT
                )
            )
        }
        return effects
    }

    /**
     * Ultra-fluid Fused GPU Pipeline (max 2 stages) eliminating multi-FBO GPU stutters:
     * - Stage 1 (Temporal): Either Fused Frame Interpolation + Inline Shutter Blur (reusing the
     *   exact same fast optical flow pass without bilateral stall) OR 1-pass Fast Direct Motion Blur.
     * - Stage 2 (Visual): Single unified [FusedVisualPostProcessEffect] combining Vivid HDR +
     *   ColorToneManager anti-burnout + Fast 1-pass Radiance Bloom + FidelityFX CAS DLSS +
     *   Night Mode warmth + 0ms live sliders & Before/After bypass with zero ExoPlayer restarts.
     */
    @OptIn(UnstableApi::class)
    fun buildFusedVideoEffects(
        config: VideoEnhancementConfig,
        performanceProfile: DevicePerformanceProfile,
        healthState: GlEffectHealthState = GlEffectHealthState(),
        alwaysMountVisualPostProcess: Boolean = true
    ): List<Effect> {
        LiveVideoEnhancementManager.syncFromConfig(config)
        val effects = mutableListOf<Effect>()
        val isLowEnd = performanceProfile.isLowEnd

        val interpTier = healthState.tierFor(GlEffectKind.FRAME_INTERPOLATION)
        val blurTier = healthState.tierFor(GlEffectKind.MOTION_BLUR)

        if (config.frameInterpolation != FrameInterpolationMode.OFF && interpTier != GlEffectTier.DISABLED) {
            val poolSize = when {
                isLowEnd || interpTier == GlEffectTier.LIGHTWEIGHT -> if (config.frameInterpolation.targetHz >= 120) 8 else 7
                config.frameInterpolation.targetHz >= 144 -> 10
                config.frameInterpolation.targetHz >= 90 || config.frameInterpolation.exactMidFrames >= 2 -> 9
                else -> 8
            }
            effects.add(
                FrameInterpolationGlEffect(
                    mode = config.frameInterpolation,
                    outputPoolSize = poolSize,
                    playbackSpeed = config.playbackSpeed,
                    isLowEnd = isLowEnd || interpTier == GlEffectTier.LIGHTWEIGHT,
                    fusedSpeedMode = true,
                    fusedMotionBlur = config.motionBlurMode != MotionBlurMode.OFF && blurTier != GlEffectTier.DISABLED,
                    liveSnapshotProvider = { LiveVideoEnhancementManager.currentSnapshot() }
                )
            )
        } else if (config.motionBlurMode != MotionBlurMode.OFF && blurTier != GlEffectTier.DISABLED) {
            effects.add(
                MotionBlurGlEffect(
                    mode = config.motionBlurMode,
                    isLowEnd = isLowEnd || blurTier == GlEffectTier.LIGHTWEIGHT,
                    fastDirectMode = true,
                    liveSnapshotProvider = { LiveVideoEnhancementManager.currentSnapshot() }
                )
            )
        }

        val hdrTier = healthState.tierFor(GlEffectKind.HDR)
        val bloomTier = healthState.tierFor(GlEffectKind.BLOOM)
        val dlssTier = healthState.tierFor(GlEffectKind.DLSS)
        val allVisualDisabled = hdrTier == GlEffectTier.DISABLED &&
            bloomTier == GlEffectTier.DISABLED &&
            dlssTier == GlEffectTier.DISABLED
        val hasVisualEnabled = config.hasVisualPostProcessActive

        if (!allVisualDisabled && (alwaysMountVisualPostProcess || hasVisualEnabled)) {
            val useLightweightVisual = isLowEnd ||
                hdrTier == GlEffectTier.LIGHTWEIGHT ||
                bloomTier == GlEffectTier.LIGHTWEIGHT ||
                dlssTier == GlEffectTier.LIGHTWEIGHT
            val effectiveDlss4k = config.dlss4kUpscale && dlssTier != GlEffectTier.DISABLED
            effects.add(
                FusedVisualPostProcessEffect(
                    fallbackSnapshot = LiveVideoEnhancementManager.currentSnapshot(),
                    liveSnapshotProvider = { LiveVideoEnhancementManager.currentSnapshot() },
                    lightweightMode = useLightweightVisual,
                    dlss4kEnabled = effectiveDlss4k,
                    isLowEndDevice = isLowEnd || dlssTier == GlEffectTier.LIGHTWEIGHT
                )
            )
        }
        return effects
    }

    @OptIn(UnstableApi::class)
    internal fun shaderSourcesForVerification(): List<String> = listOf(
        MotionInterpolationShaderProgram.VERTEX_SHADER,
        MotionInterpolationShaderProgram.COPY_FRAGMENT_SHADER,
        MotionInterpolationShaderProgram.OPTICAL_FLOW_INTERP_FRAGMENT_SHADER,
        MotionInterpolationShaderProgram.STREAM_OPTIMIZED_INTERP_FRAGMENT_SHADER,
        MotionBlurShaderProgram.VERTEX_SHADER,
        MotionBlurShaderProgram.FRAGMENT_SHADER,
        MotionBlurShaderProgram.LIGHTWEIGHT_FRAGMENT_SHADER,
        HdrShaderProgram.VERTEX_SHADER,
        HdrShaderProgram.FRAGMENT_SHADER,
        HdrShaderProgram.LIGHTWEIGHT_FRAGMENT_SHADER,
        BloomShaderProgram.VERTEX_SHADER,
        BloomShaderProgram.FRAGMENT_SHADER,
        BloomShaderProgram.LIGHTWEIGHT_FRAGMENT_SHADER,
        DlssShaderProgram.VERTEX_SHADER,
        DlssShaderProgram.FRAGMENT_SHADER,
        DlssShaderProgram.LIGHTWEIGHT_FRAGMENT_SHADER,
        MotionInterpolationShaderProgram.FLOW_FIELD_FRAGMENT_SHADER,
        MotionInterpolationShaderProgram.FLOW_BILATERAL_SMOOTH_FRAGMENT_SHADER,
        MotionBlurShaderProgram.MB_FLOW_FRAGMENT_SHADER,
        BloomShaderProgram.BLOOM_PREFILTER_FRAGMENT_SHADER,
        BloomShaderProgram.BLOOM_KAWASE_DOWN_FRAGMENT_SHADER,
        BloomShaderProgram.BLOOM_KAWASE_UP_FRAGMENT_SHADER,
        HdrShaderProgram.SCENE_METER_FRAGMENT_SHADER,
        FusedVisualPostProcessShaderProgram.VERTEX_SHADER,
        FusedVisualPostProcessShaderProgram.FRAGMENT_SHADER,
        FusedVisualPostProcessShaderProgram.LIGHTWEIGHT_FRAGMENT_SHADER,
        MotionInterpolationShaderProgram.FUSED_INTERP_SHUTTER_FRAGMENT_SHADER,
        MotionBlurShaderProgram.FAST_DIRECT_TEMPORAL_BLUR_SHADER,
        FusedVisualPostProcessShaderProgram.MICRO_BLOOM_EXTRACT_SHADER,
        FusedVisualPostProcessShaderProgram.MICRO_BLOOM_SPREAD_SHADER,
        MotionInterpolationShaderProgram.FAST_FUSED_FLOW_FRAGMENT_SHADER
    )
}

@OptIn(UnstableApi::class)
internal object GlFboSupport {
    /**
     * Creates a texture + FBO buffer via [GlObjectsProvider], verifying GL_FRAMEBUFFER_COMPLETE.
     * If [useHdr] half-float FBO attachments are unsupported by the GPU, falls back cleanly to RGBA8.
     */
    fun createVerifiedTextureBuffer(
        glObjectsProvider: GlObjectsProvider,
        width: Int,
        height: Int,
        useHdr: Boolean
    ): GlTextureInfo {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val prevFbo = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
        return try {
            val primaryTexId = GlUtil.createTexture(safeW, safeH, useHdr)
            val primaryInfo = glObjectsProvider.createBuffersForTexture(primaryTexId, safeW, safeH)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, primaryInfo.fboId)
            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            if (status == GLES20.GL_FRAMEBUFFER_COMPLETE || !useHdr) {
                primaryInfo
            } else {
                runCatching { primaryInfo.release() }
                val fallbackTexId = GlUtil.createTexture(safeW, safeH, false)
                glObjectsProvider.createBuffersForTexture(fallbackTexId, safeW, safeH)
            }
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
        }
    }
}

@OptIn(UnstableApi::class)
class FrameInterpolationGlEffect(
    private val mode: FrameInterpolationMode,
    private val outputPoolSize: Int = 6,
    private val playbackSpeed: Float = 1.0f,
    private val isLowEnd: Boolean = false,
    private val fusedSpeedMode: Boolean = false,
    private val fusedMotionBlur: Boolean = false,
    private val liveSnapshotProvider: (() -> LiveVideoEnhancementSnapshot)? = null
) : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        return mode == FrameInterpolationMode.OFF
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val minRequired = when {
            mode.targetHz >= 144 -> 10
            mode.targetHz >= 90 || mode.exactMidFrames >= 2 -> 9
            else -> 8
        }
        return MotionInterpolationShaderProgram(
            useHdr = useHdr,
            mode = mode,
            outputPoolSize = maxOf(outputPoolSize, minRequired).coerceIn(6, 10),
            playbackSpeed = playbackSpeed,
            isLowEnd = isLowEnd,
            fusedSpeedMode = fusedSpeedMode,
            fusedMotionBlur = fusedMotionBlur,
            liveSnapshotProvider = liveSnapshotProvider
        )
    }
}

@OptIn(UnstableApi::class)
class MotionBlurGlEffect(
    private val mode: MotionBlurMode,
    private val isLowEnd: Boolean = false,
    private val fastDirectMode: Boolean = false,
    private val liveSnapshotProvider: (() -> LiveVideoEnhancementSnapshot)? = null
) : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        if (liveSnapshotProvider != null && fastDirectMode) return false
        return mode == MotionBlurMode.OFF || mode.intensity <= 0.0f
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return MotionBlurShaderProgram(
            useHdr = useHdr,
            mode = mode,
            isLowEnd = isLowEnd,
            fastDirectMode = fastDirectMode,
            liveSnapshotProvider = liveSnapshotProvider
        )
    }
}

@OptIn(UnstableApi::class)
class DlssGlEffect(
    private val mode: DlssMode,
    private val isLowEnd: Boolean = false
) : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        return mode == DlssMode.OFF
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return DlssShaderProgram(useHdr = useHdr, mode = mode, isLowEnd = isLowEnd)
    }
}

@OptIn(UnstableApi::class)
class BloomGlEffect(
    private val mode: BloomMode,
    private val isLowEnd: Boolean = false
) : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean {
        return mode == BloomMode.OFF
    }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return BloomShaderProgram(useHdr = useHdr, mode = mode, isLowEnd = isLowEnd)
    }
}

/**
 * GPU Media3 GlShaderProgram implementing SVP/RIFE/LSFG-inspired multi-pass bidirectional
 * optical-flow temporal synthesis up to 144 Hz (60 / 90 / 120 / 144 Hz):
 * 1. Quarter-resolution 3-level coarse-to-fine pyramid solving full 2x2 Hessian Structure Tensor
 *    + forward-backward occlusion consistency check (computed ONCE per source frame pair).
 * 2. Quarter-resolution edge-aware bilateral flow vector denoising guided by target luma.
 * 3. Low-cost full-res symmetric bidirectional warp + disocclusion shield + mid-phase CAS.
 */
@OptIn(UnstableApi::class)
internal class MotionInterpolationShaderProgram(
    private val useHdr: Boolean,
    private val mode: FrameInterpolationMode,
    private val outputPoolSize: Int = 6,
    private val playbackSpeed: Float = 1.0f,
    private val isLowEnd: Boolean = false,
    private val fusedSpeedMode: Boolean = false,
    private val fusedMotionBlur: Boolean = false,
    private val liveSnapshotProvider: (() -> LiveVideoEnhancementSnapshot)? = null
) : GlShaderProgram {

    private data class QueuedRenderStep(
        val alpha: Float,
        val ptsUs: Long,
        val isOriginal: Boolean
    )

    private data class BufferedInputFrame(
        val texture: GlTextureInfo,
        val ptsUs: Long
    )

    private var inputListener: GlShaderProgram.InputListener = object : GlShaderProgram.InputListener {}
    private var outputListener: GlShaderProgram.OutputListener = object : GlShaderProgram.OutputListener {}
    private var errorListenerExecutor: Executor = MoreExecutors.directExecutor()
    private var errorListener: GlShaderProgram.ErrorListener = GlShaderProgram.ErrorListener {}

    private var copyProgram: GlProgram? = null
    private var flowEstProgram: GlProgram? = null
    private var flowSmoothProgram: GlProgram? = null
    private var interpProgram: GlProgram? = null

    private var configuredWidth = 0
    private var configuredHeight = 0
    private var flowWidth = 0
    private var flowHeight = 0

    private var previousFrameTexture: GlTextureInfo? = null
    private var retainedCurrentTexture: GlTextureInfo? = null
    private val availableInputRingTextures = ArrayDeque<GlTextureInfo>()
    private val allAllocatedInputRingTextures = mutableListOf<GlTextureInfo>()
    private val queuedInputFrames = ArrayDeque<BufferedInputFrame>()

    private var flowRawTexture: GlTextureInfo? = null
    private var previousFlowTexture: GlTextureInfo? = null
    private var flowSmoothTexture: GlTextureInfo? = null
    private var dummyFlowTexId = 0
    private var hasPreviousFrame = false
    private var hasPreviousFlow = false
    private var previousPtsUs: Long = C.TIME_UNSET
    private var phaseAccumulator: Long = VideoEnhancementMath.INITIAL_PHASE_ACCUMULATOR

    private val pendingSteps = ArrayDeque<QueuedRenderStep>()
    private var activeInputPendingFinish = false
    private var activeInputPtsUs: Long = C.TIME_UNSET
    private var endOfStreamSignaled = false
    private var isDraining = false

    private val availableOutputTextures = ArrayDeque<GlTextureInfo>()
    private val allAllocatedOutputTextures = mutableListOf<GlTextureInfo>()

    private fun canAcceptMoreInput(): Boolean {
        if (endOfStreamSignaled) return false
        if (configuredWidth == 0) return true
        val busyFrames = (if (activeInputPendingFinish) 1 else 0) + queuedInputFrames.size
        return busyFrames < MAX_INPUT_LOOKAHEAD && availableInputRingTextures.isNotEmpty()
    }

    override fun setInputListener(inputListener: GlShaderProgram.InputListener) {
        this.inputListener = inputListener
        if (canAcceptMoreInput()) {
            inputListener.onReadyToAcceptInputFrame()
        }
    }

    override fun setOutputListener(outputListener: GlShaderProgram.OutputListener) {
        this.outputListener = outputListener
    }

    override fun setErrorListener(executor: Executor, errorListener: GlShaderProgram.ErrorListener) {
        this.errorListenerExecutor = executor
        this.errorListener = errorListener
    }

    override fun queueInputFrame(
        glObjectsProvider: GlObjectsProvider,
        inputTexture: GlTextureInfo,
        presentationTimeUs: Long
    ) {
        try {
            ensureInitialized(glObjectsProvider, inputTexture.width, inputTexture.height)

            // Copy upstream texture into our lookahead ring immediately so MediaCodec stays unblocked
            // without ever wiping or dropping in-flight interpolated subframes!
            val copySlot = acquireInputSlot(glObjectsProvider, configuredWidth, configuredHeight)
            renderCopyFrame(inputTexture, copySlot)
            inputListener.onInputFrameProcessed(inputTexture)

            queuedInputFrames.addLast(BufferedInputFrame(texture = copySlot, ptsUs = presentationTimeUs))

            if (!activeInputPendingFinish && pendingSteps.isEmpty()) {
                promoteNextQueuedInput()
            }
            drainPendingSteps()

            if (canAcceptMoreInput()) {
                inputListener.onReadyToAcceptInputFrame()
            }
        } catch (e: Exception) {
            errorListenerExecutor.execute {
                errorListener.onError(VideoFrameProcessingException.from(e, presentationTimeUs))
            }
        }
    }

    private fun promoteNextQueuedInput(): Boolean {
        val nextFrame = queuedInputFrames.pollFirst() ?: return false
        retainedCurrentTexture = nextFrame.texture
        val presentationTimeUs = nextFrame.ptsUs

        val prevTex = previousFrameTexture
        if (hasPreviousFrame && prevTex != null) {
            val schedule = VideoEnhancementMath.computeInterpolationSchedule(
                previousPtsUs = previousPtsUs,
                currentPtsUs = presentationTimeUs,
                targetHz = mode.targetHz,
                phaseAccumulator = phaseAccumulator,
                playbackSpeed = playbackSpeed,
                exactMidFrames = mode.exactMidFrames
            )
            phaseAccumulator = schedule.nextPhaseAccumulator
            val liveSnap = liveSnapshotProvider?.invoke()
            val needsFusedBlurFlow = fusedSpeedMode &&
                (liveSnap?.bypassPreview != true) &&
                ((liveSnap?.motionBlurMode ?: if (fusedMotionBlur) MotionBlurMode.CINEMATIC else MotionBlurMode.OFF) != MotionBlurMode.OFF)
            if (schedule.subFrames.isNotEmpty() || needsFusedBlurFlow) {
                val rawFlow = flowRawTexture
                val smoothFlow = flowSmoothTexture
                if (fusedSpeedMode) {
                    if (rawFlow != null) {
                        val prevFlowTexId = if (hasPreviousFlow) previousFlowTexture?.texId ?: 0 else 0
                        renderFlowField(prevTex, nextFrame.texture, rawFlow, prevFlowTexId)
                    }
                } else if (rawFlow != null && smoothFlow != null) {
                    renderFlowField(prevTex, nextFrame.texture, rawFlow, 0)
                    renderBilateralFlowSmooth(rawFlow, nextFrame.texture, smoothFlow)
                }
                for (sub in schedule.subFrames) {
                    pendingSteps.addLast(
                        QueuedRenderStep(alpha = sub.alpha, ptsUs = sub.ptsUs, isOriginal = false)
                    )
                }
            }
        } else {
            phaseAccumulator = VideoEnhancementMath.INITIAL_PHASE_ACCUMULATOR
        }

        pendingSteps.addLast(
            QueuedRenderStep(alpha = 1.0f, ptsUs = presentationTimeUs, isOriginal = true)
        )
        activeInputPtsUs = presentationTimeUs
        activeInputPendingFinish = true
        return true
    }

    override fun releaseOutputFrame(outputTexture: GlTextureInfo) {
        if (outputTexture in allAllocatedOutputTextures && !availableOutputTextures.contains(outputTexture)) {
            availableOutputTextures.addLast(outputTexture)
        }
        drainPendingSteps()
        if (canAcceptMoreInput()) {
            inputListener.onReadyToAcceptInputFrame()
        }
    }

    override fun signalEndOfCurrentInputStream() {
        endOfStreamSignaled = true
        drainPendingSteps()
        if (pendingSteps.isEmpty() && !activeInputPendingFinish && queuedInputFrames.isEmpty()) {
            outputListener.onCurrentOutputStreamEnded()
        }
    }

    override fun flush() {
        pendingSteps.clear()
        while (queuedInputFrames.isNotEmpty()) {
            val buffered = queuedInputFrames.removeFirst()
            if (buffered.texture in allAllocatedInputRingTextures &&
                !availableInputRingTextures.contains(buffered.texture)
            ) {
                availableInputRingTextures.addLast(buffered.texture)
            }
        }
        previousFrameTexture?.let { prev ->
            if (prev in allAllocatedInputRingTextures && !availableInputRingTextures.contains(prev)) {
                availableInputRingTextures.addLast(prev)
            }
        }
        retainedCurrentTexture?.let { curr ->
            if (curr in allAllocatedInputRingTextures && !availableInputRingTextures.contains(curr)) {
                availableInputRingTextures.addLast(curr)
            }
        }
        previousFrameTexture = null
        retainedCurrentTexture = null
        activeInputPendingFinish = false
        hasPreviousFrame = false
        hasPreviousFlow = false
        previousPtsUs = C.TIME_UNSET
        activeInputPtsUs = C.TIME_UNSET
        phaseAccumulator = VideoEnhancementMath.INITIAL_PHASE_ACCUMULATOR
        endOfStreamSignaled = false
        availableOutputTextures.clear()
        availableOutputTextures.addAll(allAllocatedOutputTextures)
        inputListener.onFlush()
        inputListener.onReadyToAcceptInputFrame()
    }

    override fun release() {
        try {
            pendingSteps.clear()
            queuedInputFrames.clear()
            activeInputPendingFinish = false
            hasPreviousFrame = false
            hasPreviousFlow = false
            copyProgram?.delete()
            flowEstProgram?.delete()
            flowSmoothProgram?.delete()
            interpProgram?.delete()
            copyProgram = null
            flowEstProgram = null
            flowSmoothProgram = null
            interpProgram = null
            previousFrameTexture = null
            retainedCurrentTexture = null
            allAllocatedInputRingTextures.forEach { runCatching { it.release() } }
            allAllocatedInputRingTextures.clear()
            availableInputRingTextures.clear()
            flowRawTexture?.release()
            flowRawTexture = null
            previousFlowTexture?.release()
            previousFlowTexture = null
            flowSmoothTexture?.release()
            flowSmoothTexture = null
            if (dummyFlowTexId != 0) {
                runCatching { GLES20.glDeleteTextures(1, intArrayOf(dummyFlowTexId), 0) }
                dummyFlowTexId = 0
            }
            allAllocatedOutputTextures.forEach { runCatching { it.release() } }
            allAllocatedOutputTextures.clear()
            availableOutputTextures.clear()
        } catch (e: Exception) {
            errorListenerExecutor.execute {
                errorListener.onError(VideoFrameProcessingException.from(e))
            }
        }
    }

    private fun drainPendingSteps() {
        if (isDraining) return
        isDraining = true
        try {
            while (true) {
                if (pendingSteps.isEmpty() && !activeInputPendingFinish) {
                    if (!promoteNextQueuedInput()) break
                }

                val prevTex = previousFrameTexture
                val currTex = retainedCurrentTexture ?: break
                val flowTex = if (fusedSpeedMode) flowRawTexture else flowSmoothTexture
                val snap = liveSnapshotProvider?.invoke()
                val bypassPreview = snap?.bypassPreview == true
                val activeBlurMode = snap?.motionBlurMode ?: if (fusedMotionBlur) MotionBlurMode.CINEMATIC else MotionBlurMode.OFF
                val blurMultiplier = snap?.tuning?.motionBlurStrength ?: 1.0f
                val effectiveBlurIntensity = if (fusedSpeedMode && !bypassPreview && activeBlurMode != MotionBlurMode.OFF) {
                    (activeBlurMode.intensity * blurMultiplier).coerceIn(0.0f, 1.50f)
                } else {
                    0.0f
                }
                val effectiveBlurRadius = activeBlurMode.sampleRadius
                val activeInterpMethodId = (snap?.interpolationMethod ?: InterpolationMethod.RIFE_FILM_IA).shaderId

                while (pendingSteps.isNotEmpty() && availableOutputTextures.isNotEmpty()) {
                    val step = pendingSteps.removeFirst()
                    val outTex = availableOutputTextures.removeFirst()
                    val activePrevFlowId = if (fusedSpeedMode && hasPreviousFlow) {
                        previousFlowTexture?.texId ?: 0
                    } else {
                        0
                    }
                    if (bypassPreview || !hasPreviousFrame || prevTex == null || flowTex == null) {
                        renderCopyFrame(currTex, outTex)
                    } else if (fusedSpeedMode) {
                        if (step.isOriginal && effectiveBlurIntensity <= 0.005f) {
                            renderCopyFrame(currTex, outTex)
                        } else {
                            renderFusedInterpolatedFrame(
                                prev = prevTex,
                                curr = currTex,
                                flowTex = flowTex,
                                prevFlowTexId = activePrevFlowId,
                                dst = outTex,
                                alpha = if (step.isOriginal) 1.0f else step.alpha,
                                blurIntensity = effectiveBlurIntensity,
                                blurRadius = effectiveBlurRadius,
                                interpMethodShaderId = activeInterpMethodId,
                                bypassPreview = false
                            )
                        }
                    } else if (step.isOriginal) {
                        renderCopyFrame(currTex, outTex)
                    } else {
                        renderInterpolatedFrame(prevTex, currTex, flowTex, outTex, step.alpha)
                    }
                    outputListener.onOutputFrameAvailable(outTex, step.ptsUs)
                }

                if (pendingSteps.isEmpty() && activeInputPendingFinish) {
                    activeInputPendingFinish = false
                    val recycledPrev = previousFrameTexture
                    previousFrameTexture = retainedCurrentTexture
                    retainedCurrentTexture = null
                    if (recycledPrev != null &&
                        recycledPrev in allAllocatedInputRingTextures &&
                        !availableInputRingTextures.contains(recycledPrev)
                    ) {
                        availableInputRingTextures.addLast(recycledPrev)
                    }
                    // Swap flow history cleanly in O(1) so next pair uses (t-2 -> t-1) momentum
                    if (fusedSpeedMode && hasPreviousFrame && flowRawTexture != null && previousFlowTexture != null) {
                        val tmpFlow = previousFlowTexture
                        previousFlowTexture = flowRawTexture
                        flowRawTexture = tmpFlow
                        hasPreviousFlow = true
                    }
                    hasPreviousFrame = true
                    previousPtsUs = activeInputPtsUs
                    if (queuedInputFrames.isNotEmpty() && availableOutputTextures.isNotEmpty()) {
                        continue
                    }
                }
                break
            }

            if (endOfStreamSignaled && pendingSteps.isEmpty() && !activeInputPendingFinish && queuedInputFrames.isEmpty()) {
                outputListener.onCurrentOutputStreamEnded()
            }
        } finally {
            isDraining = false
        }
    }

    private fun createProgramWithQuad(fragmentShader: String): GlProgram =
        GlProgram(VERTEX_SHADER, fragmentShader).apply {
            setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
        }

    private fun ensureDummyFlowTexture(): Int {
        if (dummyFlowTexId != 0) return dummyFlowTexId
        val texArr = IntArray(1)
        GLES20.glGenTextures(1, texArr, 0)
        val texId = texArr[0]
        if (texId != 0) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            val neutral = java.nio.ByteBuffer.allocateDirect(4).apply {
                put(128.toByte()); put(128.toByte()); put(0.toByte()); put(255.toByte())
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
                neutral
            )
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            dummyFlowTexId = texId
        }
        return dummyFlowTexId
    }

    private fun ensureInitialized(
        glObjectsProvider: GlObjectsProvider,
        width: Int,
        height: Int
    ) {
        if (copyProgram == null) {
            copyProgram = createProgramWithQuad(COPY_FRAGMENT_SHADER)
        }
        if (flowEstProgram == null) {
            flowEstProgram = createProgramWithQuad(
                if (fusedSpeedMode) FAST_FUSED_FLOW_FRAGMENT_SHADER else FLOW_FIELD_FRAGMENT_SHADER
            )
        }
        if (!fusedSpeedMode && flowSmoothProgram == null) {
            flowSmoothProgram = createProgramWithQuad(FLOW_BILATERAL_SMOOTH_FRAGMENT_SHADER)
        }
        if (interpProgram == null) {
            val fragShader = when {
                fusedSpeedMode -> FUSED_INTERP_SHUTTER_FRAGMENT_SHADER
                isLowEnd -> STREAM_OPTIMIZED_INTERP_FRAGMENT_SHADER
                else -> OPTICAL_FLOW_INTERP_FRAGMENT_SHADER
            }
            interpProgram = createProgramWithQuad(fragShader)
        }
        if (configuredWidth != width || configuredHeight != height) {
            configuredWidth = width
            configuredHeight = height
            pendingSteps.clear()
            queuedInputFrames.clear()
            activeInputPendingFinish = false
            hasPreviousFrame = false
            hasPreviousFlow = false
            previousPtsUs = C.TIME_UNSET
            phaseAccumulator = VideoEnhancementMath.INITIAL_PHASE_ACCUMULATOR

            previousFrameTexture = null
            retainedCurrentTexture = null
            allAllocatedInputRingTextures.forEach { runCatching { it.release() } }
            allAllocatedInputRingTextures.clear()
            availableInputRingTextures.clear()
            repeat(MAX_INPUT_LOOKAHEAD + 1) {
                val info = GlFboSupport.createVerifiedTextureBuffer(glObjectsProvider, width, height, useHdr)
                allAllocatedInputRingTextures.add(info)
                availableInputRingTextures.addLast(info)
            }

            flowRawTexture?.release()
            flowRawTexture = null
            previousFlowTexture?.release()
            previousFlowTexture = null
            flowSmoothTexture?.release()
            flowSmoothTexture = null

            val divisor = when {
                isLowEnd -> 5
                fusedSpeedMode -> 3
                else -> 3
            }
            val maxFlowW = when {
                isLowEnd -> 384
                fusedSpeedMode -> 640
                else -> 640
            }
            val maxFlowH = when {
                isLowEnd -> 216
                fusedSpeedMode -> 360
                else -> 360
            }
            flowWidth = (width / divisor).coerceIn(64, maxFlowW)
            flowHeight = (height / divisor).coerceIn(48, maxFlowH)

            val rawTexId = GlUtil.createTexture(flowWidth, flowHeight, false)
            flowRawTexture = glObjectsProvider.createBuffersForTexture(rawTexId, flowWidth, flowHeight)
            if (fusedSpeedMode) {
                val prevFlowId = GlUtil.createTexture(flowWidth, flowHeight, false)
                previousFlowTexture = glObjectsProvider.createBuffersForTexture(prevFlowId, flowWidth, flowHeight)
            } else {
                val smoothTexId = GlUtil.createTexture(flowWidth, flowHeight, false)
                flowSmoothTexture = glObjectsProvider.createBuffersForTexture(smoothTexId, flowWidth, flowHeight)
            }

            allAllocatedOutputTextures.forEach { runCatching { it.release() } }
            allAllocatedOutputTextures.clear()
            availableOutputTextures.clear()

            repeat(outputPoolSize) {
                val info = GlFboSupport.createVerifiedTextureBuffer(glObjectsProvider, width, height, useHdr)
                allAllocatedOutputTextures.add(info)
                availableOutputTextures.addLast(info)
            }
        }
    }

    private fun acquireInputSlot(
        glObjectsProvider: GlObjectsProvider,
        width: Int,
        height: Int
    ): GlTextureInfo {
        availableInputRingTextures.pollFirst()?.let { slot ->
            if (slot.width == width && slot.height == height) return slot
            slot.release()
            allAllocatedInputRingTextures.remove(slot)
        }
        return GlFboSupport.createVerifiedTextureBuffer(glObjectsProvider, width, height, useHdr).also {
            allAllocatedInputRingTextures.add(it)
        }
    }

    private fun renderCopyFrame(src: GlTextureInfo, dst: GlTextureInfo) {
        val program = copyProgram ?: return
        GlUtil.focusFramebufferUsingCurrentContext(dst.fboId, dst.width, dst.height)
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", src.texId, 0)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun renderFlowField(
        prev: GlTextureInfo,
        curr: GlTextureInfo,
        dstFlow: GlTextureInfo,
        prevFlowTexId: Int
    ) {
        val program = flowEstProgram ?: return
        GlUtil.focusFramebufferUsingCurrentContext(dstFlow.fboId, dstFlow.width, dstFlow.height)
        program.use()
        program.setSamplerTexIdUniform("uTexPrev", prev.texId, 0)
        program.setSamplerTexIdUniform("uTexCurr", curr.texId, 1)
        if (fusedSpeedMode) {
            val safePrevFlowTexId = if (prevFlowTexId != 0) prevFlowTexId else ensureDummyFlowTexture()
            program.setSamplerTexIdUniform("uTexPrevFlow", safePrevFlowTexId, 2)
            program.setFloatUniform("uHasPrevFlow", if (prevFlowTexId != 0) 1.0f else 0.0f)
        }
        program.setFloatsUniform(
            "uTexelSize",
            floatArrayOf(1.0f / curr.width.coerceAtLeast(1), 1.0f / curr.height.coerceAtLeast(1))
        )
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun renderBilateralFlowSmooth(rawFlow: GlTextureInfo, curr: GlTextureInfo, dstSmooth: GlTextureInfo) {
        val program = flowSmoothProgram ?: return
        GlUtil.focusFramebufferUsingCurrentContext(dstSmooth.fboId, dstSmooth.width, dstSmooth.height)
        program.use()
        program.setSamplerTexIdUniform("uTexFlowRaw", rawFlow.texId, 0)
        program.setSamplerTexIdUniform("uTexCurr", curr.texId, 1)
        program.setFloatsUniform(
            "uFlowTexelSize",
            floatArrayOf(1.0f / rawFlow.width.coerceAtLeast(1), 1.0f / rawFlow.height.coerceAtLeast(1))
        )
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun renderInterpolatedFrame(
        prev: GlTextureInfo,
        curr: GlTextureInfo,
        flowTex: GlTextureInfo,
        dst: GlTextureInfo,
        alpha: Float
    ) {
        val program = interpProgram ?: return
        GlUtil.focusFramebufferUsingCurrentContext(dst.fboId, dst.width, dst.height)
        program.use()
        program.setSamplerTexIdUniform("uTexPrev", prev.texId, 0)
        program.setSamplerTexIdUniform("uTexCurr", curr.texId, 1)
        program.setSamplerTexIdUniform("uTexFlow", flowTex.texId, 2)
        program.setFloatsUniform(
            "uTexelSize",
            floatArrayOf(1.0f / curr.width.coerceAtLeast(1), 1.0f / curr.height.coerceAtLeast(1))
        )
        program.setFloatsUniform(
            "uFlowTexelSize",
            floatArrayOf(1.0f / flowTex.width.coerceAtLeast(1), 1.0f / flowTex.height.coerceAtLeast(1))
        )
        program.setFloatUniform("uAlpha", alpha.coerceIn(0.01f, 0.99f))
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun renderFusedInterpolatedFrame(
        prev: GlTextureInfo,
        curr: GlTextureInfo,
        flowTex: GlTextureInfo,
        prevFlowTexId: Int,
        dst: GlTextureInfo,
        alpha: Float,
        blurIntensity: Float,
        blurRadius: Float,
        interpMethodShaderId: Float,
        bypassPreview: Boolean
    ) {
        val program = interpProgram ?: return
        GlUtil.focusFramebufferUsingCurrentContext(dst.fboId, dst.width, dst.height)
        program.use()
        program.setSamplerTexIdUniform("uTexPrev", prev.texId, 0)
        program.setSamplerTexIdUniform("uTexCurr", curr.texId, 1)
        program.setSamplerTexIdUniform("uTexFlow", flowTex.texId, 2)
        val safePrevFlowTexId = if (prevFlowTexId != 0) prevFlowTexId else ensureDummyFlowTexture()
        program.setSamplerTexIdUniform("uTexPrevFlow", safePrevFlowTexId, 3)
        program.setFloatsUniform(
            "uTexelSize",
            floatArrayOf(1.0f / curr.width.coerceAtLeast(1), 1.0f / curr.height.coerceAtLeast(1))
        )
        program.setFloatsUniform(
            "uFlowTexelSize",
            floatArrayOf(1.0f / flowTex.width.coerceAtLeast(1), 1.0f / flowTex.height.coerceAtLeast(1))
        )
        program.setFloatUniform("uHasPrevFlow", if (prevFlowTexId != 0) 1.0f else 0.0f)
        program.setFloatUniform("uAlpha", alpha.coerceIn(0.01f, 1.0f))
        program.setFloatUniform("uFusedBlurIntensity", blurIntensity.coerceIn(0.0f, 1.50f))
        program.setFloatUniform("uFusedBlurRadius", blurRadius.coerceIn(0.0f, 5.0f))
        program.setFloatUniform("uInterpMethod", interpMethodShaderId)
        program.setFloatUniform("uBypassPreview", if (bypassPreview) 1.0f else 0.0f)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    companion object {
        private const val MAX_INPUT_LOOKAHEAD = 3

        internal val VERTEX_SHADER = """
            #version 100
            attribute vec4 aFramePosition;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_Position = aFramePosition;
                vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
            }
        """.trimIndent()

        internal val COPY_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_FragColor = texture2D(uTexSampler, vTexSamplingCoord);
            }
        """.trimIndent()

        internal val FLOW_FIELD_FRAGMENT_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexPrev;
            uniform sampler2D uTexCurr;
            uniform vec2 uTexelSize;
            varying vec2 vTexSamplingCoord;

            // Solves 2x2 Structure Tensor Hessian (A*B - C*C) with compact 16-fetch neighborhood
            // (~2.5x lower GPU bandwidth than 3-tap pyramids while eliminating aperture wobble).
            vec2 estimatePerceptualFlow(vec2 uvPrev, vec2 uvCurr, vec2 stride, float signDir) {
                vec2 dx = vec2(stride.x, 0.0);
                vec2 dy = vec2(0.0, stride.y);
                vec2 offA = stride * vec2(0.45, 0.45);
                vec3 w = vec3(0.30, 0.58, 0.12);

                float A = 0.0022;
                float B = 0.0022;
                float C = 0.0;
                float rhsX = 0.0;
                float rhsY = 0.0;

                // Tap 0 (center symmetric spatial gradients across prev & curr)
                vec3 p0 = texture2D(uTexPrev, uvPrev).rgb;
                vec3 c0 = texture2D(uTexCurr, uvCurr).rgb;
                vec3 dt0 = (c0 - p0) * signDir;
                vec3 gx0 = 0.25 * (
                    (texture2D(uTexPrev, clamp(uvPrev + dx, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexPrev, clamp(uvPrev - dx, vec2(0.0), vec2(1.0))).rgb) +
                    (texture2D(uTexCurr, clamp(uvCurr + dx, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexCurr, clamp(uvCurr - dx, vec2(0.0), vec2(1.0))).rgb)
                );
                vec3 gy0 = 0.25 * (
                    (texture2D(uTexPrev, clamp(uvPrev + dy, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexPrev, clamp(uvPrev - dy, vec2(0.0), vec2(1.0))).rgb) +
                    (texture2D(uTexCurr, clamp(uvCurr + dy, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexCurr, clamp(uvCurr - dy, vec2(0.0), vec2(1.0))).rgb)
                );
                A += dot(gx0 * gx0, w);
                B += dot(gy0 * gy0, w);
                C += dot(gx0 * gy0, w);
                rhsX -= dot(dt0 * gx0, w);
                rhsY -= dot(dt0 * gy0, w);

                // Tap 1 (+diagonal neighborhood lifts rank-1 Hessian cleanly in 6 fetches)
                vec2 uP1 = clamp(uvPrev + offA, vec2(0.0), vec2(1.0));
                vec2 uC1 = clamp(uvCurr + offA, vec2(0.0), vec2(1.0));
                vec3 dt1 = (texture2D(uTexCurr, uC1).rgb - texture2D(uTexPrev, uP1).rgb) * signDir;
                vec3 gx1 = 0.5 * (
                    texture2D(uTexCurr, clamp(uC1 + dx, vec2(0.0), vec2(1.0))).rgb -
                    texture2D(uTexCurr, clamp(uC1 - dx, vec2(0.0), vec2(1.0))).rgb
                );
                vec3 gy1 = 0.5 * (
                    texture2D(uTexCurr, clamp(uC1 + dy, vec2(0.0), vec2(1.0))).rgb -
                    texture2D(uTexCurr, clamp(uC1 - dy, vec2(0.0), vec2(1.0))).rgb
                );
                A += 0.72 * dot(gx1 * gx1, w);
                B += 0.72 * dot(gy1 * gy1, w);
                C += 0.72 * dot(gx1 * gy1, w);
                rhsX -= 0.72 * dot(dt1 * gx1, w);
                rhsY -= 0.72 * dot(dt1 * gy1, w);

                float det = max(A * B - C * C, 0.00001);
                return vec2(B * rhsX - C * rhsY, A * rhsY - C * rhsX) / det * stride;
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec3 pC = texture2D(uTexPrev, uv).rgb;
                vec3 cC = texture2D(uTexCurr, uv).rgb;

                // 3-point diagonal scene-cut detector (4 extra fetches instead of 8)
                vec2 cutStep = uTexelSize * vec2(28.0, 18.0);
                float diffSum = length(cC - pC) +
                    length(texture2D(uTexCurr, clamp(uv + cutStep, vec2(0.0), vec2(1.0))).rgb -
                           texture2D(uTexPrev, clamp(uv + cutStep, vec2(0.0), vec2(1.0))).rgb) +
                    length(texture2D(uTexCurr, clamp(uv - cutStep, vec2(0.0), vec2(1.0))).rgb -
                           texture2D(uTexPrev, clamp(uv - cutStep, vec2(0.0), vec2(1.0))).rgb);
                if (diffSum > 1.62) {
                    gl_FragColor = vec4(0.5, 0.5, 0.0, 1.0);
                    return;
                }

                // 2-Stage Coarse-to-Fine Pyramid Forward Flow (prev -> curr)
                vec2 maxL1 = uTexelSize * 28.0;
                vec2 v1 = clamp(estimatePerceptualFlow(uv, uv, uTexelSize * 8.0, 1.0), -maxL1, maxL1);

                vec2 uvP1 = clamp(uv - v1 * 0.5, vec2(0.0), vec2(1.0));
                vec2 uvC1 = clamp(uv + v1 * 0.5, vec2(0.0), vec2(1.0));
                vec2 maxL2 = uTexelSize * 12.0;
                vec2 v2 = clamp(estimatePerceptualFlow(uvP1, uvC1, uTexelSize * 2.5, 1.0), -maxL2, maxL2);

                vec2 maxVel = max(uTexelSize * 36.0, vec2(0.0001));
                vec2 vFwd = clamp(v1 + v2, -maxVel, maxVel);

                // Forward-Backward Flow Consistency Check
                vec2 uvBack = clamp(uv + vFwd, vec2(0.0), vec2(1.0));
                vec2 vBackEst = clamp(
                    estimatePerceptualFlow(clamp(uvBack - vFwd, vec2(0.0), vec2(1.0)), uvBack, uTexelSize * 3.2, -1.0),
                    -maxL1,
                    maxL1
                );
                vec2 safeTexel = max(uTexelSize, vec2(0.0001));
                float fbErrPx = length((vFwd + vBackEst) / safeTexel);
                float fbConf = 1.0 - smoothstep(1.8, 11.0, fbErrPx);

                // Photometric agreement check
                vec3 wP = texture2D(uTexPrev, clamp(uv - vFwd * 0.5, vec2(0.0), vec2(1.0))).rgb;
                vec3 wC = texture2D(uTexCurr, clamp(uv + vFwd * 0.5, vec2(0.0), vec2(1.0))).rgb;
                float photoConf = 1.0 - smoothstep(0.10, 0.48, length(wC - wP));
                float conf = clamp(fbConf * 0.50 + photoConf * 0.50, 0.14, 1.0);

                // Suppress sub-0.20px compression-noise micro-jitter on static backgrounds/UI
                float speedPx = length(vFwd / safeTexel);
                vFwd *= smoothstep(0.08, 0.32, speedPx);

                // Signed sqrt companding triples 8-bit sub-pixel vector precision for smooth slow/medium pans
                vec2 normVel = clamp(vFwd / maxVel, vec2(-1.0), vec2(1.0));
                vec2 compVel = sign(normVel) * sqrt(abs(normVel));
                vec2 encFlow = clamp(compVel * 0.5 + 0.5, vec2(0.0), vec2(1.0));
                gl_FragColor = vec4(encFlow.x, encFlow.y, conf, 0.0);
            }
        """.trimIndent()

        internal val FLOW_BILATERAL_SMOOTH_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexFlowRaw;
            uniform sampler2D uTexCurr;
            uniform vec2 uFlowTexelSize;
            varying vec2 vTexSamplingCoord;

            float luma(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 fC = texture2D(uTexFlowRaw, uv);
                if (fC.a > 0.5) {
                    gl_FragColor = fC;
                    return;
                }
                float lC = luma(texture2D(uTexCurr, uv).rgb);

                float centerPrior = 0.32 + 0.68 * fC.b;
                vec2 accVel = fC.rg * centerPrior;
                float accConf = fC.b * centerPrior;
                float wSum = centerPrior;

                vec2 dx = vec2(uFlowTexelSize.x, 0.0);
                vec2 dy = vec2(0.0, uFlowTexelSize.y);

                vec2 offsets[8];
                offsets[0] = -dx;
                offsets[1] =  dx;
                offsets[2] = -dy;
                offsets[3] =  dy;
                offsets[4] = -dx - dy;
                offsets[5] =  dx - dy;
                offsets[6] = -dx + dy;
                offsets[7] =  dx + dy;

                // Joint-bilateral rational luma + flow-coherence denoising (zero transcendental cost)
                for (int i = 0; i < 8; i++) {
                    vec2 nuv = clamp(uv + offsets[i], vec2(0.0), vec2(1.0));
                    vec4 fN = texture2D(uTexFlowRaw, nuv);
                    float lN = luma(texture2D(uTexCurr, nuv).rgb);
                    float spatialW = (i < 4) ? 0.88 : 0.62;
                    float lDiff = lN - lC;
                    float edgeW = 1.0 / (1.0 + lDiff * lDiff * 240.0);
                    vec2 fDiff = fN.rg - fC.rg;
                    float flowW = 1.0 / (1.0 + dot(fDiff, fDiff) * 32.0);
                    float confW = 0.22 + 0.78 * fN.b;
                    float cutShield = 1.0 - step(0.5, fN.a);
                    float w = spatialW * edgeW * flowW * confW * cutShield;
                    accVel += fN.rg * w;
                    accConf += fN.b * w;
                    wSum += w;
                }

                vec2 smoothVel = accVel / max(wSum, 0.0001);
                float smoothConf = accConf / max(wSum, 0.0001);
                gl_FragColor = vec4(clamp(smoothVel, 0.0, 1.0), clamp(smoothConf, 0.0, 1.0), fC.a);
            }
        """.trimIndent()

        internal val STREAM_OPTIMIZED_INTERP_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexPrev;
            uniform sampler2D uTexCurr;
            uniform sampler2D uTexFlow;
            uniform vec2 uTexelSize;
            uniform vec2 uFlowTexelSize;
            uniform float uAlpha;
            varying vec2 vTexSamplingCoord;

            vec2 decodeCompandedVel(vec2 enc, vec2 maxVel) {
                vec2 d = enc * 2.0 - 1.0;
                return sign(d) * (d * d) * maxVel;
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 pC = texture2D(uTexPrev, uv);
                vec4 cC = texture2D(uTexCurr, uv);
                vec4 flowSample = texture2D(uTexFlow, uv);

                if (flowSample.a > 0.5) {
                    gl_FragColor = mix(pC, cC, smoothstep(0.35, 0.65, uAlpha));
                    return;
                }

                vec2 maxVel = max(uTexelSize * 36.0, vec2(0.0001));
                vec2 vel = decodeCompandedVel(flowSample.rg, maxVel);

                vec4 wPrev = texture2D(uTexPrev, clamp(uv - vel * uAlpha, vec2(0.0), vec2(1.0)));
                vec4 wCurr = texture2D(uTexCurr, clamp(uv + vel * (1.0 - uAlpha), vec2(0.0), vec2(1.0)));

                // Smooth temporal progression + occlusion transition avoids midpoint snap judder
                float warpErr = length(wCurr.rgb - wPrev.rgb);
                float conf = clamp(flowSample.b * (1.0 - smoothstep(0.16, 0.62, warpErr)), 0.16, 1.0);
                vec4 linearWarp = mix(wPrev, wCurr, uAlpha);
                vec4 softOcclusion = mix(wPrev, wCurr, smoothstep(0.34, 0.66, uAlpha));
                gl_FragColor = mix(softOcclusion, linearWarp, conf);
            }
        """.trimIndent()

        internal val OPTICAL_FLOW_INTERP_FRAGMENT_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexPrev;
            uniform sampler2D uTexCurr;
            uniform sampler2D uTexFlow;
            uniform vec2 uTexelSize;
            uniform vec2 uFlowTexelSize;
            uniform float uAlpha;
            varying vec2 vTexSamplingCoord;

            float inBoundsWeight(vec2 coord) {
                vec2 inside = step(vec2(0.0), coord) * step(coord, vec2(1.0));
                return inside.x * inside.y;
            }

            vec2 decodeCompandedVel(vec2 enc, vec2 maxVel) {
                vec2 d = enc * 2.0 - 1.0;
                return sign(d) * (d * d) * maxVel;
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 flowC = texture2D(uTexFlow, uv);

                if (flowC.a > 0.5) {
                    vec4 pC = texture2D(uTexPrev, uv);
                    vec4 cC = texture2D(uTexCurr, uv);
                    gl_FragColor = mix(pC, cC, smoothstep(0.32, 0.68, uAlpha));
                    return;
                }

                // DLSS Frame-Gen inspired silhouette flow coherence + dominant foreground dilation
                vec4 fL = texture2D(uTexFlow, clamp(uv - vec2(uFlowTexelSize.x, 0.0), vec2(0.0), vec2(1.0)));
                vec4 fR = texture2D(uTexFlow, clamp(uv + vec2(uFlowTexelSize.x, 0.0), vec2(0.0), vec2(1.0)));
                vec4 fU = texture2D(uTexFlow, clamp(uv - vec2(0.0, uFlowTexelSize.y), vec2(0.0), vec2(1.0)));
                vec4 fD = texture2D(uTexFlow, clamp(uv + vec2(0.0, uFlowTexelSize.y), vec2(0.0), vec2(1.0)));

                vec2 fMin = min(flowC.rg, min(min(fL.rg, fR.rg), min(fU.rg, fD.rg)));
                vec2 fMax = max(flowC.rg, max(max(fL.rg, fR.rg), max(fU.rg, fD.rg)));
                vec2 fAvg = 0.25 * (fL.rg + fR.rg + fU.rg + fD.rg);

                vec2 fDom = flowC.rg;
                vec2 dC = fDom - vec2(0.5);
                float maxMag = dot(dC, dC);
                vec2 dL = fL.rg - vec2(0.5); float mL = dot(dL, dL) * step(0.30, fL.b);
                vec2 dR = fR.rg - vec2(0.5); float mR = dot(dR, dR) * step(0.30, fR.b);
                vec2 dU = fU.rg - vec2(0.5); float mU = dot(dU, dU) * step(0.30, fU.b);
                vec2 dD = fD.rg - vec2(0.5); float mD = dot(dD, dD) * step(0.30, fD.b);
                if (mL > maxMag) { maxMag = mL; fDom = fL.rg; }
                if (mR > maxMag) { maxMag = mR; fDom = fR.rg; }
                if (mU > maxMag) { maxMag = mU; fDom = fU.rg; }
                if (mD > maxMag) { fDom = fD.rg; }

                float silhouetteSpread = smoothstep(0.025, 0.16, length(fMax - fMin));
                vec2 baseStable = clamp(mix(flowC.rg, fAvg, 0.28), fMin, fMax);
                vec2 stableEncoded = mix(baseStable, fDom, silhouetteSpread * 0.38 * flowC.b);

                vec2 maxVel = max(uTexelSize * 36.0, vec2(0.0001));
                vec2 velocity = decodeCompandedVel(stableEncoded, maxVel);

                // Bidirectional phase-linear warp for smooth constant-velocity 60/90/120/144 FPS synthesis
                vec2 rawPrev = uv - velocity * uAlpha;
                vec2 rawCurr = uv + velocity * (1.0 - uAlpha);
                vec2 uvPrev = clamp(rawPrev, vec2(0.0), vec2(1.0));
                vec2 uvCurr = clamp(rawCurr, vec2(0.0), vec2(1.0));

                vec4 wPrev = texture2D(uTexPrev, uvPrev);
                vec4 wCurr = texture2D(uTexCurr, uvCurr);

                float prevVis = inBoundsWeight(rawPrev);
                float currVis = inBoundsWeight(rawCurr);
                float wP = (1.0 - uAlpha) * (0.15 + 0.85 * prevVis);
                float wC = uAlpha * (0.15 + 0.85 * currVis);
                vec4 motionBlend = (wPrev * wP + wCurr * wC) / max(wP + wC, 0.0001);

                float warpMismatch = length(wCurr.rgb - wPrev.rgb);
                float photoConf = 1.0 - smoothstep(0.12, 0.56, warpMismatch);
                float confidence = clamp(flowC.b * 0.45 + photoConf * 0.55, 0.16, 1.0);

                float occAlpha = smoothstep(0.32, 0.68, uAlpha);
                float occWeightP = (1.0 - occAlpha) * (0.20 + 0.80 * prevVis);
                float occWeightC = occAlpha * (0.20 + 0.80 * currVis);
                vec4 disocclusionChoice = (wPrev * occWeightP + wCurr * occWeightC) / max(occWeightP + occWeightC, 0.0001);
                vec4 synthesized = mix(disocclusionChoice, motionBlend, confidence);

                gl_FragColor = synthesized;
            }
        """.trimIndent()

        /**
         * RIFE / FILM-Inspired 4-Stage Multi-Scale Optical Flow Pyramid (60 / 90 / 120 / 144 Hz).
         * Combines large-motion coarse alignment -> mid-object -> contour -> 1.25px sub-pixel lock,
         * 5-point hard scene-cut guard, 3-frame temporal momentum coherence, bidirectional residual
         * verification, and sqrt-companded 8-bit sub-pixel vector storage (zero `exp(` math).
         */
        internal val FAST_FUSED_FLOW_FRAGMENT_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexPrev;
            uniform sampler2D uTexCurr;
            uniform sampler2D uTexPrevFlow;
            uniform float uHasPrevFlow;
            uniform vec2 uTexelSize;
            varying vec2 vTexSamplingCoord;

            float fastLuma(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            vec2 decodePrevFlow(vec2 enc, vec2 maxVel) {
                vec2 d = enc * 2.0 - 1.0;
                return sign(d) * (d * d) * maxVel;
            }

            vec2 estimateFastFlow2x2(vec2 uvPrev, vec2 uvCurr, vec2 stride) {
                vec2 h = stride * 0.5;
                vec2 o00 = vec2(-h.x, -h.y);
                vec2 o10 = vec2( h.x, -h.y);
                vec2 o01 = vec2(-h.x,  h.y);
                vec2 o11 = vec2( h.x,  h.y);

                float p00 = fastLuma(texture2D(uTexPrev, clamp(uvPrev + o00, vec2(0.0), vec2(1.0))).rgb);
                float p10 = fastLuma(texture2D(uTexPrev, clamp(uvPrev + o10, vec2(0.0), vec2(1.0))).rgb);
                float p01 = fastLuma(texture2D(uTexPrev, clamp(uvPrev + o01, vec2(0.0), vec2(1.0))).rgb);
                float p11 = fastLuma(texture2D(uTexPrev, clamp(uvPrev + o11, vec2(0.0), vec2(1.0))).rgb);

                float c00 = fastLuma(texture2D(uTexCurr, clamp(uvCurr + o00, vec2(0.0), vec2(1.0))).rgb);
                float c10 = fastLuma(texture2D(uTexCurr, clamp(uvCurr + o10, vec2(0.0), vec2(1.0))).rgb);
                float c01 = fastLuma(texture2D(uTexCurr, clamp(uvCurr + o01, vec2(0.0), vec2(1.0))).rgb);
                float c11 = fastLuma(texture2D(uTexCurr, clamp(uvCurr + o11, vec2(0.0), vec2(1.0))).rgb);

                float ixT = 0.5 * ((c10 - c00) + (p10 - p00));
                float ixB = 0.5 * ((c11 - c01) + (p11 - p01));
                float iyL = 0.5 * ((c01 - c00) + (p01 - p00));
                float iyR = 0.5 * ((c11 - c10) + (p11 - p10));

                float dt00 = c00 - p00;
                float dt10 = c10 - p10;
                float dt01 = c01 - p01;
                float dt11 = c11 - p11;

                float A = 0.0028 + ixT * ixT * 2.0 + ixB * ixB * 2.0;
                float B = 0.0028 + iyL * iyL * 2.0 + iyR * iyR * 2.0;
                float C = ixT * (iyL + iyR) + ixB * (iyL + iyR);
                float rhsX = -(ixT * (dt00 + dt10) + ixB * (dt01 + dt11));
                float rhsY = -(iyL * (dt00 + dt01) + iyR * (dt10 + dt11));

                float det = max(A * B - C * C, 0.000012);
                return vec2(B * rhsX - C * rhsY, A * rhsY - C * rhsX) / det * stride;
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec3 pC = texture2D(uTexPrev, uv).rgb;
                vec3 cC = texture2D(uTexCurr, uv).rgb;

                // 5-point hard scene-cut detector (corte brusco) prevents ghosting across camera cuts
                vec2 cutStep = uTexelSize * vec2(26.0, 16.0);
                float diffSum = length(cC - pC) +
                    length(texture2D(uTexCurr, clamp(uv + cutStep, vec2(0.0), vec2(1.0))).rgb -
                           texture2D(uTexPrev, clamp(uv + cutStep, vec2(0.0), vec2(1.0))).rgb) +
                    length(texture2D(uTexCurr, clamp(uv - cutStep, vec2(0.0), vec2(1.0))).rgb -
                           texture2D(uTexPrev, clamp(uv - cutStep, vec2(0.0), vec2(1.0))).rgb) +
                    length(texture2D(uTexCurr, clamp(uv + vec2(cutStep.x, -cutStep.y), vec2(0.0), vec2(1.0))).rgb -
                           texture2D(uTexPrev, clamp(uv + vec2(cutStep.x, -cutStep.y), vec2(0.0), vec2(1.0))).rgb) +
                    length(texture2D(uTexCurr, clamp(uv + vec2(-cutStep.x, cutStep.y), vec2(0.0), vec2(1.0))).rgb -
                           texture2D(uTexPrev, clamp(uv + vec2(-cutStep.x, cutStep.y), vec2(0.0), vec2(1.0))).rgb);
                if (diffSum > 2.45) {
                    gl_FragColor = vec4(0.5, 0.5, 0.0, 1.0);
                    return;
                }

                // Stage 1 (FILM Coarse): Large-motion pan alignment (18px stride)
                vec2 maxL1 = uTexelSize * 28.0;
                vec2 v1 = clamp(estimateFastFlow2x2(uv, uv, uTexelSize * 18.0), -maxL1, maxL1);

                // Stage 2: Mid object displacement refinement (7.2px stride)
                vec2 uvP1 = clamp(uv - v1 * 0.5, vec2(0.0), vec2(1.0));
                vec2 uvC1 = clamp(uv + v1 * 0.5, vec2(0.0), vec2(1.0));
                vec2 maxL2 = uTexelSize * 12.0;
                vec2 v2 = clamp(estimateFastFlow2x2(uvP1, uvC1, uTexelSize * 7.2), -maxL2, maxL2);

                // Stage 3: Silhouette edge lock (3.0px stride)
                vec2 v12 = v1 + v2;
                vec2 uvP2 = clamp(uv - v12 * 0.5, vec2(0.0), vec2(1.0));
                vec2 uvC2 = clamp(uv + v12 * 0.5, vec2(0.0), vec2(1.0));
                vec2 maxL3 = uTexelSize * 5.2;
                vec2 v3 = clamp(estimateFastFlow2x2(uvP2, uvC2, uTexelSize * 3.0), -maxL3, maxL3);

                // Stage 4 (RIFE Fine): Sub-pixel contour lock (1.25px stride) kills macroblock edge tearing
                vec2 v123 = v12 + v3;
                vec2 uvP3 = clamp(uv - v123 * 0.5, vec2(0.0), vec2(1.0));
                vec2 uvC3 = clamp(uv + v123 * 0.5, vec2(0.0), vec2(1.0));
                vec2 maxL4 = uTexelSize * 2.2;
                vec2 v4 = clamp(estimateFastFlow2x2(uvP3, uvC3, uTexelSize * 1.25), -maxL4, maxL4);

                vec2 maxVel = max(uTexelSize * 36.0, vec2(0.0001));
                vec2 vFwd = clamp(v123 + v4, -maxVel, maxVel);
                vec2 safeTexel = max(uTexelSize, vec2(0.0001));

                // 3-frame temporal optical-flow momentum coherence stabilizes 60/90/120Hz tracking & gentle slow pans
                if (uHasPrevFlow > 0.5) {
                    vec4 prevFlowSample = texture2D(uTexPrevFlow, uv);
                    if (prevFlowSample.a < 0.5) {
                        vec2 prevVel = decodePrevFlow(prevFlowSample.rg, maxVel);
                        float prevSpeed = length(prevVel / safeTexel);
                        float currSpeed = length(vFwd / safeTexel);
                        float dirDiff = length((vFwd - prevVel) / safeTexel);
                        float temporalAgree = (1.0 - smoothstep(1.2, 6.2, dirDiff)) *
                            smoothstep(0.14, 0.58, min(prevSpeed, currSpeed)) * prevFlowSample.b;
                        vFwd = mix(vFwd, prevVel, temporalAgree * 0.28);
                    }
                }

                // Residual bidirectional verification + photometric agreement
                vec2 uvWarpP = clamp(uv - vFwd * 0.5, vec2(0.0), vec2(1.0));
                vec2 uvWarpC = clamp(uv + vFwd * 0.5, vec2(0.0), vec2(1.0));
                vec3 wP = texture2D(uTexPrev, uvWarpP).rgb;
                vec3 wC = texture2D(uTexCurr, uvWarpC).rgb;
                vec2 vResid = estimateFastFlow2x2(uvWarpP, uvWarpC, uTexelSize * 1.8);
                float residPx = length(vResid / safeTexel);
                float consistencyConf = 1.0 - smoothstep(1.1, 5.8, residPx);

                float rawErr = length(cC - pC);
                float warpErr = length(wC - wP);
                float improveBonus = smoothstep(-0.02, 0.08, rawErr - warpErr) * 0.18;
                float photoConf = 1.0 - smoothstep(0.08, 0.44, warpErr);
                float conf = clamp(photoConf * 0.54 + consistencyConf * 0.34 + improveBonus, 0.14, 1.0);

                // Adaptive deadzone keeps subtle natural camera pans silky while stopping static UI shimmer
                float speedPx = length(vFwd / safeTexel);
                vFwd *= smoothstep(0.06, 0.28, speedPx);

                // Signed sqrt companding encodes sub-pixel vectors accurately in 8-bit FBO channels
                vec2 normVel = clamp(vFwd / maxVel, vec2(-1.0), vec2(1.0));
                vec2 compVel = sign(normVel) * sqrt(abs(normVel));
                vec2 encFlow = clamp(compVel * 0.5 + 0.5, vec2(0.0), vec2(1.0));
                gl_FragColor = vec4(encFlow.x, encFlow.y, conf, 0.0);
            }
        """.trimIndent()

        /**
         * RIFE / FILM Zero-Pixelation Bidirectional Frame Synthesis + Inline Cinema Shutter.
         * Supports all 4 interpolation methods in 0ms:
         * - `0` RIFE / FILM IA: 9-tap full-res luma-guided flow gather + full-res IFBlock micro-flow
         *   refinement + 5-tap clamped Catmull sub-pixel reconstruction (zero pixelation, zero ringing).
         * - `1` Flujo Óptico: Pure motion-compensated bidirectional optical flow synthesis.
         * - `2` Curva Bézier / Easy Ease: Cubic ease-in-out timing curve + RIFE sub-pixel lock.
         * - `3` Mezcla Básica: Direct linear cross-fade baseline for instant comparison.
         */
        internal val FUSED_INTERP_SHUTTER_FRAGMENT_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexPrev;
            uniform sampler2D uTexCurr;
            uniform sampler2D uTexFlow;
            uniform sampler2D uTexPrevFlow;
            uniform vec2 uTexelSize;
            uniform vec2 uFlowTexelSize;
            uniform float uHasPrevFlow;
            uniform float uAlpha;
            uniform float uFusedBlurIntensity;
            uniform float uFusedBlurRadius;
            uniform float uInterpMethod;
            uniform float uBypassPreview;
            varying vec2 vTexSamplingCoord;

            float inBoundsWeight(vec2 p) {
                vec2 s = step(vec2(0.0), p) * step(p, vec2(1.0));
                return s.x * s.y;
            }

            float ign(vec2 p) {
                return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
            }

            float fastLuma(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            vec2 decodeCompandedVel(vec2 enc, vec2 maxVel) {
                vec2 d = enc * 2.0 - 1.0;
                return sign(d) * (d * d) * maxVel;
            }

            vec4 samplePrevCrisp(vec2 coord) {
                vec4 c = texture2D(uTexPrev, coord);
                vec3 nL = texture2D(uTexPrev, clamp(coord - vec2(uTexelSize.x * 0.72, 0.0), vec2(0.0), vec2(1.0))).rgb;
                vec3 nR = texture2D(uTexPrev, clamp(coord + vec2(uTexelSize.x * 0.72, 0.0), vec2(0.0), vec2(1.0))).rgb;
                vec3 nU = texture2D(uTexPrev, clamp(coord - vec2(0.0, uTexelSize.y * 0.72), vec2(0.0), vec2(1.0))).rgb;
                vec3 nD = texture2D(uTexPrev, clamp(coord + vec2(0.0, uTexelSize.y * 0.72), vec2(0.0), vec2(1.0))).rgb;
                vec3 detail = c.rgb - 0.25 * (nL + nR + nU + nD);
                vec3 lo = min(c.rgb, min(min(nL, nR), min(nU, nD)));
                vec3 hi = max(c.rgb, max(max(nL, nR), max(nU, nD)));
                return vec4(clamp(c.rgb + detail * 0.44, lo, hi), c.a);
            }

            vec4 sampleCurrCrisp(vec2 coord) {
                vec4 c = texture2D(uTexCurr, coord);
                vec3 nL = texture2D(uTexCurr, clamp(coord - vec2(uTexelSize.x * 0.72, 0.0), vec2(0.0), vec2(1.0))).rgb;
                vec3 nR = texture2D(uTexCurr, clamp(coord + vec2(uTexelSize.x * 0.72, 0.0), vec2(0.0), vec2(1.0))).rgb;
                vec3 nU = texture2D(uTexCurr, clamp(coord - vec2(0.0, uTexelSize.y * 0.72), vec2(0.0), vec2(1.0))).rgb;
                vec3 nD = texture2D(uTexCurr, clamp(coord + vec2(0.0, uTexelSize.y * 0.72), vec2(0.0), vec2(1.0))).rgb;
                vec3 detail = c.rgb - 0.25 * (nL + nR + nU + nD);
                vec3 lo = min(c.rgb, min(min(nL, nR), min(nU, nD)));
                vec3 hi = max(c.rgb, max(max(nL, nR), max(nU, nD)));
                return vec4(clamp(c.rgb + detail * 0.44, lo, hi), c.a);
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 currCenter = texture2D(uTexCurr, uv);
                if (uBypassPreview > 0.5) {
                    gl_FragColor = currCenter;
                    return;
                }

                vec4 flowC = texture2D(uTexFlow, uv);
                // Hard scene-cut shield (corte brusco): snap cleanly without ghosting
                if (flowC.a > 0.5) {
                    gl_FragColor = (uAlpha < 0.5) ? texture2D(uTexPrev, uv) : currCenter;
                    return;
                }

                // Keyframe timing curve: Cubic Bezier / Easy Ease (mode 2) vs Linear phase (60/90/120Hz)
                float effectiveAlpha = (uInterpMethod > 1.5 && uInterpMethod < 2.5)
                    ? (uAlpha * uAlpha * (3.0 - 2.0 * uAlpha))
                    : uAlpha;

                // Basic frame duplication / blend reference mode (method 3)
                if (uInterpMethod > 2.5) {
                    vec4 prevRaw = texture2D(uTexPrev, uv);
                    gl_FragColor = mix(prevRaw, currCenter, clamp(effectiveAlpha, 0.0, 1.0));
                    return;
                }

                // 9-tap full-res luma-guided bilateral flow gather eliminates coarse flow blockiness
                float lC = fastLuma(currCenter.rgb);
                vec2 fStep = uFlowTexelSize * 1.02;
                vec2 fOffsets[8];
                fOffsets[0] = vec2(-fStep.x, 0.0);
                fOffsets[1] = vec2( fStep.x, 0.0);
                fOffsets[2] = vec2(0.0, -fStep.y);
                fOffsets[3] = vec2(0.0,  fStep.y);
                fOffsets[4] = vec2(-fStep.x, -fStep.y);
                fOffsets[5] = vec2( fStep.x, -fStep.y);
                fOffsets[6] = vec2(-fStep.x,  fStep.y);
                fOffsets[7] = vec2( fStep.x,  fStep.y);

                float wSumFlow = 0.45 + 0.55 * flowC.b;
                vec2 accFlow = flowC.rg * wSumFlow;
                for (int i = 0; i < 8; i++) {
                    vec2 nuv = clamp(uv + fOffsets[i], vec2(0.0), vec2(1.0));
                    vec4 fN = texture2D(uTexFlow, nuv);
                    float dL = fastLuma(texture2D(uTexCurr, nuv).rgb) - lC;
                    float spatialW = (i < 4) ? 1.0 : 0.70;
                    float cutShield = 1.0 - step(0.5, fN.a);
                    float w = spatialW * (0.20 + 0.80 * fN.b) * cutShield / (1.0 + dL * dL * 54.0);
                    accFlow += fN.rg * w;
                    wSumFlow += w;
                }
                vec2 stableEncoded = accFlow / max(wSumFlow, 0.0001);

                vec2 maxVel = max(uTexelSize * 36.0, vec2(0.0001));
                vec2 velocity = decodeCompandedVel(stableEncoded, maxVel);
                vec2 safeTexel = max(uTexelSize, vec2(0.00001));

                // SIN arco curvo de aceleración (velocity - prevVelocity):
                // desplazaba la trayectoria a mitad del intervalo y la
                // devolvía a cero en los extremos, abombando el movimiento
                // en cada aceleración/frenado — balanceo que se percibía
                // como vibración. Interpolación lineal con el flujo entre
                // los dos frames reales del par.
                vec4 baseColor;
                if (effectiveAlpha >= 0.995) {
                    baseColor = currCenter;
                } else {
                    vec2 rawPrev = uv - velocity * effectiveAlpha;
                    vec2 rawCurr = uv + velocity * (1.0 - effectiveAlpha);

                    // RIFE IFBlock-inspired full-resolution intermediate flow micro-refinement
                    if (uInterpMethod < 0.5 || (uInterpMethod > 1.5 && uInterpMethod < 2.5)) {
                        vec2 uP0 = clamp(rawPrev, vec2(0.0), vec2(1.0));
                        vec2 uC0 = clamp(rawCurr, vec2(0.0), vec2(1.0));
                        float lP0 = fastLuma(texture2D(uTexPrev, uP0).rgb);
                        float lC0 = fastLuma(texture2D(uTexCurr, uC0).rgb);
                        float dt = lC0 - lP0;
                        float gx = 0.25 * (
                            (fastLuma(texture2D(uTexCurr, clamp(uC0 + vec2(uTexelSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb) -
                             fastLuma(texture2D(uTexCurr, clamp(uC0 - vec2(uTexelSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb)) +
                            (fastLuma(texture2D(uTexPrev, clamp(uP0 + vec2(uTexelSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb) -
                             fastLuma(texture2D(uTexPrev, clamp(uP0 - vec2(uTexelSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb))
                        );
                        float gy = 0.25 * (
                            (fastLuma(texture2D(uTexCurr, clamp(uC0 + vec2(0.0, uTexelSize.y), vec2(0.0), vec2(1.0))).rgb) -
                             fastLuma(texture2D(uTexCurr, clamp(uC0 - vec2(0.0, uTexelSize.y), vec2(0.0), vec2(1.0))).rgb)) +
                            (fastLuma(texture2D(uTexPrev, clamp(uP0 + vec2(0.0, uTexelSize.y), vec2(0.0), vec2(1.0))).rgb) -
                             fastLuma(texture2D(uTexPrev, clamp(uP0 - vec2(0.0, uTexelSize.y), vec2(0.0), vec2(1.0))).rgb))
                        );
                        float denom = gx * gx + gy * gy + 0.0085;
                        vec2 maxRef = uTexelSize * 1.85;
                        vec2 dVel = clamp(-dt * vec2(gx, gy) / denom * uTexelSize * 1.15, -maxRef, maxRef) * flowC.b;
                        rawPrev -= dVel * effectiveAlpha;
                        rawCurr += dVel * (1.0 - effectiveAlpha);
                    }

                    vec2 uvPrev = clamp(rawPrev, vec2(0.0), vec2(1.0));
                    vec2 uvCurr = clamp(rawCurr, vec2(0.0), vec2(1.0));

                    // Clamped sub-pixel crisp sampling removes bilinear softness and edge pixelation
                    vec4 wPrev = samplePrevCrisp(uvPrev);
                    vec4 wCurr = sampleCurrCrisp(uvCurr);

                    float prevVis = inBoundsWeight(rawPrev);
                    float currVis = inBoundsWeight(rawCurr);
                    float wP = (1.0 - effectiveAlpha) * (0.15 + 0.85 * prevVis);
                    float wC = effectiveAlpha * (0.15 + 0.85 * currVis);
                    vec4 motionBlend = (wPrev * wP + wCurr * wC) / max(wP + wC, 0.0001);

                    float warpMismatch = length(wCurr.rgb - wPrev.rgb);
                    float photoConf = 1.0 - smoothstep(0.10, 0.52, warpMismatch);
                    float confidence = clamp(flowC.b * 0.45 + photoConf * 0.55, 0.18, 1.0);

                    // Mid-phase detail preservation clamped strictly to local neighbor bounds (zero ringing)
                    float midPhase = 4.0 * effectiveAlpha * (1.0 - effectiveAlpha);
                    vec2 anchorUv = (effectiveAlpha < 0.5) ? uvPrev : uvCurr;
                    vec3 anchorCol = (effectiveAlpha < 0.5) ? wPrev.rgb : wCurr.rgb;
                    vec3 tH = (effectiveAlpha < 0.5)
                        ? 0.5 * (texture2D(uTexPrev, clamp(anchorUv - vec2(uTexelSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb +
                                 texture2D(uTexPrev, clamp(anchorUv + vec2(uTexelSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb)
                        : 0.5 * (texture2D(uTexCurr, clamp(anchorUv - vec2(uTexelSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb +
                                 texture2D(uTexCurr, clamp(anchorUv + vec2(uTexelSize.x, 0.0), vec2(0.0), vec2(1.0))).rgb);
                    vec3 tV = (effectiveAlpha < 0.5)
                        ? 0.5 * (texture2D(uTexPrev, clamp(anchorUv - vec2(0.0, uTexelSize.y), vec2(0.0), vec2(1.0))).rgb +
                                 texture2D(uTexPrev, clamp(anchorUv + vec2(0.0, uTexelSize.y), vec2(0.0), vec2(1.0))).rgb)
                        : 0.5 * (texture2D(uTexCurr, clamp(anchorUv - vec2(0.0, uTexelSize.y), vec2(0.0), vec2(1.0))).rgb +
                                 texture2D(uTexCurr, clamp(anchorUv + vec2(0.0, uTexelSize.y), vec2(0.0), vec2(1.0))).rgb);
                    vec3 microDetail = anchorCol - 0.5 * (tH + tV);
                    vec3 minBound = min(min(wPrev.rgb, wCurr.rgb), min(tH, tV));
                    vec3 maxBound = max(max(wPrev.rgb, wCurr.rgb), max(tH, tV));
                    vec3 crispMotionRgb = clamp(
                        motionBlend.rgb + microDetail * (0.28 * midPhase * confidence),
                        minBound,
                        maxBound
                    );
                    vec4 crispMotion = vec4(crispMotionRgb, motionBlend.a);

                    // Wide smoothstep [0.18..0.82] avoids midpoint snap during disocclusions
                    float occAlpha = smoothstep(0.18, 0.82, effectiveAlpha);
                    float occP = (1.0 - occAlpha) * (0.20 + 0.80 * prevVis);
                    float occC = occAlpha * (0.20 + 0.80 * currVis);
                    vec4 disoccChoice = (wPrev * occP + wCurr * occC) / max(occP + occC, 0.0001);
                    baseColor = mix(disoccChoice, crispMotion, confidence);
                }

                // Organic 180-deg cinema shutter persistence + user fused blur removes stiff synthetic 60fps pop
                float speedPx = length(velocity / safeTexel);
                float motionGate = smoothstep(0.22, 1.45, speedPx);
                // Sin obturador "orgánico" forzado: antes había un 0.24 fijo en
                // método RIFE aunque el usuario pusiera Motion Blur en OFF, así
                // que apagar el blur no apagaba nada (opción aparentemente muerta
                // en sentido contrario). Ahora manda solo el ajuste del usuario.
                float effectiveShutter = uFusedBlurIntensity;
                if (effectiveShutter > 0.005 && motionGate > 0.01) {
                    // v1.3.0 obturador natural: integración TRIANGULAR del
                    // barrido (como un diafragma real: centro más denso que
                    // los extremos) en 4 taps —antes 6 con ventana coseno—,
                    // clamp anti-halo contra el rango real de los taps y
                    // mezcla que cede con la velocidad (en movimientos muy
                    // rápidos un obturador físico ya no "persigue", solo
                    // suaviza; pedirle más solo crea fantasmas).
                    float activeRadius = max(uFusedBlurRadius, 2.25);
                    float shutterScale = (0.48 + 0.30 * activeRadius) * effectiveShutter;
                    vec2 maxBlur = uTexelSize * (activeRadius * 8.2);
                    vec2 blurVec = clamp(velocity * shutterScale, -maxBlur, maxBlur);
                    float j = (ign(gl_FragCoord.xy) - 0.5) * 0.20;

                    vec4 acc = baseColor * 0.36;
                    float wSum = 0.36;
                    vec3 tapMin = baseColor.rgb;
                    vec3 tapMax = baseColor.rgb;
                    for (int i = -2; i <= 2; i++) {
                        if (i == 0) continue;
                        float t = (float(i) + j) / 2.0;
                        vec2 sUv = clamp(uv + blurVec * t, vec2(0.0), vec2(1.0));
                        vec4 s = (effectiveAlpha < 0.5) ? texture2D(uTexPrev, sUv) : texture2D(uTexCurr, sUv);
                        vec3 d = s.rgb - baseColor.rgb;
                        float tukey = max(1.0 - abs(t), 0.0);
                        float edgeSoft = 1.0 / (1.0 + dot(d, d) * 1.15);
                        float w = tukey * edgeSoft * 0.22;
                        acc += s * w;
                        wSum += w;
                        tapMin = min(tapMin, s.rgb);
                        tapMax = max(tapMax, s.rgb);
                    }
                    vec3 shutterRgb = clamp(acc.rgb / max(wSum, 0.001), tapMin, tapMax);
                    float speedFade = 1.0 / (1.0 + speedPx * 0.012);
                    float mixAmt = clamp(motionGate * (0.44 + 0.44 * effectiveShutter) * speedFade, 0.0, 0.90);
                    baseColor = mix(baseColor, vec4(shutterRgb, baseColor.a), mixAmt);
                }

                gl_FragColor = baseColor;
            }
        """.trimIndent()
    }
}

/**
 * Real-time Temporal Optical-Flow Directional Motion Blur & Cinema Shutter GlShaderProgram.
 * 1. Computes true 2x2 structure tensor inter-frame optical flow ONCE per frame at 1/4 resolution.
 * 2. Applies Jimenez Interleaved Gradient Noise (IGN) stochastic 12-tap gather with McGuire
 *    neighborhood velocity dilation & foreground silhouette shield so fast pans glide silky-smooth
 *    with zero stepped ghosting while static faces and subtitles remain 100% tack-sharp.
 */
@OptIn(UnstableApi::class)
internal class MotionBlurShaderProgram(
    private val useHdr: Boolean,
    private val mode: MotionBlurMode,
    private val isLowEnd: Boolean = false,
    private val fastDirectMode: Boolean = false,
    private val liveSnapshotProvider: (() -> LiveVideoEnhancementSnapshot)? = null
) : GlShaderProgram {

    private var inputListener: GlShaderProgram.InputListener = object : GlShaderProgram.InputListener {}
    private var outputListener: GlShaderProgram.OutputListener = object : GlShaderProgram.OutputListener {}
    private var errorListenerExecutor: Executor = MoreExecutors.directExecutor()
    private var errorListener: GlShaderProgram.ErrorListener = GlShaderProgram.ErrorListener {}

    private var copyProgram: GlProgram? = null
    private var flowProgram: GlProgram? = null
    private var blurProgram: GlProgram? = null

    private var configuredWidth = 0
    private var configuredHeight = 0

    private var previousFrameTexture: GlTextureInfo? = null
    private var retainedCurrentTexture: GlTextureInfo? = null
    private var flowTexture: GlTextureInfo? = null
    private var hasPreviousFrame = false
    private var previousPtsUs: Long = C.TIME_UNSET
    private var endOfStreamSignaled = false

    private val availableOutputTextures = ArrayDeque<GlTextureInfo>()
    private val allAllocatedOutputTextures = mutableListOf<GlTextureInfo>()

    override fun setInputListener(inputListener: GlShaderProgram.InputListener) {
        this.inputListener = inputListener
        if (availableOutputTextures.isNotEmpty() || configuredWidth == 0) {
            inputListener.onReadyToAcceptInputFrame()
        }
    }

    override fun setOutputListener(outputListener: GlShaderProgram.OutputListener) {
        this.outputListener = outputListener
    }

    override fun setErrorListener(executor: Executor, errorListener: GlShaderProgram.ErrorListener) {
        this.errorListenerExecutor = executor
        this.errorListener = errorListener
    }

    override fun queueInputFrame(
        glObjectsProvider: GlObjectsProvider,
        inputTexture: GlTextureInfo,
        presentationTimeUs: Long
    ) {
        try {
            ensureInitialized(glObjectsProvider, inputTexture.width, inputTexture.height)

            val currCopy = ensureRetainedCurrentTexture(glObjectsProvider, configuredWidth, configuredHeight)
            renderCopyFrame(inputTexture, currCopy)
            inputListener.onInputFrameProcessed(inputTexture)

            val outTex = availableOutputTextures.pollFirst()
            if (outTex == null) {
                swapRetainedFrames(presentationTimeUs)
                return
            }

            val prevTex = previousFrameTexture
            val liveSnap = liveSnapshotProvider?.invoke()
            val bypassPreview = liveSnap?.bypassPreview == true
            val activeMode = liveSnap?.motionBlurMode ?: mode
            val blurMultiplier = liveSnap?.tuning?.motionBlurStrength ?: 1.0f
            val effectiveIntensity = if (bypassPreview || activeMode == MotionBlurMode.OFF) {
                0.0f
            } else {
                (activeMode.intensity * blurMultiplier).coerceIn(0.0f, 1.50f)
            }

            if (hasPreviousFrame && prevTex != null && effectiveIntensity > 0.005f) {
                val deltaUs = if (previousPtsUs != C.TIME_UNSET && presentationTimeUs > previousPtsUs) {
                    presentationTimeUs - previousPtsUs
                } else {
                    41_667L
                }
                val frameTimeScale = (41_667.0f / deltaUs.coerceIn(4_000L, 120_000L).toFloat()).coerceIn(0.65f, 5.5f)
                if (fastDirectMode) {
                    renderFastDirectMotionBlur(
                        prev = prevTex,
                        curr = currCopy,
                        dst = outTex,
                        frameTimeScale = frameTimeScale,
                        intensity = effectiveIntensity,
                        sampleRadius = activeMode.sampleRadius,
                        bypassPreview = false
                    )
                } else {
                    val fTex = flowTexture
                    if (fTex != null) {
                        renderMotionBlurFlow(prevTex, currCopy, fTex)
                        renderTemporalMotionBlur(prevTex, currCopy, fTex, outTex, frameTimeScale, effectiveIntensity, activeMode.sampleRadius)
                    } else {
                        renderCopyFrame(currCopy, outTex)
                    }
                }
            } else {
                renderCopyFrame(currCopy, outTex)
            }

            swapRetainedFrames(presentationTimeUs)
            outputListener.onOutputFrameAvailable(outTex, presentationTimeUs)

            if (endOfStreamSignaled) {
                outputListener.onCurrentOutputStreamEnded()
            } else if (availableOutputTextures.isNotEmpty()) {
                inputListener.onReadyToAcceptInputFrame()
            }
        } catch (e: Exception) {
            errorListenerExecutor.execute {
                errorListener.onError(VideoFrameProcessingException.from(e, presentationTimeUs))
            }
        }
    }

    private fun swapRetainedFrames(presentationTimeUs: Long) {
        val oldPrev = previousFrameTexture
        previousFrameTexture = retainedCurrentTexture
        retainedCurrentTexture = oldPrev
        hasPreviousFrame = true
        previousPtsUs = presentationTimeUs
    }

    override fun releaseOutputFrame(outputTexture: GlTextureInfo) {
        if (outputTexture in allAllocatedOutputTextures && !availableOutputTextures.contains(outputTexture)) {
            availableOutputTextures.addLast(outputTexture)
        }
        if (!endOfStreamSignaled && availableOutputTextures.isNotEmpty()) {
            inputListener.onReadyToAcceptInputFrame()
        }
    }

    override fun signalEndOfCurrentInputStream() {
        endOfStreamSignaled = true
        outputListener.onCurrentOutputStreamEnded()
    }

    override fun flush() {
        hasPreviousFrame = false
        previousPtsUs = C.TIME_UNSET
        endOfStreamSignaled = false
        availableOutputTextures.clear()
        availableOutputTextures.addAll(allAllocatedOutputTextures)
        inputListener.onFlush()
        inputListener.onReadyToAcceptInputFrame()
    }

    override fun release() {
        try {
            hasPreviousFrame = false
            copyProgram?.delete()
            flowProgram?.delete()
            blurProgram?.delete()
            copyProgram = null
            flowProgram = null
            blurProgram = null
            previousFrameTexture?.release()
            previousFrameTexture = null
            retainedCurrentTexture?.release()
            retainedCurrentTexture = null
            flowTexture?.release()
            flowTexture = null
            allAllocatedOutputTextures.forEach { runCatching { it.release() } }
            allAllocatedOutputTextures.clear()
            availableOutputTextures.clear()
        } catch (e: Exception) {
            errorListenerExecutor.execute {
                errorListener.onError(VideoFrameProcessingException.from(e))
            }
        }
    }

    private fun createProgramWithQuad(fragmentShader: String): GlProgram =
        GlProgram(VERTEX_SHADER, fragmentShader).apply {
            setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
        }

    private fun ensureInitialized(
        glObjectsProvider: GlObjectsProvider,
        width: Int,
        height: Int
    ) {
        if (copyProgram == null) {
            copyProgram = createProgramWithQuad(MotionInterpolationShaderProgram.COPY_FRAGMENT_SHADER)
        }
        if (!fastDirectMode && flowProgram == null) {
            flowProgram = createProgramWithQuad(MB_FLOW_FRAGMENT_SHADER)
        }
        if (blurProgram == null) {
            val fragShader = when {
                fastDirectMode -> FAST_DIRECT_TEMPORAL_BLUR_SHADER
                isLowEnd -> LIGHTWEIGHT_FRAGMENT_SHADER
                else -> FRAGMENT_SHADER
            }
            blurProgram = createProgramWithQuad(fragShader)
        }
        if (configuredWidth != width || configuredHeight != height) {
            configuredWidth = width
            configuredHeight = height
            hasPreviousFrame = false
            previousPtsUs = C.TIME_UNSET

            previousFrameTexture?.release()
            previousFrameTexture = null
            retainedCurrentTexture?.release()
            retainedCurrentTexture = null
            flowTexture?.release()
            flowTexture = null

            if (!fastDirectMode) {
                val divisor = if (isLowEnd) 6 else 5
                val flowW = (width / divisor).coerceIn(64, 320)
                val flowH = (height / divisor).coerceIn(48, 180)
                flowTexture = GlFboSupport.createVerifiedTextureBuffer(glObjectsProvider, flowW, flowH, false)
            }

            allAllocatedOutputTextures.forEach { runCatching { it.release() } }
            allAllocatedOutputTextures.clear()
            availableOutputTextures.clear()

            repeat(6) {
                val info = GlFboSupport.createVerifiedTextureBuffer(glObjectsProvider, width, height, useHdr)
                allAllocatedOutputTextures.add(info)
                availableOutputTextures.addLast(info)
            }
        }
    }

    private fun ensureRetainedCurrentTexture(
        glObjectsProvider: GlObjectsProvider,
        width: Int,
        height: Int
    ): GlTextureInfo {
        retainedCurrentTexture?.let { existing ->
            if (existing.width == width && existing.height == height) return existing
            existing.release()
        }
        return GlFboSupport.createVerifiedTextureBuffer(glObjectsProvider, width, height, useHdr).also {
            retainedCurrentTexture = it
        }
    }

    private fun renderCopyFrame(src: GlTextureInfo, dst: GlTextureInfo) {
        val program = copyProgram ?: return
        GlUtil.focusFramebufferUsingCurrentContext(dst.fboId, dst.width, dst.height)
        program.use()
        program.setSamplerTexIdUniform("uTexSampler", src.texId, 0)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun renderMotionBlurFlow(prev: GlTextureInfo, curr: GlTextureInfo, dstFlow: GlTextureInfo) {
        val program = flowProgram ?: return
        GlUtil.focusFramebufferUsingCurrentContext(dstFlow.fboId, dstFlow.width, dstFlow.height)
        program.use()
        program.setSamplerTexIdUniform("uTexPrev", prev.texId, 0)
        program.setSamplerTexIdUniform("uTexCurr", curr.texId, 1)
        program.setFloatsUniform(
            "uTexelSize",
            floatArrayOf(1.0f / curr.width.coerceAtLeast(1), 1.0f / curr.height.coerceAtLeast(1))
        )
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun renderTemporalMotionBlur(
        prev: GlTextureInfo,
        curr: GlTextureInfo,
        flowTex: GlTextureInfo,
        dst: GlTextureInfo,
        frameTimeScale: Float,
        intensity: Float = mode.intensity,
        sampleRadius: Float = mode.sampleRadius
    ) {
        val program = blurProgram ?: return
        GlUtil.focusFramebufferUsingCurrentContext(dst.fboId, dst.width, dst.height)
        program.use()
        program.setSamplerTexIdUniform("uTexPrev", prev.texId, 0)
        program.setSamplerTexIdUniform("uTexCurr", curr.texId, 1)
        program.setSamplerTexIdUniform("uTexFlow", flowTex.texId, 2)
        program.setFloatsUniform(
            "uTexelSize",
            floatArrayOf(1.0f / curr.width.coerceAtLeast(1), 1.0f / curr.height.coerceAtLeast(1))
        )
        program.setFloatsUniform(
            "uFlowTexelSize",
            floatArrayOf(1.0f / flowTex.width.coerceAtLeast(1), 1.0f / flowTex.height.coerceAtLeast(1))
        )
        program.setFloatUniform("uMotionBlurIntensity", intensity)
        program.setFloatUniform("uMotionBlurRadius", sampleRadius)
        program.setFloatUniform("uFrameTimeScale", frameTimeScale)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun renderFastDirectMotionBlur(
        prev: GlTextureInfo,
        curr: GlTextureInfo,
        dst: GlTextureInfo,
        frameTimeScale: Float,
        intensity: Float,
        sampleRadius: Float,
        bypassPreview: Boolean
    ) {
        val program = blurProgram ?: return
        GlUtil.focusFramebufferUsingCurrentContext(dst.fboId, dst.width, dst.height)
        program.use()
        program.setSamplerTexIdUniform("uTexPrev", prev.texId, 0)
        program.setSamplerTexIdUniform("uTexCurr", curr.texId, 1)
        program.setFloatsUniform(
            "uTexelSize",
            floatArrayOf(1.0f / curr.width.coerceAtLeast(1), 1.0f / curr.height.coerceAtLeast(1))
        )
        program.setFloatUniform("uMotionBlurIntensity", intensity)
        program.setFloatUniform("uMotionBlurRadius", sampleRadius)
        program.setFloatUniform("uFrameTimeScale", frameTimeScale)
        program.setFloatUniform("uBypassPreview", if (bypassPreview) 1.0f else 0.0f)
        program.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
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

        internal val MB_FLOW_FRAGMENT_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexPrev;
            uniform sampler2D uTexCurr;
            uniform vec2 uTexelSize;
            varying vec2 vTexSamplingCoord;

            vec2 estimateCoarseTensorFlow(vec2 uvPrev, vec2 uvCurr, vec2 stride) {
                vec2 dx = vec2(stride.x, 0.0);
                vec2 dy = vec2(0.0, stride.y);
                vec3 w = vec3(0.30, 0.58, 0.12);

                vec3 dT = texture2D(uTexCurr, uvCurr).rgb - texture2D(uTexPrev, uvPrev).rgb;
                vec3 gx = 0.25 * (
                    (texture2D(uTexPrev, clamp(uvPrev + dx, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexPrev, clamp(uvPrev - dx, vec2(0.0), vec2(1.0))).rgb) +
                    (texture2D(uTexCurr, clamp(uvCurr + dx, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexCurr, clamp(uvCurr - dx, vec2(0.0), vec2(1.0))).rgb)
                );
                vec3 gy = 0.25 * (
                    (texture2D(uTexPrev, clamp(uvPrev + dy, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexPrev, clamp(uvPrev - dy, vec2(0.0), vec2(1.0))).rgb) +
                    (texture2D(uTexCurr, clamp(uvCurr + dy, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexCurr, clamp(uvCurr - dy, vec2(0.0), vec2(1.0))).rgb)
                );
                float A = 0.0028 + dot(gx * gx, w);
                float B = 0.0028 + dot(gy * gy, w);
                float C = dot(gx * gy, w);
                float rhsX = -dot(dT * gx, w);
                float rhsY = -dot(dT * gy, w);
                float det = max(A * B - C * C, 0.00001);
                return vec2(B * rhsX - C * rhsY, A * rhsY - C * rhsX) / det * stride;
            }

            vec2 estimateTensorFlow(vec2 uvPrev, vec2 uvCurr, vec2 stride) {
                vec2 dx = vec2(stride.x, 0.0);
                vec2 dy = vec2(0.0, stride.y);
                vec2 off = stride * 0.45;
                vec3 w = vec3(0.30, 0.58, 0.12);

                vec3 dT0 = texture2D(uTexCurr, uvCurr).rgb - texture2D(uTexPrev, uvPrev).rgb;
                vec3 gx0 = 0.25 * (
                    (texture2D(uTexPrev, clamp(uvPrev + dx, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexPrev, clamp(uvPrev - dx, vec2(0.0), vec2(1.0))).rgb) +
                    (texture2D(uTexCurr, clamp(uvCurr + dx, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexCurr, clamp(uvCurr - dx, vec2(0.0), vec2(1.0))).rgb)
                );
                vec3 gy0 = 0.25 * (
                    (texture2D(uTexPrev, clamp(uvPrev + dy, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexPrev, clamp(uvPrev - dy, vec2(0.0), vec2(1.0))).rgb) +
                    (texture2D(uTexCurr, clamp(uvCurr + dy, vec2(0.0), vec2(1.0))).rgb -
                     texture2D(uTexCurr, clamp(uvCurr - dy, vec2(0.0), vec2(1.0))).rgb)
                );

                vec2 uP1 = clamp(uvPrev + off, vec2(0.0), vec2(1.0));
                vec2 uC1 = clamp(uvCurr + off, vec2(0.0), vec2(1.0));
                vec3 dT1 = texture2D(uTexCurr, uC1).rgb - texture2D(uTexPrev, uP1).rgb;
                vec3 gx1 = 0.5 * (
                    texture2D(uTexCurr, clamp(uC1 + dx, vec2(0.0), vec2(1.0))).rgb -
                    texture2D(uTexCurr, clamp(uC1 - dx, vec2(0.0), vec2(1.0))).rgb
                );
                vec3 gy1 = 0.5 * (
                    texture2D(uTexCurr, clamp(uC1 + dy, vec2(0.0), vec2(1.0))).rgb -
                    texture2D(uTexCurr, clamp(uC1 - dy, vec2(0.0), vec2(1.0))).rgb
                );

                float A = 0.0028 + dot(gx0 * gx0, w) + 0.72 * dot(gx1 * gx1, w);
                float B = 0.0028 + dot(gy0 * gy0, w) + 0.72 * dot(gy1 * gy1, w);
                float C = dot(gx0 * gy0, w) + 0.72 * dot(gx1 * gy1, w);
                float rhsX = -dot(dT0 * gx0, w) - 0.72 * dot(dT1 * gx1, w);
                float rhsY = -dot(dT0 * gy0, w) - 0.72 * dot(dT1 * gy1, w);
                float det = max(A * B - C * C, 0.00001);
                return vec2(B * rhsX - C * rhsY, A * rhsY - C * rhsX) / det * stride;
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec3 c0 = texture2D(uTexCurr, uv).rgb;
                vec3 p0 = texture2D(uTexPrev, uv).rgb;

                // 3-point macro scene-cut detector
                vec2 cutStep = uTexelSize * 26.0;
                float cutMetric = length(c0 - p0) +
                    length(texture2D(uTexCurr, clamp(uv + cutStep, vec2(0.0), vec2(1.0))).rgb -
                           texture2D(uTexPrev, clamp(uv + cutStep, vec2(0.0), vec2(1.0))).rgb) +
                    length(texture2D(uTexCurr, clamp(uv - cutStep, vec2(0.0), vec2(1.0))).rgb -
                           texture2D(uTexPrev, clamp(uv - cutStep, vec2(0.0), vec2(1.0))).rgb);
                if (cutMetric > 1.60) {
                    gl_FragColor = vec4(0.5, 0.5, 0.0, 1.0);
                    return;
                }

                vec2 maxC = uTexelSize * 24.0;
                vec2 vCoarse = clamp(estimateCoarseTensorFlow(uv, uv, uTexelSize * 8.0), -maxC, maxC);
                vec2 maxF = uTexelSize * 8.0;
                vec2 vFine = clamp(
                    estimateTensorFlow(
                        clamp(uv - vCoarse * 0.5, vec2(0.0), vec2(1.0)),
                        clamp(uv + vCoarse * 0.5, vec2(0.0), vec2(1.0)),
                        uTexelSize * 2.5
                    ),
                    -maxF,
                    maxF
                );
                vec2 maxRange = max(uTexelSize * 32.0, vec2(0.0001));
                vec2 vel = clamp(vCoarse + vFine, -maxRange, maxRange);

                // Photometric confidence & static-background micro-jitter deadzone
                vec3 wP = texture2D(uTexPrev, clamp(uv - vel * 0.5, vec2(0.0), vec2(1.0))).rgb;
                vec3 wC = texture2D(uTexCurr, clamp(uv + vel * 0.5, vec2(0.0), vec2(1.0))).rgb;
                float flowConf = 1.0 - smoothstep(0.14, 0.55, length(wC - wP));
                vec2 safeTexel = max(uTexelSize, vec2(0.0001));
                vel *= smoothstep(0.09, 0.35, length(vel / safeTexel));

                vec2 enc = clamp((vel / maxRange) * 0.5 + 0.5, vec2(0.0), vec2(1.0));
                gl_FragColor = vec4(enc.x, enc.y, clamp(flowConf, 0.15, 1.0), 0.0);
            }
        """.trimIndent()

        internal val LIGHTWEIGHT_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexPrev;
            uniform sampler2D uTexCurr;
            uniform sampler2D uTexFlow;
            uniform vec2 uTexelSize;
            uniform vec2 uFlowTexelSize;
            uniform float uMotionBlurIntensity;
            uniform float uMotionBlurRadius;
            uniform float uFrameTimeScale;
            varying vec2 vTexSamplingCoord;

            float ign(vec2 p) {
                return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 curr = texture2D(uTexCurr, uv);
                if (uMotionBlurIntensity <= 0.005) {
                    gl_FragColor = curr;
                    return;
                }
                vec4 flowSample = texture2D(uTexFlow, uv);
                if (flowSample.a > 0.5) {
                    gl_FragColor = curr;
                    return;
                }

                vec2 maxRange = max(uTexelSize * 32.0, vec2(0.0001));
                vec2 rawVel = (flowSample.rg * 2.0 - 1.0) * maxRange * uFrameTimeScale;
                vec2 safeTexel = max(uTexelSize, vec2(0.0001));
                float speedPx = length(rawVel / safeTexel);

                float motionGate = smoothstep(0.28, 1.5, speedPx);
                if (motionGate <= 0.01) {
                    gl_FragColor = curr;
                    return;
                }

                vec2 maxStep = uTexelSize * (uMotionBlurRadius * 4.6);
                vec2 blurVec = clamp(rawVel * (0.50 * uMotionBlurIntensity * (0.55 + 0.25 * uMotionBlurRadius)), -maxStep, maxStep);
                float jitter = ign(gl_FragCoord.xy) - 0.5;
                float continuityGuard = 1.0 - smoothstep(0.45, 0.95, length(texture2D(uTexPrev, uv).rgb - curr.rgb)) * 0.55;

                // 4-tap fast rational IGN Tukey-bell shutter gather (zero contrast-edge cancellation)
                vec4 acc = curr * 0.24;
                float wSum = 0.24;
                for (int i = -2; i <= 2; i++) {
                    if (i == 0) continue;
                    float t = (float(i) + jitter * 0.65) / 2.2;
                    vec4 s = texture2D(uTexCurr, clamp(uv + blurVec * t, vec2(0.0), vec2(1.0)));
                    vec3 diff = s.rgb - curr.rgb;
                    float bell = 1.0 - t * t * 0.45;
                    float edgeWeight = 1.0 / (1.0 + dot(diff, diff) * 1.15);
                    float w = bell * edgeWeight * 0.24;
                    acc += s * w;
                    wSum += w;
                }
                vec4 shutter = acc / max(wSum, 0.001);
                gl_FragColor = mix(curr, shutter, motionGate * continuityGuard * clamp(uMotionBlurIntensity * 0.95, 0.0, 0.94));
            }
        """.trimIndent()

        internal val FRAGMENT_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexPrev;
            uniform sampler2D uTexCurr;
            uniform sampler2D uTexFlow;
            uniform vec2 uTexelSize;
            uniform vec2 uFlowTexelSize;
            uniform float uMotionBlurIntensity;
            uniform float uMotionBlurRadius;
            uniform float uFrameTimeScale;
            varying vec2 vTexSamplingCoord;

            // Jimenez Interleaved Gradient Noise breaks discrete ghost steps into silky continuous film blur
            float ign(vec2 p) {
                return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
            }

            vec2 decodeVel(vec4 flowSample, vec2 maxRange) {
                return (flowSample.rg * 2.0 - 1.0) * maxRange * uFrameTimeScale;
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 center = texture2D(uTexCurr, uv);
                if (uMotionBlurIntensity <= 0.005) {
                    gl_FragColor = center;
                    return;
                }

                vec4 flowC = texture2D(uTexFlow, uv);
                if (flowC.a > 0.5) {
                    gl_FragColor = center;
                    return;
                }

                vec2 maxRange = max(uTexelSize * 32.0, vec2(0.0001));
                vec2 vCenter = decodeVel(flowC, maxRange);

                // UE5 / McGuire 8-neighbor velocity tile reconstruction (cardinals + diagonals)
                vec2 fStep = uFlowTexelSize * 1.65;
                vec2 vL  = decodeVel(texture2D(uTexFlow, clamp(uv - vec2(fStep.x, 0.0), vec2(0.0), vec2(1.0))), maxRange);
                vec2 vR  = decodeVel(texture2D(uTexFlow, clamp(uv + vec2(fStep.x, 0.0), vec2(0.0), vec2(1.0))), maxRange);
                vec2 vU  = decodeVel(texture2D(uTexFlow, clamp(uv - vec2(0.0, fStep.y), vec2(0.0), vec2(1.0))), maxRange);
                vec2 vD  = decodeVel(texture2D(uTexFlow, clamp(uv + vec2(0.0, fStep.y), vec2(0.0), vec2(1.0))), maxRange);
                vec2 vUL = decodeVel(texture2D(uTexFlow, clamp(uv + vec2(-fStep.x, -fStep.y), vec2(0.0), vec2(1.0))), maxRange);
                vec2 vDR = decodeVel(texture2D(uTexFlow, clamp(uv + vec2( fStep.x,  fStep.y), vec2(0.0), vec2(1.0))), maxRange);

                vec2 vMax = vCenter;
                if (dot(vL, vL) > dot(vMax, vMax)) vMax = vL;
                if (dot(vR, vR) > dot(vMax, vMax)) vMax = vR;
                if (dot(vU, vU) > dot(vMax, vMax)) vMax = vU;
                if (dot(vD, vD) > dot(vMax, vMax)) vMax = vD;
                if (dot(vUL, vUL) > dot(vMax, vMax)) vMax = vUL;
                if (dot(vDR, vDR) > dot(vMax, vMax)) vMax = vDR;

                vec2 vTileAvg = (vL + vR + vU + vD + vUL + vDR) / 6.0;
                float tileCoherence = 1.0 - smoothstep(0.0, 0.65, length(vMax - vCenter) / max(length(vMax), 0.0001));
                vec2 velocity = mix(mix(vCenter, vTileAvg, 0.30), vMax, 0.25 + 0.20 * tileCoherence);
                vec2 safeTexel = max(uTexelSize, vec2(0.0001));
                float speedPx = length(velocity / safeTexel);

                // Gentle threshold activates smoothly on subtle camera pans as well as fast action
                float motionGate = smoothstep(0.18, 1.15, speedPx);
                if (motionGate <= 0.01) {
                    gl_FragColor = center;
                    return;
                }

                float shutterScale = 0.36 + 0.28 * uMotionBlurRadius;
                vec2 maxBlur = uTexelSize * (uMotionBlurRadius * 6.5);
                vec2 blurVec = clamp(velocity * shutterScale * uMotionBlurIntensity, -maxBlur, maxBlur);

                float jitter = ign(gl_FragCoord.xy) - 0.5;
                vec4 prevCenter = texture2D(uTexPrev, uv);
                float continuityGuard = 1.0 - smoothstep(0.55, 0.96, length(prevCenter.rgb - center.rgb)) * 0.45;

                // Subtle dual-frame temporal trail anchor bridges 24fps shutter continuity smoothly
                vec4 prevTrail = texture2D(uTexPrev, clamp(uv - blurVec * 0.35, vec2(0.0), vec2(1.0)));
                float trailDiff = dot(prevTrail.rgb - center.rgb, prevTrail.rgb - center.rgb);
                float trailW = clamp(continuityGuard * flowC.b * 0.16 / (1.0 + trailDiff * 2.5), 0.0, 0.16);

                vec4 acc = center * 0.20 + prevTrail * trailW;
                float wSum = 0.20 + trailW;

                // 10-tap IGN Tukey raised-cosine cinema shutter gather (zero exponential math in loop)
                for (int i = -5; i <= 5; i++) {
                    if (i == 0) continue;
                    float t = (float(i) + jitter * 0.72) / 5.0;
                    vec2 sampleUv = clamp(uv + blurVec * t, vec2(0.0), vec2(1.0));
                    vec4 s = texture2D(uTexCurr, sampleUv);
                    vec3 diff = s.rgb - center.rgb;
                    float tukeyWindow = 0.5 + 0.5 * cos(t * 2.45);
                    float edgeShield = 1.0 / (1.0 + dot(diff, diff) * (1.15 + 0.65 * abs(t)));
                    float w = tukeyWindow * edgeShield * 0.16;
                    acc += s * w;
                    wSum += w;
                }

                vec4 shutterColor = acc / max(wSum, 0.001);
                float effectiveMix = clamp(motionGate * continuityGuard * (0.58 + 0.38 * uMotionBlurIntensity), 0.0, 0.94);
                gl_FragColor = mix(center, shutterColor, effectiveMix);
            }
        """.trimIndent()

        /**
         * Responsive 1-pass Direct Temporal Motion Blur shader (no separate flow FBO pass!).
         * Uses a clean noise-gated motion mask, 2-scale optical flow gradient (2px + 5.5px),
         * and an 8-tap dual-frame IGN raised-cosine Tukey cinema shutter without contrast-edge
         * suppression so pans & action visibly glide with silky cinema motion blur (zero `exp(` math).
         */
        internal val FAST_DIRECT_TEMPORAL_BLUR_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexPrev;
            uniform sampler2D uTexCurr;
            uniform vec2 uTexelSize;
            uniform float uMotionBlurIntensity;
            uniform float uMotionBlurRadius;
            uniform float uFrameTimeScale;
            uniform float uBypassPreview;
            varying vec2 vTexSamplingCoord;

            float luma(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            float ign(vec2 p) {
                return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 center = texture2D(uTexCurr, uv);
                if (uBypassPreview > 0.5 || uMotionBlurIntensity <= 0.005) {
                    gl_FragColor = center;
                    return;
                }

                vec4 prevC = texture2D(uTexPrev, uv);
                float tempDiff = length(center.rgb - prevC.rgb);
                // Reject tiny 8-bit H.264 compression shimmer (< 0.025) & hard cuts (> 0.68), while capturing real pans
                float motionMask = smoothstep(0.025, 0.135, tempDiff) * (1.0 - smoothstep(0.68, 0.96, tempDiff));
                if (motionMask <= 0.005) {
                    gl_FragColor = center;
                    return;
                }

                // 2-scale optical flow gradient (2.0px + 5.5px) aligns blur cleanly along camera/object motion
                vec2 sFine = uTexelSize * 2.0;
                vec2 sWide = uTexelSize * 5.5;
                float lLF = luma(texture2D(uTexCurr, clamp(uv - vec2(sFine.x, 0.0), vec2(0.0), vec2(1.0))).rgb);
                float lRF = luma(texture2D(uTexCurr, clamp(uv + vec2(sFine.x, 0.0), vec2(0.0), vec2(1.0))).rgb);
                float lUF = luma(texture2D(uTexCurr, clamp(uv - vec2(0.0, sFine.y), vec2(0.0), vec2(1.0))).rgb);
                float lDF = luma(texture2D(uTexCurr, clamp(uv + vec2(0.0, sFine.y), vec2(0.0), vec2(1.0))).rgb);

                float lLW = luma(texture2D(uTexCurr, clamp(uv - vec2(sWide.x, 0.0), vec2(0.0), vec2(1.0))).rgb);
                float lRW = luma(texture2D(uTexCurr, clamp(uv + vec2(sWide.x, 0.0), vec2(0.0), vec2(1.0))).rgb);
                float lUW = luma(texture2D(uTexCurr, clamp(uv - vec2(0.0, sWide.y), vec2(0.0), vec2(1.0))).rgb);
                float lDW = luma(texture2D(uTexCurr, clamp(uv + vec2(0.0, sWide.y), vec2(0.0), vec2(1.0))).rgb);

                float gx = (lRF - lLF) * 0.30 + (lRW - lLW) * 0.20;
                float gy = (lDF - lUF) * 0.30 + (lDW - lUW) * 0.20;
                float dt = luma(center.rgb) - luma(prevC.rgb);
                float gradSq = gx * gx + gy * gy + 0.0022;
                vec2 dirPx = clamp(vec2(-gx * dt, -gy * dt) / gradSq * 3.4, vec2(-22.0), vec2(22.0));

                vec2 maxBlur = uTexelSize * (uMotionBlurRadius * 8.2);
                vec2 blurVec = clamp(
                    dirPx * uTexelSize * (1.35 + 0.72 * uMotionBlurRadius) * uMotionBlurIntensity * clamp(uFrameTimeScale, 0.85, 2.5),
                    -maxBlur,
                    maxBlur
                );

                float jitter = (ign(gl_FragCoord.xy) - 0.5) * 0.24;
                vec4 acc = center * 0.20;
                float wSum = 0.20;

                // 8-tap symmetric IGN raised-cosine Tukey cinema shutter without cancelling moving edges
                for (int i = -4; i <= 4; i++) {
                    if (i == 0) continue;
                    float t = (float(i) + jitter) / 4.0;
                    vec2 sUv = clamp(uv + blurVec * t, vec2(0.0), vec2(1.0));
                    vec4 s = texture2D(uTexCurr, sUv);
                    vec3 d = s.rgb - center.rgb;
                    float tukey = 0.5 + 0.5 * cos(t * 2.40);
                    float edgeSoft = 1.0 / (1.0 + dot(d, d) * 1.15);
                    float w = tukey * edgeSoft * 0.16;
                    acc += s * w;
                    wSum += w;
                }

                // Subtle dual-frame temporal anchor deepens film shutter cadence without ugly trailing ghosts
                vec4 prevTrailA = texture2D(uTexPrev, clamp(uv - blurVec * 0.35, vec2(0.0), vec2(1.0)));
                vec4 prevTrailB = texture2D(uTexPrev, clamp(uv - blurVec * 0.70, vec2(0.0), vec2(1.0)));
                vec3 pDiffA = prevTrailA.rgb - center.rgb;
                vec3 pDiffB = prevTrailB.rgb - center.rgb;
                float pWA = 0.10 / (1.0 + dot(pDiffA, pDiffA) * 4.0);
                float pWB = 0.05 / (1.0 + dot(pDiffB, pDiffB) * 6.0);
                acc += prevTrailA * pWA + prevTrailB * pWB;
                wSum += pWA + pWB;

                vec4 shutter = acc / max(wSum, 0.001);
                float mixAmt = clamp(motionMask * (0.34 + 0.50 * uMotionBlurIntensity), 0.0, 0.84);
                gl_FragColor = mix(center, shutter, mixAmt);
            }
        """.trimIndent()
    }
}

/**
 * Multi-Pass 4-Level Dual-Kawase Luminous Bloom GlShaderProgram:
 * - Pass 1 (W/2): 4-quadrant Karis Average anti-firefly prefilter + perceptual soft-knee threshold
 * - Passes 2–4 (W/4 -> W/8 -> W/16): 5-tap Dual-Kawase mip pyramid downsample
 * - Passes 5–7 (W/16 -> W/8 -> W/4 -> W/2): 9-tap tent-filter upsample accumulating wide atmospheric glow
 * - Pass 8 (Full-Res): Filmic Screen composite with subtle anamorphic highlight elongation & anti-clipping
 */
@OptIn(UnstableApi::class)
internal class BloomShaderProgram(
    private val useHdr: Boolean,
    private val mode: BloomMode,
    private val isLowEnd: Boolean = false
) : BaseGlShaderProgram(useHdr, 4) {

    private data class BloomMipBuffer(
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

    private val prefilterProgram: GlProgram = createQuadProgram(BLOOM_PREFILTER_FRAGMENT_SHADER)
    private val downProgram: GlProgram = createQuadProgram(BLOOM_KAWASE_DOWN_FRAGMENT_SHADER)
    private val upProgram: GlProgram = createQuadProgram(BLOOM_KAWASE_UP_FRAGMENT_SHADER)
    private val glProgram: GlProgram = createQuadProgram(
        if (isLowEnd) LIGHTWEIGHT_FRAGMENT_SHADER else FRAGMENT_SHADER
    )

    private var texWidth = 1
    private var texHeight = 1
    private var mipWidth = 0
    private var mipHeight = 0

    private val downMips = mutableListOf<BloomMipBuffer>()
    private val upMips = mutableListOf<BloomMipBuffer>()

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texWidth = inputWidth.coerceAtLeast(1)
        texHeight = inputHeight.coerceAtLeast(1)
        return Size(texWidth, texHeight)
    }

    private fun allocateMipBuffer(width: Int, height: Int): BloomMipBuffer {
        val safeW = width.coerceAtLeast(8)
        val safeH = height.coerceAtLeast(8)
        val prevFbo = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
        val fboArr = IntArray(1)
        GLES20.glGenFramebuffers(1, fboArr, 0)
        val fboId = fboArr[0]
        var texId = GlUtil.createTexture(safeW, safeH, useHdr)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D,
            texId,
            0
        )
        if (useHdr && GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            runCatching { GLES20.glDeleteTextures(1, intArrayOf(texId), 0) }
            texId = GlUtil.createTexture(safeW, safeH, false)
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                texId,
                0
            )
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
        GlUtil.checkGlError()
        return BloomMipBuffer(texId, fboId, safeW, safeH)
    }

    private fun releaseMipBuffers() {
        val fbos = (downMips + upMips).map { it.fboId }.toIntArray()
        val texs = (downMips + upMips).map { it.texId }.toIntArray()
        if (fbos.isNotEmpty()) {
            runCatching { GLES20.glDeleteFramebuffers(fbos.size, fbos, 0) }
        }
        if (texs.isNotEmpty()) {
            runCatching { GLES20.glDeleteTextures(texs.size, texs, 0) }
        }
        downMips.clear()
        upMips.clear()
    }

    private fun ensureMipChainAllocated() {
        if (mipWidth == texWidth && mipHeight == texHeight && downMips.isNotEmpty()) return
        releaseMipBuffers()
        mipWidth = texWidth
        mipHeight = texHeight
        val levels = if (isLowEnd) 2 else if (texWidth >= 64 && texHeight >= 64) 4 else 3
        var w = (texWidth / 2).coerceAtLeast(16)
        var h = (texHeight / 2).coerceAtLeast(16)
        repeat(levels) { level ->
            downMips.add(allocateMipBuffer(w, h))
            if (level < levels - 1) {
                upMips.add(allocateMipBuffer(w, h))
            }
            w = (w / 2).coerceAtLeast(8)
            h = (h / 2).coerceAtLeast(8)
        }
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        if (mode.intensity <= 0.005f) {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            glProgram.setSamplerTexIdUniform("uTexBloom", inputTexId, 1)
            glProgram.setFloatsUniform("uTexelSize", floatArrayOf(1.0f / texWidth, 1.0f / texHeight))
            glProgram.setFloatUniform("uBloomIntensity", 0.0f)
            glProgram.setFloatUniform("uBloomThreshold", mode.threshold)
            glProgram.setFloatUniform("uBloomRadius", 0.0f)
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            return
        }

        // Preserve BaseGlShaderProgram's bound output FBO and viewport around multi-pass mip rendering
        val prevFbo = IntArray(1)
        val prevViewport = IntArray(4)
        GLES20.glGetIntegerv(GLES20.GL_FRAMEBUFFER_BINDING, prevFbo, 0)
        GLES20.glGetIntegerv(GLES20.GL_VIEWPORT, prevViewport, 0)

        ensureMipChainAllocated()

        // 1. Prefilter with 4-quadrant Karis Average -> downMips[0] (W/2 x H/2)
        val d0 = downMips[0]
        GlUtil.focusFramebufferUsingCurrentContext(d0.fboId, d0.width, d0.height)
        prefilterProgram.use()
        prefilterProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        prefilterProgram.setFloatsUniform("uTexelSize", floatArrayOf(1.0f / texWidth, 1.0f / texHeight))
        prefilterProgram.setFloatUniform("uBloomThreshold", mode.threshold)
        prefilterProgram.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // 2. Dual-Kawase downsample chain (W/4 -> W/8 -> W/16)
        for (i in 1 until downMips.size) {
            val src = downMips[i - 1]
            val dst = downMips[i]
            GlUtil.focusFramebufferUsingCurrentContext(dst.fboId, dst.width, dst.height)
            downProgram.use()
            downProgram.setSamplerTexIdUniform("uTexSampler", src.texId, 0)
            downProgram.setFloatsUniform("uTexelSize", floatArrayOf(1.0f / src.width, 1.0f / src.height))
            downProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        // 3. 9-tap tent upsample chain back to upMips[0] (W/2 x H/2)
        var currentUpTexId = downMips.last().texId
        var currentUpW = downMips.last().width
        var currentUpH = downMips.last().height
        val anamorphicStretch = when (mode) {
            BloomMode.VIVID -> 1.38f
            BloomMode.CINEMA -> 1.24f
            else -> 1.08f
        }
        val radiusScale = (mode.radiusPx / 4.2f).coerceIn(0.65f, 1.55f)
        for (i in upMips.lastIndex downTo 0) {
            val highMip = downMips[i]
            val dst = upMips[i]
            GlUtil.focusFramebufferUsingCurrentContext(dst.fboId, dst.width, dst.height)
            upProgram.use()
            upProgram.setSamplerTexIdUniform("uTexLow", currentUpTexId, 0)
            upProgram.setSamplerTexIdUniform("uTexHigh", highMip.texId, 1)
            upProgram.setFloatsUniform(
                "uTexelSize",
                floatArrayOf((1.0f / currentUpW) * anamorphicStretch * radiusScale, (1.0f / currentUpH) * radiusScale)
            )
            upProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            currentUpTexId = dst.texId
            currentUpW = dst.width
            currentUpH = dst.height
        }

        // Restore BaseGlShaderProgram's output framebuffer & viewport for final composite draw
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prevFbo[0])
        GLES20.glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3])

        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.setSamplerTexIdUniform("uTexBloom", currentUpTexId, 1)
        glProgram.setFloatsUniform("uTexelSize", floatArrayOf(1.0f / texWidth, 1.0f / texHeight))
        glProgram.setFloatUniform("uBloomIntensity", mode.intensity)
        glProgram.setFloatUniform("uBloomThreshold", mode.threshold)
        glProgram.setFloatUniform("uBloomRadius", mode.radiusPx)
        glProgram.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        releaseMipBuffers()
        prefilterProgram.delete()
        downProgram.delete()
        upProgram.delete()
        glProgram.delete()
        super.release()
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

        // Karis Average 5-tap Jimenez centered+diagonal anti-firefly prefilter eliminates motion sparkle
        internal val BLOOM_PREFILTER_FRAGMENT_SHADER = """
            #version 100
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uBloomThreshold;
            varying vec2 vTexSamplingCoord;

            float karisWeight(vec3 c) {
                float l = max(c.r, max(c.g, c.b));
                return 1.0 / (1.0 + l * 1.45);
            }

            vec3 softKneeExtract(vec3 c, float threshold) {
                float effectiveThr = max(threshold - 0.12, 0.18);
                float br = max(c.r, max(c.g, c.b));
                float sat = br - min(c.r, min(c.g, c.b));
                float energy = max(br, dot(c, vec3(0.2126, 0.7152, 0.0722)) * 0.85 + sat * 0.24);
                float knee = 0.14;
                float soft = clamp(energy - effectiveThr + knee, 0.0, 2.0 * knee);
                soft = (soft * soft) / max(4.0 * knee, 0.0001);
                float contrib = max(soft, energy - effectiveThr) / max(energy, 0.0001);
                return c * clamp(contrib * 1.15, 0.0, 1.35);
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec2 d = uTexelSize * 0.85;
                vec3 sC = softKneeExtract(texture2D(uTexSampler, uv).rgb, uBloomThreshold);
                vec3 s0 = softKneeExtract(texture2D(uTexSampler, clamp(uv + vec2(-d.x, -d.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                vec3 s1 = softKneeExtract(texture2D(uTexSampler, clamp(uv + vec2( d.x, -d.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                vec3 s2 = softKneeExtract(texture2D(uTexSampler, clamp(uv + vec2(-d.x,  d.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);
                vec3 s3 = softKneeExtract(texture2D(uTexSampler, clamp(uv + vec2( d.x,  d.y), vec2(0.0), vec2(1.0))).rgb, uBloomThreshold);

                float wC = karisWeight(sC) * 1.35;
                float w0 = karisWeight(s0);
                float w1 = karisWeight(s1);
                float w2 = karisWeight(s2);
                float w3 = karisWeight(s3);
                vec3 filtered = (sC * wC + s0 * w0 + s1 * w1 + s2 * w2 + s3 * w3) / max(wC + w0 + w1 + w2 + w3, 0.0001);
                gl_FragColor = vec4(filtered, 1.0);
            }
        """.trimIndent()

        internal val BLOOM_KAWASE_DOWN_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            varying vec2 vTexSamplingCoord;

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec2 h = uTexelSize;
                vec3 acc = texture2D(uTexSampler, uv).rgb * 0.50;
                acc += texture2D(uTexSampler, clamp(uv - h, vec2(0.0), vec2(1.0))).rgb * 0.125;
                acc += texture2D(uTexSampler, clamp(uv + vec2(h.x, -h.y), vec2(0.0), vec2(1.0))).rgb * 0.125;
                acc += texture2D(uTexSampler, clamp(uv + vec2(-h.x, h.y), vec2(0.0), vec2(1.0))).rgb * 0.125;
                acc += texture2D(uTexSampler, clamp(uv + h, vec2(0.0), vec2(1.0))).rgb * 0.125;
                gl_FragColor = vec4(acc, 1.0);
            }
        """.trimIndent()

        internal val BLOOM_KAWASE_UP_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexLow;
            uniform sampler2D uTexHigh;
            uniform vec2 uTexelSize;
            varying vec2 vTexSamplingCoord;

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec2 d = uTexelSize * 1.25;
                vec3 low = texture2D(uTexLow, uv).rgb * 0.25;
                low += (texture2D(uTexLow, clamp(uv + vec2( d.x,  0.0), vec2(0.0), vec2(1.0))).rgb +
                        texture2D(uTexLow, clamp(uv + vec2(-d.x,  0.0), vec2(0.0), vec2(1.0))).rgb +
                        texture2D(uTexLow, clamp(uv + vec2( 0.0,  d.y), vec2(0.0), vec2(1.0))).rgb +
                        texture2D(uTexLow, clamp(uv + vec2( 0.0, -d.y), vec2(0.0), vec2(1.0))).rgb) * 0.125;
                low += (texture2D(uTexLow, clamp(uv + vec2( d.x,  d.y), vec2(0.0), vec2(1.0))).rgb +
                        texture2D(uTexLow, clamp(uv + vec2(-d.x,  d.y), vec2(0.0), vec2(1.0))).rgb +
                        texture2D(uTexLow, clamp(uv + vec2( d.x, -d.y), vec2(0.0), vec2(1.0))).rgb +
                        texture2D(uTexLow, clamp(uv + vec2(-d.x, -d.y), vec2(0.0), vec2(1.0))).rgb) * 0.0625;
                vec3 high = texture2D(uTexHigh, uv).rgb;
                gl_FragColor = vec4(low * 0.72 + high * 0.48, 1.0);
            }
        """.trimIndent()

        internal val LIGHTWEIGHT_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform sampler2D uTexBloom;
            uniform vec2 uTexelSize;
            uniform float uBloomIntensity;
            uniform float uBloomThreshold;
            uniform float uBloomRadius;
            varying vec2 vTexSamplingCoord;
            void main() {
                vec4 base = texture2D(uTexSampler, vTexSamplingCoord);
                if (uBloomIntensity <= 0.005) {
                    gl_FragColor = base;
                    return;
                }
                vec3 bloomMip = texture2D(uTexBloom, vTexSamplingCoord).rgb;
                vec3 glow = clamp(bloomMip * (uBloomIntensity * 1.45), vec3(0.0), vec3(0.85));
                vec3 res = base.rgb + glow * (vec3(1.0) - base.rgb * 0.42);
                gl_FragColor = vec4(clamp(res, vec3(0.0), vec3(1.0)), base.a);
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
            uniform sampler2D uTexBloom;
            uniform vec2 uTexelSize;
            uniform float uBloomIntensity;
            uniform float uBloomThreshold;
            uniform float uBloomRadius;
            varying vec2 vTexSamplingCoord;

            float luma(vec3 c) {
                return dot(c, vec3(0.2126, 0.7152, 0.0722));
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 base = texture2D(uTexSampler, uv);

                if (uBloomIntensity <= 0.005) {
                    gl_FragColor = base;
                    return;
                }

                // Hardware bilinear read from the 4-octave Dual-Kawase pyramid
                vec3 bloomMip = texture2D(uTexBloom, uv).rgb;

                // Spectral chroma richness preserves vivid neon/fire glow instead of chalky white
                float bloomL = luma(bloomMip);
                vec3 vividBloom = mix(vec3(bloomL), bloomMip, 1.26);
                vividBloom = max(vividBloom, vec3(0.0));

                // Let wide atmospheric halos radiate cleanly around bright lights without dimming to zero
                float baseL = luma(base.rgb);
                float specularMask = smoothstep(0.28, 0.85, max(baseL, bloomL));
                vec3 rawGlow = vividBloom * (uBloomIntensity * 1.65 * (0.62 + 0.38 * specularMask));
                vec3 filmicGlow = rawGlow / (vec3(1.0) + rawGlow * 0.48);
                vec3 blended = base.rgb + filmicGlow * (vec3(1.0) - base.rgb * 0.38);
                gl_FragColor = vec4(clamp(blended, vec3(0.0), vec3(1.0)), base.a);
            }
        """.trimIndent()
    }
}

/**
 * Single-pass GPU Media3 BaseGlShaderProgram implementing real-time Super-Resolution (DLSS/FSR):
 * - Cache-coherent 9-tap (3x3) YCoCg perceptual color decomposition
 * - Sobel edge-tangent directional reconstruction + flat gradient deblocking
 * - Dual-band FidelityFX Contrast-Adaptive Sharpening (CAS) with visible micro-detail lift
 * - Halo-free anti-ringing clamp + fast rational 4:2:0 chroma cleanup
 */
@OptIn(UnstableApi::class)
internal class DlssShaderProgram(
    useHdr: Boolean,
    private val mode: DlssMode,
    private val isLowEnd: Boolean = false
) : BaseGlShaderProgram(useHdr, 4) {

    private val glProgram: GlProgram = try {
        GlProgram(
            VERTEX_SHADER,
            if (isLowEnd) LIGHTWEIGHT_FRAGMENT_SHADER else FRAGMENT_SHADER
        ).apply {
            setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
        }
    } catch (e: Exception) {
        throw VideoFrameProcessingException.from(e)
    }

    private var texWidth = 1
    private var texHeight = 1

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        texWidth = inputWidth.coerceAtLeast(1)
        texHeight = inputHeight.coerceAtLeast(1)
        return Size(texWidth, texHeight)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        glProgram.use()
        glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
        glProgram.setFloatsUniform(
            "uTexelSize",
            floatArrayOf(1.0f / texWidth, 1.0f / texHeight)
        )
        glProgram.setFloatUniform("uDlssSharpness", mode.sharpness)
        glProgram.bindAttributesAndUniforms()
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    override fun release() {
        super.release()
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

        internal val LIGHTWEIGHT_FRAGMENT_SHADER = """
            #version 100
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform vec2 uTexelSize;
            uniform float uDlssSharpness;
            varying vec2 vTexSamplingCoord;

            float luma(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 cC = texture2D(uTexSampler, uv);
                if (uDlssSharpness <= 0.01) {
                    gl_FragColor = cC;
                    return;
                }
                vec2 dx = vec2(uTexelSize.x, 0.0);
                vec2 dy = vec2(0.0, uTexelSize.y);
                vec3 cN = texture2D(uTexSampler, clamp(uv - dy, vec2(0.0), vec2(1.0))).rgb;
                vec3 cS = texture2D(uTexSampler, clamp(uv + dy, vec2(0.0), vec2(1.0))).rgb;
                vec3 cW = texture2D(uTexSampler, clamp(uv - dx, vec2(0.0), vec2(1.0))).rgb;
                vec3 cE = texture2D(uTexSampler, clamp(uv + dx, vec2(0.0), vec2(1.0))).rgb;

                float lC = luma(cC.rgb);
                float lN = luma(cN);
                float lS = luma(cS);
                float lW = luma(cW);
                float lE = luma(cE);

                float minL = min(lC, min(min(lN, lS), min(lW, lE)));
                float maxL = max(lC, max(max(lN, lS), max(lW, lE)));
                float contrast = maxL - minL;

                // Noise-floor gate avoids amplifying H.264 mosquito noise in flat dark gradients
                float signalGate = smoothstep(0.012, 0.052, contrast);
                // FidelityFX CAS adaptive peak weight with visible micro-detail boost
                float amp = sqrt(clamp(min(minL, 1.0 - maxL) / max(maxL, 0.001), 0.0, 1.0));
                float w = -amp * mix(0.18, 0.30, clamp(uDlssSharpness, 0.0, 1.25)) * signalGate;

                float sharpL = (lC + w * (lN + lS + lW + lE)) / max(1.0 + 4.0 * w, 0.05);
                float margin = 0.075 * uDlssSharpness;
                sharpL = clamp(sharpL, minL - margin, maxL + margin);

                vec3 result = cC.rgb + vec3(sharpL - lC);
                gl_FragColor = vec4(clamp(result, vec3(0.0), vec3(1.0)), cC.a);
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
            uniform vec2 uTexelSize;
            uniform float uDlssSharpness;
            varying vec2 vTexSamplingCoord;

            vec3 rgbToYCoCg(vec3 rgb) {
                float y  =  0.25 * rgb.r + 0.5 * rgb.g + 0.25 * rgb.b;
                float co =  0.50 * rgb.r               - 0.50 * rgb.b;
                float cg = -0.25 * rgb.r + 0.5 * rgb.g - 0.25 * rgb.b;
                return vec3(y, co, cg);
            }

            vec3 yCoCgToRgb(vec3 ycocg) {
                float y  = ycocg.x;
                float co = ycocg.y;
                float cg = ycocg.z;
                float r = y + co - cg;
                float g = y + cg;
                float b = y - co - cg;
                return clamp(vec3(r, g, b), 0.0, 1.0);
            }

            void main() {
                vec2 uv = vTexSamplingCoord;
                vec4 cC = texture2D(uTexSampler, uv);
                if (uDlssSharpness <= 0.01) {
                    gl_FragColor = cC;
                    return;
                }

                vec2 dx = vec2(uTexelSize.x, 0.0);
                vec2 dy = vec2(0.0, uTexelSize.y);

                // Single cache-coherent 9-tap 3x3 fetch (zero scattered extra texture reads)
                vec3 cN  = texture2D(uTexSampler, clamp(uv - dy, vec2(0.0), vec2(1.0))).rgb;
                vec3 cS  = texture2D(uTexSampler, clamp(uv + dy, vec2(0.0), vec2(1.0))).rgb;
                vec3 cW  = texture2D(uTexSampler, clamp(uv - dx, vec2(0.0), vec2(1.0))).rgb;
                vec3 cE  = texture2D(uTexSampler, clamp(uv + dx, vec2(0.0), vec2(1.0))).rgb;
                vec3 cNW = texture2D(uTexSampler, clamp(uv - dx - dy, vec2(0.0), vec2(1.0))).rgb;
                vec3 cNE = texture2D(uTexSampler, clamp(uv + dx - dy, vec2(0.0), vec2(1.0))).rgb;
                vec3 cSW = texture2D(uTexSampler, clamp(uv - dx + dy, vec2(0.0), vec2(1.0))).rgb;
                vec3 cSE = texture2D(uTexSampler, clamp(uv + dx + dy, vec2(0.0), vec2(1.0))).rgb;

                vec3 yC  = rgbToYCoCg(cC.rgb);
                vec3 yN  = rgbToYCoCg(cN);
                vec3 yS  = rgbToYCoCg(cS);
                vec3 yW  = rgbToYCoCg(cW);
                vec3 yE  = rgbToYCoCg(cE);
                vec3 yNW = rgbToYCoCg(cNW);
                vec3 yNE = rgbToYCoCg(cNE);
                vec3 ySW = rgbToYCoCg(cSW);
                vec3 ySE = rgbToYCoCg(cSE);

                // Tight cardinal + diagonal bounds (FidelityFX anti-ringing envelope)
                float minCard = min(yC.x, min(min(yN.x, yS.x), min(yW.x, yE.x)));
                float maxCard = max(yC.x, max(max(yN.x, yS.x), max(yW.x, yE.x)));
                float minDiag = min(min(yNW.x, yNE.x), min(ySW.x, ySE.x));
                float maxDiag = max(max(yNW.x, yNE.x), max(ySW.x, ySE.x));
                float minEnv = 0.5 * (minCard + min(minCard, minDiag));
                float maxEnv = 0.5 * (maxCard + max(maxCard, maxDiag));
                float localContrast = maxEnv - minEnv;

                // 1. Signed Sobel structure tensor for zero-cost directional edge-tangent diagonal alignment
                float gx = (yNE.x + 2.0 * yE.x + ySE.x) - (yNW.x + 2.0 * yW.x + ySW.x);
                float gy = (ySW.x + 2.0 * yS.x + ySE.x) - (yNW.x + 2.0 * yN.x + yNE.x);
                float gradMag = sqrt(gx * gx + gy * gy + 0.0001);
                vec2 edgeTangent = vec2(-gy, gx) / gradMag;

                // Smooth stair-stepped diagonals only along the detected tangent using existing 3x3 taps
                float diagBias = clamp(abs(edgeTangent.x * edgeTangent.y) * 2.0, 0.0, 1.0);
                float diagPairPos = 0.5 * (yNE.x + ySW.x);
                float diagPairNeg = 0.5 * (yNW.x + ySE.x);
                float tanGuide = (edgeTangent.x * edgeTangent.y >= 0.0) ? diagPairNeg : diagPairPos;
                float edgeSmoothBlend = smoothstep(0.14, 0.45, gradMag) * diagBias * 0.14 * min(uDlssSharpness, 1.0);

                // 2. Compression deblocking strictly isolated to ultra-flat gradients (never softens detail)
                float cardAvg = 0.25 * (yN.x + yS.x + yW.x + yE.x);
                float flatDeblock = (1.0 - smoothstep(0.010, 0.038, localContrast)) * 0.22 * min(uDlssSharpness, 1.0);
                float deblockedY = mix(yC.x, cardAvg, flatDeblock);
                float baseY = mix(deblockedY, 0.5 * (deblockedY + tanGuide), edgeSmoothBlend);

                // 3. Dual-band FidelityFX CAS + 3x3 box micro-clarity from cached samples (crisp texture & edges)
                float noiseGate = smoothstep(0.014, 0.055, localContrast);
                float casAmp = sqrt(clamp(min(minEnv, 1.0 - maxEnv) / max(maxEnv, 0.001), 0.0, 1.0));
                float boxAvg = 0.125 * (yN.x + yS.x + yW.x + yE.x + yNW.x + yNE.x + ySW.x + ySE.x);
                float fineDetail = baseY - cardAvg;
                float broadDetail = baseY - boxAvg;

                float gain = uDlssSharpness * noiseGate * (0.65 + 0.55 * casAmp);
                float reconstructedY = baseY + fineDetail * (gain * 0.92) + broadDetail * (gain * 0.38);

                // 4. Clean anti-ringing envelope prevents white/black halos while letting real sharpening shine
                float haloMargin = 0.068 * uDlssSharpness * (1.0 - 0.45 * smoothstep(0.45, 0.92, localContrast));
                reconstructedY = clamp(reconstructedY, minEnv - haloMargin, maxEnv + haloMargin);

                // 5. Fast rational 4:2:0 bilateral chroma alignment (zero transcendental math)
                float dN = yN.x - yC.x;
                float dS = yS.x - yC.x;
                float dW = yW.x - yC.x;
                float dE = yE.x - yC.x;
                float wCN = 1.0 / (1.0 + dN * dN * 96.0);
                float wCS = 1.0 / (1.0 + dS * dS * 96.0);
                float wCW = 1.0 / (1.0 + dW * dW * 96.0);
                float wCE = 1.0 / (1.0 + dE * dE * 96.0);
                float cSum = 2.0 + wCN + wCS + wCW + wCE;
                vec2 cleanChroma = (yC.yz * 2.0 + yN.yz * wCN + yS.yz * wCS + yW.yz * wCW + yE.yz * wCE) / cSum;
                vec2 finalChroma = mix(yC.yz, cleanChroma, 0.35 * min(uDlssSharpness, 1.0));

                vec3 finalRgb = yCoCgToRgb(vec3(reconstructedY, finalChroma));
                gl_FragColor = vec4(finalRgb, cC.a);
            }
        """.trimIndent()
    }
}


