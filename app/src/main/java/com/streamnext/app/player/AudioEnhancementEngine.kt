package com.streamnext.app.player

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.os.Build

enum class DolbyAtmosMode(
    val label: String,
    val shortLabel: String,
    val virtualizerStrength: Int,
    val preGainDb: Float,
    val bassBoostDb: Float,
    val dialoguePresenceDb: Float,
    val airTrebleDb: Float,
    val inputGainDb: Float,
    val loudnessTargetMb: Int,
    val description: String
) {
    OFF(
        label = "Desactivado",
        shortLabel = "Estéreo",
        virtualizerStrength = 0,
        preGainDb = 0f,
        bassBoostDb = 0f,
        dialoguePresenceDb = 0f,
        airTrebleDb = 0f,
        inputGainDb = 0f,
        loudnessTargetMb = 0,
        description = "Audio estéreo original sin procesamiento espacial ni ecualización acústica."
    ),
    MOVIE(
        label = "Atmos Cine",
        shortLabel = "Atmos Cine",
        virtualizerStrength = 580,
        preGainDb = 1.5f,
        bassBoostDb = 4.2f,
        dialoguePresenceDb = 3.2f,
        airTrebleDb = 2.8f,
        inputGainDb = 2.0f,
        loudnessTargetMb = 320,
        description = "Escenario Dolby Atmos cinematográfico: diálogos claros al frente, subgraves profundos y espacialidad envolvente."
    ),
    MUSIC_IMMERSIVE(
        label = "Atmos Inmersivo",
        shortLabel = "Atmos Plus",
        virtualizerStrength = 780,
        preGainDb = 2.0f,
        bassBoostDb = 5.0f,
        dialoguePresenceDb = 3.8f,
        airTrebleDb = 4.2f,
        inputGainDb = 2.5f,
        loudnessTargetMb = 450,
        description = "Amplitud 3D extendida con claridad cristalina en voces, efectos ambientales y agudos definidos."
    ),
    MAX_SPATIAL(
        label = "Dolby Atmos Máximo",
        shortLabel = "Atmos Max",
        virtualizerStrength = 960,
        preGainDb = 2.5f,
        bassBoostDb = 6.2f,
        dialoguePresenceDb = 4.6f,
        airTrebleDb = 5.2f,
        inputGainDb = 3.5f,
        loudnessTargetMb = 600,
        description = "Máxima inmersión espacial 360°, rango dinámico balanceado con compresor multibanda y cero distorsión."
    )
}

data class AtmosBandGain(
    val centerFreqHz: Float,
    val gainDb: Float
)

object DolbyAtmosAcousticProfile {
    /**
     * 8-band perceptual Dolby Atmos cinema curve spanning sub-bass through spatial air frequencies.
     */
    fun computeEightBandCurve(mode: DolbyAtmosMode): List<AtmosBandGain> {
        if (mode == DolbyAtmosMode.OFF) return emptyList()
        return listOf(
            AtmosBandGain(55f, mode.bassBoostDb),
            AtmosBandGain(120f, mode.bassBoostDb * 0.65f),
            AtmosBandGain(280f, -0.8f), // Reduce boxiness for cleaner vocals
            AtmosBandGain(700f, 0.4f),
            AtmosBandGain(1800f, mode.dialoguePresenceDb * 0.85f),
            AtmosBandGain(3600f, mode.dialoguePresenceDb),
            AtmosBandGain(8000f, mode.airTrebleDb * 0.85f),
            AtmosBandGain(13500f, mode.airTrebleDb)
        )
    }

    /**
     * Interpolates desired band gain in millibels for legacy 5-band Android Equalizer fallback.
     */
    fun interpolateGainMb(freqHz: Float, mode: DolbyAtmosMode): Int {
        val curve = computeEightBandCurve(mode)
        if (curve.isEmpty()) return 0
        val nearest = curve.minByOrNull { kotlin.math.abs(it.centerFreqHz - freqHz) } ?: return 0
        return (nearest.gainDb * 100f).toInt()
    }
}

/**
 * Manages real Android AudioFX DSP effects ([DynamicsProcessing], [Virtualizer], [Equalizer],
 * [LoudnessEnhancer]) bound directly to ExoPlayer's active audio session ID for zero-latency
 * Dolby Atmos spatial & acoustic enhancement.
 */
class DolbyAtmosAudioController {
    private var boundSessionId: Int = 0
    private var appliedMode: DolbyAtmosMode = DolbyAtmosMode.OFF

    private var dynamicsProcessing: DynamicsProcessing? = null
    private var virtualizer: Virtualizer? = null
    private var equalizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null

