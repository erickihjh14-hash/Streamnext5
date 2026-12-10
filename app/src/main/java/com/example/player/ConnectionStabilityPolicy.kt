package com.example.player

import androidx.compose.runtime.Immutable

/**
 * Fases claras y visibles del estado real de conexión de cada servidor en el reproductor nativo.
 */
enum class ServerConnectionPhase(
    val shortLabel: String,
    val isReceivingData: Boolean
) {
    CONNECTING("Conectando", false),
    PROBING_EMBED("Cargando servidor", false),
    RECEIVING_VIDEO("Recibiendo video", true),
    ESCALATING_PROXY("Probando Proxy Local", false),
    ESCALATING_HTTP1("Reintentando conexión", false),
    PINNED_WAITING("Servidor fijado", true),
    PLAYING("Reproduciendo", true)
}

/**
 * Presupuesto de búfer de ExoPlayer (valores puros, testeables).
 *
 * Diagnóstico del problema "se pausa y tarda en conectar a otro servidor": el búfer
 * era de máx. 15 s / 16 MB, así que cualquier bajada de red lo vaciaba en segundos y
 * ExoPlayer se quedaba sin datos (pausa) hasta que el watchdog cambiaba de servidor.
 * Ahora: arranque rápido (bufferForPlayback corto) pero techo amplio en tiempo y
 * bytes, para absorber baches de red largos sin pausar. El modo Turbo (no low-end)
 * precarga aún más; Ahorro de datos lo recorta; bajo presión de memoria se reduce.
 */
@Immutable
data class LoadControlSpec(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val targetBufferBytes: Int,
    val backBufferMs: Int = 5_000
)

object PlaybackBufferPolicy {
    fun compute(
        isLowEnd: Boolean,
        underMemoryPressure: Boolean,
        isDataSaving: Boolean,
        isTurbo: Boolean
    ): LoadControlSpec {
        // El búfer de ExoPlayer vive en el HEAP JAVA (arreglos de bytes): el crash
        // real capturado fue OutOfMemoryError en ExoPlayer:Playback con el límite
        // de 64 MB (sin largeHeap) agotado a mitad de reproducción. Con largeHeap
        // el límite sube a nivel OEM (>=256 MB típico), pero aun así estos techos
        // dejan de sobra para UI, cachés e imágenes sin volver al cierre súbito:
        // 24 MB ≈ 40-80 s de video según bitrate (el tope de bytes manda sobre
        // los 120 s de duración en bitrates altos).
        val maxMs = when {
            underMemoryPressure -> 60_000
            isDataSaving -> 60_000
            isLowEnd -> 90_000
            isTurbo -> 180_000
            else -> 120_000
        }
        val targetBytes = when {
            underMemoryPressure -> 16 * 1024 * 1024
            isDataSaving -> 16 * 1024 * 1024
            isLowEnd -> 16 * 1024 * 1024
            isTurbo -> 32 * 1024 * 1024
            else -> 24 * 1024 * 1024
        }
        return LoadControlSpec(
            minBufferMs = if (isLowEnd) 8_000 else 12_000,
            maxBufferMs = maxMs,
            bufferForPlaybackMs = if (isLowEnd) 2_500 else 2_000,
            bufferForPlaybackAfterRebufferMs = if (isLowEnd) 8_000 else 6_000,
            targetBufferBytes = targetBytes
        )
    }
}

@Immutable
data class SmartWaitBudget(
    val baseWaitMs: Long,
    val extensionOnActivityMs: Long,
    val maxExtensions: Int
) {
    val maxTotalWaitMs: Long
        get() = baseWaitMs + (extensionOnActivityMs * maxExtensions)
}

/**
 * Política inteligente de espera y protección anti-salto para el reproductor nativo:
 * - Concede 8–12 s base (según hardware/tipo de stream) antes de escalar o saltar.
 * - Extiende automáticamente la espera mientras ExoPlayer o WebView están recibiendo datos reales.
 * - Respeta de forma absoluta el bloqueo manual ("Fijar servidor") para pausar cualquier salto automático.
 */
object ConnectionStabilityPolicy {

    fun computeDirectStartupWait(
        isLowEnd: Boolean,
        usingLocalProxy: Boolean,
        usingHttp1: Boolean
    ): SmartWaitBudget {
        val baseMs = when {
            isLowEnd && (usingLocalProxy || usingHttp1) -> 12_000L
            isLowEnd -> 10_000L
            usingLocalProxy || usingHttp1 -> 9_500L
            else -> 8_000L
        }
        return SmartWaitBudget(
            baseWaitMs = baseMs,
            extensionOnActivityMs = 4_000L,
            maxExtensions = 2
        )
    }

