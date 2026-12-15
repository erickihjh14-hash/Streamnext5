package com.streamnext.app.features

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.parser.Parser
import org.jsoup.parser.StreamParser
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * Guía electrónica de programación (EPG) desde XMLTV (función 13, base).
 *
 * Parsea el XMLTV estándar (`<programme channel=... start=... stop=...>` con
 * `<title>`/`<desc>`) en **flujo** con el StreamParser de Jsoup en modo XML:
 * cada `<programme>` se procesa y se descarta sin construir el DOM completo,
 * para que una guía de miles de canales no congele la UI ni dispare la RAM.
 * Es el equivalente en streaming al XmlPullParser clásico, pero funciona igual
 * en JVM (tests) y en Android sin stubs. Para fuentes en red se usa
 * [parseAsync], que mueve la lectura del [InputStream] a `Dispatchers.IO`.
 * Fechas XMLTV ("20261214200000 +0000") se normalizan a epoch ms UTC.
 */
object XmltvParser {

    data class GuideProgram(
        val channelId: String,
        val title: String,
        val description: String = "",
        val startMs: Long,
        val endMs: Long
    ) {
        fun isLiveAt(nowMs: Long): Boolean = nowMs in startMs until endMs
    }

    fun parse(xmlText: String, maxPrograms: Int = 20_000): List<GuideProgram> {
        if (xmlText.isBlank()) return emptyList()
        val parser = StreamParser(Parser.xmlParser())
        parser.parse(xmlText, "")
        return drain(parser, maxPrograms)
    }

    /** Igual que [parse] pero leyendo en flujo desde un [InputStream]. */
    fun parse(input: InputStream, maxPrograms: Int = 20_000): List<GuideProgram> {
        val parser = StreamParser(Parser.xmlParser())
        parser.parse(
            BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)),
            ""
        )
        return drain(parser, maxPrograms)
    }

    /** Lectura de red/disco sin tocar el hilo principal (plan de pulido). */
    suspend fun parseAsync(
        input: InputStream,
        maxPrograms: Int = 20_000
    ): List<GuideProgram> = withContext(Dispatchers.IO) { parse(input, maxPrograms) }

    /**
     * Parseo en flujo con reutilización del resultado en
     * [CatalogSnapshotCache]: si la guía ya parseada sigue vigente se
     * devuelve sin abrir el stream; si no, se parsea en `Dispatchers.IO`
     * y el resultado queda guardado para la próxima vez.
     */
    suspend fun parseAsyncCached(
        openStream: () -> InputStream,
        preferences: android.content.SharedPreferences?,
        cacheKey: String,
        maxPrograms: Int = 20_000
    ): List<GuideProgram> {
        val cached = com.streamnext.app.data.cache.CatalogSnapshotCache
            .loadGuide(preferences, cacheKey)
        if (cached.isNotEmpty()) return cached
        val parsed = openStream().use { parseAsync(it, maxPrograms) }
        com.streamnext.app.data.cache.CatalogSnapshotCache.saveGuide(preferences, cacheKey, parsed)
        return parsed
    }

    private fun drain(parser: StreamParser, maxPrograms: Int): List<GuideProgram> {
        val out = ArrayList<GuideProgram>()
        try {
            val iter = parser.stream().iterator()
            while (iter.hasNext()) {
                if (out.size >= maxPrograms) break
                val prog = iter.next()
                if (!prog.tagName().equals("programme", ignoreCase = true)) continue
                val channel = prog.attr("channel").trim()
                if (channel.isBlank()) continue
                val start = parseXmltvTime(prog.attr("start")) ?: continue
                val end = parseXmltvTime(prog.attr("stop")) ?: (start + 3_600_000L)
                val title = prog.selectFirst("title")?.text()?.trim().orEmpty()
                if (title.isBlank()) continue
                out += GuideProgram(
                    channelId = channel,
                    title = title,
                    description = prog.selectFirst("desc")?.text()?.trim().orEmpty(),
                    startMs = start,
                    endMs = end
                )
            }
        } catch (_: Exception) {
            // Entrada malformada a mitad de flujo: se devuelve lo ya leído.
            return out
        } finally {
            runCatching { parser.close() }
        }
        return out
    }

    /** "yyyyMMddHHmmss ±HHmm" (o sin zona = UTC) -> epoch ms. null si no parsea. */
    fun parseXmltvTime(raw: String): Long? {
        val text = raw.trim()
        if (text.length < 14) return null
        val digits = text.take(14)
        if (!digits.all { it.isDigit() }) return null
        val year = digits.substring(0, 4).toInt()
        val month = digits.substring(4, 6).toInt()
        val day = digits.substring(6, 8).toInt()
        val hour = digits.substring(8, 10).toInt()
        val minute = digits.substring(10, 12).toInt()
        val second = digits.substring(12, 14).toInt()
        var offsetMs = 0L
        val zone = text.substring(14).trim()
        if (zone.length >= 5 && (zone[0] == '+' || zone[0] == '-')) {
            val sign = if (zone[0] == '-') -1L else 1L
            val zh = zone.substring(1, 3).toIntOrNull() ?: 0
            val zm = zone.substring(3, 5).toIntOrNull() ?: 0
            offsetMs = sign * ((zh * 60L + zm) * 60_000L)
        }
        val days = daysFromCivil(year, month, day)
        val utcMs = (((days * 24L + hour) * 60L + minute) * 60L + second) * 1_000L
        return utcMs - offsetMs
    }

    /** Días desde 1970-01-01 (algoritmo de Howard Hinnant, era civil). */
    private fun daysFromCivil(yIn: Int, m: Int, d: Int): Long {
        val y = if (m <= 2) yIn - 1 else yIn
        val era = Math.floorDiv(y, 400)
        val yoe = y - era * 400
        val mp = (m + 9) % 12
        val doy = (153 * mp + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146_097L + doe - 719_468L
    }

    /** Programa en vivo y el siguiente de un canal en un instante dado. */
    fun nowAndNext(
        programs: List<GuideProgram>,
        channelId: String,
        nowMs: Long
    ): Pair<GuideProgram?, GuideProgram?> {
        val own = programs.filter { it.channelId == channelId }.sortedBy { it.startMs }
        val live = own.firstOrNull { it.isLiveAt(nowMs) }
        val next = own.firstOrNull { it.startMs > nowMs }
        return live to next
    }
}
