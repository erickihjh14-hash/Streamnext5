package com.streamnext.app.features

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.util.Locale

/**
 * 4A — Saltar intro / resumen / outro.
 *
 * No hay fuente de marcadores (AniSkip) disponible en la app, así que se
 * combinan tres estrategias honestas:
 * 1. Marcadores aprendidos por el usuario ("Marcar fin de intro aquí"),
 *    guardados por serie para reutilizarlos en episodios siguientes.
 * 2. Outro heurístico: últimos 2 minutos (donde suelen ir créditos).
 * 3. Intro heurística desactivable: ventana típica de apertura.
 */
enum class SkipSegmentKind(val buttonLabel: String) {
    INTRO("Saltar intro"),
    RECAP("Saltar resumen"),
    OUTRO("Saltar créditos"),
    PREVIEW("Saltar avance")
}

data class SkipSegment(
    val kind: SkipSegmentKind,
    val startMs: Long,
    val endMs: Long
) {
    fun contains(positionMs: Long): Boolean = positionMs in startMs until endMs
}

object SkipSegmentEngine {

    /** Outro: últimos 2 minutos, solo si el contenido dura más de 8 minutos. */
    fun outroSegment(durationMs: Long): SkipSegment? {
        if (durationMs < 8 * 60_000L) return null
        return SkipSegment(SkipSegmentKind.OUTRO, durationMs - 120_000L, durationMs)
    }

    /**
     * Intro heurística: apertura típica entre el segundo 5 y el 95.
     * Solo se usa cuando el usuario la activa; es aproximada.
     */
    fun heuristicIntroSegment(): SkipSegment =
        SkipSegment(SkipSegmentKind.INTRO, 5_000L, 95_000L)

    fun activeSegment(
        positionMs: Long,
        durationMs: Long,
        learned: SkipSegment?,
        heuristicIntroEnabled: Boolean,
        outroEnabled: Boolean
    ): SkipSegment? {
        val candidates = listOfNotNull(
            learned,
            if (heuristicIntroEnabled) heuristicIntroSegment() else null,
            if (outroEnabled) outroSegment(durationMs) else null
        )
        return candidates.firstOrNull { it.contains(positionMs) }
    }
}

/** Marcadores aprendidos por serie (persistidos entre episodios). */
class LearnedSkipMarkers(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun seriesKey(title: String): String =
        title.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9áéíóúñ ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(80)

    /**
     * Guarda el fin de la intro aprendido para una serie.
     * @return el segmento guardado (inicio aproximado 0 → [introEndMs]).
     */
    fun saveIntroEnd(seriesTitle: String, introEndMs: Long): SkipSegment? {
        if (introEndMs <= 0) return null
        val key = seriesKey(seriesTitle)
        if (key.isBlank()) return null
        prefs.edit().putLong(contextKey(key), introEndMs).apply()
        return SkipSegment(SkipSegmentKind.INTRO, 0L, introEndMs)
    }

    fun loadIntro(seriesTitle: String): SkipSegment? {
        val end = prefs.getLong(contextKey(seriesKey(seriesTitle)), 0L)
        if (end <= 0) return null
        return SkipSegment(SkipSegmentKind.INTRO, 0L, end)
    }

    fun clear(seriesTitle: String) {
        prefs.edit().remove(contextKey(seriesKey(seriesTitle))).apply()
    }

    /** Exportación para sync en nube (2A). */
    fun exportAll(): Map<String, Long> =
        prefs.all.entries
            .filter { it.key.startsWith(PREFIX) }
            .mapNotNull { entry ->
                val ms = (entry.value as? Number)?.toLong() ?: return@mapNotNull null
                if (ms <= 0) null else entry.key.removePrefix(PREFIX) to ms
            }
            .toMap()

    fun importAll(map: Map<String, Long>) {
        val editor = prefs.edit()
        map.forEach { (k, v) -> if (v > 0) editor.putLong(PREFIX + k, v) }
        editor.apply()
    }

    private fun contextKey(seriesKey: String): String = PREFIX + seriesKey

    companion object {
        private const val PREFS_NAME = "streamnext_skip_markers"
        private const val PREFIX = "intro_end::"

        @Volatile private var instance: LearnedSkipMarkers? = null

        fun get(context: Context): LearnedSkipMarkers =
            instance ?: synchronized(this) {
                instance ?: LearnedSkipMarkers(context).also { instance = it }
            }
    }
}