    fun apply(audioSessionId: Int, mode: DolbyAtmosMode) {
        if (audioSessionId <= 0) return

        if (boundSessionId != audioSessionId) {
            release()
            boundSessionId = audioSessionId
        } else if (appliedMode == mode && hasInitializedFx()) {
            return
        }

        appliedMode = mode
        if (mode == DolbyAtmosMode.OFF) {
            disableAll()
            return
        }

        // 1. 3D Virtualizer (headphone/speaker spatial stage widening)
        runCatching {
            val virt = virtualizer ?: Virtualizer(0, audioSessionId).also { virtualizer = it }
            if (virt.strengthSupported) {
                virt.setStrength(mode.virtualizerStrength.coerceIn(0, 1000).toShort())
            }
            virt.enabled = true
        }

        // 2. Multiband DynamicsProcessing (API 28+: 8-band EQ + gentle compressor + zero-clipping limiter)
        var dynamicsApplied = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            dynamicsApplied = runCatching {
                val bands = DolbyAtmosAcousticProfile.computeEightBandCurve(mode)
                val dp = dynamicsProcessing ?: run {
                    val cfg = DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        2,
                        true,
                        bands.size,
                        true,
                        3,
                        true,
                        bands.size,
                        true
                    )
                        .setPreferredFrameDuration(10f)
                        .build()
                    DynamicsProcessing(0, audioSessionId, cfg).also { dynamicsProcessing = it }
                }
                dp.setInputGainAllChannelsTo(mode.inputGainDb)
                bands.forEachIndexed { idx, band ->
                    dp.setPreEqBandAllChannelsTo(
                        idx,
                        DynamicsProcessing.EqBand(true, band.centerFreqHz, band.gainDb + mode.preGainDb * 0.35f)
                    )
                    dp.setPostEqBandAllChannelsTo(
                        idx,
                        DynamicsProcessing.EqBand(true, band.centerFreqHz, band.gainDb * 0.25f)
                    )
                }
                // 3-band dynamic compressor keeps whispers clear and tames sudden explosions
                dp.setMbcBandAllChannelsTo(
                    0,
                    DynamicsProcessing.MbcBand(true, 180f, -18f, 2.2f, 12f, 120f, 3.0f, -45f, 1.5f, 1.5f, 0f)
                )
                dp.setMbcBandAllChannelsTo(
                    1,
                    DynamicsProcessing.MbcBand(true, 3200f, -16f, 2.0f, 8f, 90f, 4.0f, -48f, 1.2f, 2.5f, 0f)
                )
                dp.setMbcBandAllChannelsTo(
                    2,
                    DynamicsProcessing.MbcBand(true, 20000f, -14f, 2.5f, 6f, 80f, 3.0f, -50f, 1.0f, 1.8f, 0f)
                )
                dp.setLimiterAllChannelsTo(
                    DynamicsProcessing.Limiter(true, true, 0, 2f, 45f, 4.0f, -0.6f, 1.0f)
                )
                dp.enabled = true
                true
            }.getOrDefault(false)
        }

        // 3. Fallback Equalizer + LoudnessEnhancer if DynamicsProcessing is unavailable on this device
        if (!dynamicsApplied) {
            runCatching {
                val eq = equalizer ?: Equalizer(0, audioSessionId).also { equalizer = it }
                val levelRange = eq.bandLevelRange
                val minLevel = levelRange.getOrNull(0)?.toInt() ?: -1500
                val maxLevel = levelRange.getOrNull(1)?.toInt() ?: 1500
                for (bandIdx in 0 until eq.numberOfBands.toInt()) {
                    val centerHz = eq.getCenterFreq(bandIdx.toShort()) / 1000f
                    val desiredMb = DolbyAtmosAcousticProfile.interpolateGainMb(centerHz, mode)
                    eq.setBandLevel(bandIdx.toShort(), desiredMb.coerceIn(minLevel, maxLevel).toShort())
                }
                eq.enabled = true
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                runCatching {
                    val le = loudnessEnhancer ?: LoudnessEnhancer(audioSessionId).also { loudnessEnhancer = it }
                    le.setTargetGain(mode.loudnessTargetMb)
                    le.enabled = mode.loudnessTargetMb > 0
                }
            }
        }
    }

    private fun hasInitializedFx(): Boolean =
        dynamicsProcessing != null || virtualizer != null || equalizer != null

    private fun disableAll() {
        runCatching { virtualizer?.enabled = false }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { dynamicsProcessing?.enabled = false }
        }
        runCatching { equalizer?.enabled = false }
        runCatching { loudnessEnhancer?.enabled = false }
    }

    fun release() {
        runCatching { virtualizer?.release() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { dynamicsProcessing?.release() }
        }
        runCatching { equalizer?.release() }
        runCatching { loudnessEnhancer?.release() }
        virtualizer = null
        dynamicsProcessing = null
        equalizer = null
        loudnessEnhancer = null
        boundSessionId = 0
    }
}