    /**
     * Presupuesto TOTAL de la fase de extracción (antes de tener URL directa):
     * el watchdog de arranque solo cubría la fase de reproducción, así que un
     * embed colgado en intersticial/JS nunca avanzaba al siguiente servidor y
     * la pantalla se quedaba en buffering para siempre ("a veces no reproduce").
     * El presupuesto nunca es menor que el máximo que el propio sniffer puede
     * esperar legítimamente (base + extensiones), más margen para el motor
     * profundo: solo salta ante un cuelgue real, no ante una espera normal.
     */
    fun computeExtractionWaitMs(isLowEnd: Boolean, isDeepNative: Boolean): Long {
        val snifferMax = computeEmbedSnifferWait(isLowEnd).maxTotalWaitMs
        return snifferMax + if (isDeepNative) 20_000L else 10_000L
    }

    /**
     * Reintento del MISMO servidor antes de rendirse con error terminal.
     * Clave cuando el título tiene una sola opción (o todas las demás ya
     * fallaron): muchos fallos son transitorios (5xx, timeout, CDN que acepta
     * al segundo intento) y hoy la pantalla se rendía al primer fracaso duro.
     * Acotado a [maxRetries]; nunca con servidor fijado ni sin red.
     */
    fun shouldRetrySameStream(
        isServerPinned: Boolean,
        isOffline: Boolean,
        retriesUsed: Int,
        maxRetries: Int = 2
    ): Boolean {
        if (isServerPinned || isOffline) return false
        return retriesUsed < maxRetries
    }

    fun computeEmbedSnifferWait(isLowEnd: Boolean): SmartWaitBudget {
        // Intersticiales tipo Uqload/Streamtape tardan 10-25 s en soltar el video real:
        // 9 s cortaba justo antes de que apareciera. Se da más margen solo mientras
        // la página muestra actividad (las extensiones del sniffer premian actividad);
        // una página muerta sigue agotando el base y saltando al siguiente servidor.
        return SmartWaitBudget(
            baseWaitMs = if (isLowEnd) 16_000L else 13_000L,
            extensionOnActivityMs = 5_000L,
            maxExtensions = 3
        )
    }

    /**
     * Decide si el reproductor puede avanzar automáticamente a otro servidor.
     * Nunca salta si:
     * - El usuario fijó manualmente el servidor actual.
     * - El video ya está listo/reproduciendo y no ocurrió un error terminal.
     * - El servidor está recibiendo datos activamente y no hay error terminal.
     */
    fun shouldAutoAdvanceServer(
        isServerPinned: Boolean,
        isReceivingData: Boolean,
        isCurrentUrlReady: Boolean,
        isTerminalError: Boolean
    ): Boolean {
        if (isServerPinned) return false
        if (isTerminalError) return true
        if (isCurrentUrlReady) return false
        if (isReceivingData) return false
        return true
    }

    fun formatConnectionStatusLabel(
        phase: ServerConnectionPhase,
        serverLabel: String,
        isServerPinned: Boolean,
        elapsedSec: Int = 0
    ): String {
        val cleanName = serverLabel.trim().ifBlank { "servidor" }
        val timeHint = if (elapsedSec >= 2 && phase != ServerConnectionPhase.PLAYING) " (${elapsedSec}s)" else ""
        return when {
            isServerPinned && phase == ServerConnectionPhase.PLAYING -> "Fijado · $cleanName"
            isServerPinned -> "Fijado · ${phase.shortLabel} $cleanName$timeHint"
            phase == ServerConnectionPhase.RECEIVING_VIDEO -> "Recibiendo video de $cleanName…"
            phase == ServerConnectionPhase.PROBING_EMBED -> "Cargando reproductor en $cleanName…$timeHint"
            phase == ServerConnectionPhase.ESCALATING_PROXY -> "Reintentando $cleanName vía Proxy…$timeHint"
            phase == ServerConnectionPhase.ESCALATING_HTTP1 -> "Reconectando $cleanName…$timeHint"
            phase == ServerConnectionPhase.PLAYING -> "Reproduciendo · $cleanName"
            else -> "Conectando con $cleanName…$timeHint"
        }
    }
}
