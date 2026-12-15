package com.streamnext.app.features

import org.jsoup.Jsoup
import org.jsoup.parser.Parser

/**
 * Guía electrónica de programación (EPG) desde XMLTV (función 13, base).
 *
 * Parsea el XMLTV estándar (`<programme channel=... start=... stop=...>` con
 * `<title>`/`<desc>`) usando Jsoup en modo XML — la misma librería que ya usa
 * toda la app, sin dependencias nuevas. Fechas XMLTV ("20261214200000 +0000")
 * se normalizan a epoch ms UTC. Puro y testeable sin Android.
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
        val doc = runCatching {
            Jsoup.parse(xmlText, "", Parser.xmlParser())
        }.getOrNull() ?: return emptyList()
        val out = ArrayList<GuideProgram>()
        for (prog in doc.select("programme")) {
            if (out.size >= maxPrograms) break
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
