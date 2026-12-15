package com.streamnext.app.data.ai

import android.util.Log
import androidx.compose.runtime.Immutable
import com.streamnext.app.data.extractor.MediaUrlSanitizer
import com.streamnext.app.data.extractor.VideoStreamExtractor
import com.streamnext.app.data.model.MediaType
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "PlaybackAiAssistant"
private const val AI_TIMEOUT_MS = 45_000L
private const val MAX_HTML_SNIPPET_CHARS = 3_500

enum class PlaybackAiAction(val label: String) {
    TRY_REPAIRED_URL("Probar enlace o cabeceras reparadas"),
    SWITCH_CLEAN_MIRROR("Cambiar a espejo limpio sin CAPTCHA"),
    SEARCH_ALTERNATE_SITES("Buscar en otras webs habilitadas"),
    DEEP_NATIVE_EXTRACT("Re-escanear con Extractor Nativo Profundo"),
    MANUAL_CAPTCHA_VERIFY("Requiere verificación reCAPTCHA manual")
}

@Immutable
data class PlaybackAiDiagnosis(
    val diagnosisSummary: String,
    val isCaptchaOrBotBlock: Boolean,
    val recommendedAction: PlaybackAiAction,
    val alternateSearchQueries: List<String> = emptyList(),
    val candidateStreamUrls: List<String> = emptyList(),
    val suggestedReferer: String = "",
    val suggestedOrigin: String = "",
    val speedOptimizationTip: String = ""
)

sealed interface PlaybackAiUiState {
    data object Idle : PlaybackAiUiState
    data class Analyzing(val stage: String) : PlaybackAiUiState
    data class Recovered(
        val diagnosis: PlaybackAiDiagnosis,
        val appliedOutcome: String
    ) : PlaybackAiUiState
    data class Error(val message: String) : PlaybackAiUiState
}

data class PlaybackFailureContext(
    val title: String,
    val mediaType: MediaType,
    val year: String = "",
    val episodeLabel: String = "",
    val sourceName: String = "",
    val failedUrl: String = "",
    val httpCode: Int = 0,
    val errorReason: String = "",
    val htmlSnippet: String = "",
    val availableStreamLabels: List<String> = emptyList(),
    val enabledSiteNames: List<String> = emptyList()
)

interface PlaybackAiDiagnosisClient {
    suspend fun diagnosePlaybackFailure(context: PlaybackFailureContext): PlaybackAiDiagnosis
}

/**
 * Asistente de recuperación multimedia impulsado por Firebase AI Logic (`gemini-3.8-flash`).
 *
 * Nota de transparencia técnica: la IA no rompe reCAPTCHAs criptográficos ni garantiza reproducción
 * si el único servidor remoto exige verificación humana o está caído; en su lugar diagnostica el
 * bloqueo, rescata URLs/cabeceras desde respuestas difíciles y genera consultas normalizadas para
 * saltar automáticamente hacia espejos limpios en webs habilitadas.
 */
class FirebasePlaybackAiRecoveryAssistant : PlaybackAiDiagnosisClient {

    private val diagnosisSchema = Schema.obj(
        properties = mapOf(
            "diagnosisSummary" to Schema.string(
                description = "Explicación breve y clara en español de la causa probable del fallo."
            ),
            "isCaptchaOrBotBlock" to Schema.boolean(
                description = "true si el error corresponde a reCAPTCHA, Cloudflare, Turnstile o bloqueo anti-bot."
            ),
            "recommendedAction" to Schema.enumeration(
                values = PlaybackAiAction.entries.map { it.name },
                description = "Acción óptima de recuperación automática."
            ),
            "alternateSearchQueries" to Schema.array(
                items = Schema.string(),
                description = "Hasta 4 títulos alternativos o normalizados (español/inglés sin año ni ruido) para buscar espejos limpios."
            ),
            "candidateStreamUrls" to Schema.array(
                items = Schema.string(),
                description = "URLs directas (.m3u8, .mp4, .mpd) o embeds válidos detectados dentro del contexto."
            ),
            "suggestedReferer" to Schema.string(
                description = "URL base sugerida para la cabecera HTTP Referer si el host bloquea por hotlink."
            ),
            "suggestedOrigin" to Schema.string(
                description = "Origen HTTPS sugerido para la cabecera HTTP Origin si aplica."
            ),
            "speedOptimizationTip" to Schema.string(
                description = "Consejo breve en español para acelerar o completar la reproducción."
            )
        ),
        optionalProperties = listOf(
            "alternateSearchQueries",
            "candidateStreamUrls",
            "suggestedReferer",
            "suggestedOrigin",
            "speedOptimizationTip"
        )
    )

    private val recoveryConfig = generationConfig {
        responseMimeType = "application/json"
        responseSchema = diagnosisSchema
    }

    private val model by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.8-flash",
            generationConfig = recoveryConfig
        )
    }

    override suspend fun diagnosePlaybackFailure(context: PlaybackFailureContext): PlaybackAiDiagnosis {
        val prompt = buildRecoveryPrompt(context)
        return try {
            val response = withTimeout(AI_TIMEOUT_MS) {
                model.generateContent(prompt)
            }
            val rawJson = response.text
                ?: throw IllegalStateException("Gemini devolvió una respuesta vacía al diagnosticar el fallo.")
            parseDiagnosisJson(rawJson, context)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini playback diagnosis timed out after ${AI_TIMEOUT_MS}ms", e)
            throw PlaybackAiTimeoutException(
                "El asistente IA tardó más de 45 segundos en responder. Reintenta o cambia de servidor manualmente.",
                e
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI playback diagnosis failed", e)
            val raw = (e.message ?: e.localizedMessage ?: "") + " " + (e.cause?.message ?: "")
            val isAppCheckFailure = raw.contains("appcheck", ignoreCase = true) ||
                raw.contains("app check", ignoreCase = true) ||
                raw.contains("token is invalid", ignoreCase = true) ||
                raw.contains("UNAUTHENTICATED", ignoreCase = true)
            if (isAppCheckFailure) {
                // La IA es un extra opcional: si App Check no está aprovisionado en esta
                // compilación, se degrada con un aviso claro en vez del error crudo de
                // Firebase, y la reproducción sigue con los servidores automáticos.
                throw PlaybackAiUnavailableException(
                    "El asistente IA no está disponible en esta compilación (falta App Check). " +
                        "No afecta la reproducción: la app sigue probando servidores automáticamente.",
                    e
                )
            }
            throw e
        }
    }

    companion object {

        fun buildRecoveryPrompt(context: PlaybackFailureContext): String {
            val safeHtml = context.htmlSnippet
                .replace(Regex("[\\u0000-\\u001F]"), " ")
                .trim()
                .take(MAX_HTML_SNIPPET_CHARS)
            val safeStreams = context.availableStreamLabels.take(10).joinToString(", ").ifBlank { "ninguno" }
            val safeSites = context.enabledSiteNames.take(14).joinToString(", ").ifBlank { "ninguna" }

            return buildString {
                appendLine("Eres el motor de diagnóstico y rescate de reproducción de una app Android de streaming.")
                appendLine("Analiza este fallo de reproducción y responde SOLO con el JSON del esquema configurado.")
                appendLine("Reglas estrictas:")
                appendLine("1) Nunca inventes URLs falsas ni afirmes poder romper reCAPTCHA criptográfico.")
                appendLine("2) Si el fallo indica reCAPTCHA, hCaptcha, Cloudflare Turnstile, Challenge o HTTP 403/429:")
                appendLine("   - Marca isCaptchaOrBotBlock = true.")
                appendLine("   - Si hay otras webs habilitadas o espejos posibles, elige SEARCH_ALTERNATE_SITES o SWITCH_CLEAN_MIRROR y genera alternateSearchQueries útiles (título limpio, traducción inglés/español, sin etiquetas como '1080p', 'Latino', '[HD]').")
                appendLine("   - Si ya no hay espejos limpios y es un sitio interactivo, elige DEEP_NATIVE_EXTRACT o MANUAL_CAPTCHA_VERIFY.")
                appendLine("3) Si el HTML/JS contiene URLs de video reales (.m3u8, .mp4, .mpd o iframe embed legítimo) no publicitarias, inclúyelas en candidateStreamUrls.")
                appendLine("4) Si el problema parece bloqueo de hotlink (HTTP 403) en un embed, sugiere suggestedReferer y suggestedOrigin coherentes con el dominio.")
                appendLine()
                appendLine("Datos del caso:")
                appendLine("- Título: ${context.title}")
                appendLine("- Tipo: ${context.mediaType.displayLabel}")
                if (context.year.isNotBlank()) appendLine("- Año: ${context.year}")
                if (context.episodeLabel.isNotBlank()) appendLine("- Episodio: ${context.episodeLabel}")
                if (context.sourceName.isNotBlank()) appendLine("- Fuente actual: ${context.sourceName}")
                if (context.failedUrl.isNotBlank()) appendLine("- URL fallida: ${context.failedUrl}")
                if (context.httpCode > 0) appendLine("- Código HTTP: ${context.httpCode}")
                appendLine("- Error reportado: ${context.errorReason.ifBlank { "Sin detalle" }}")
                appendLine("- Servidores actuales en sesión: $safeStreams")
                appendLine("- Sitios habilitados en la app: $safeSites")
                if (safeHtml.isNotBlank()) {
                    appendLine("- Fragmento HTML/JS de respuesta:")
                    appendLine(safeHtml)
                }
            }
        }

        fun parseDiagnosisJson(
            rawJson: String,
            context: PlaybackFailureContext
        ): PlaybackAiDiagnosis {
            val json = JSONObject(rawJson)
            val summary = json.optString("diagnosisSummary")
                .trim()
                .ifBlank { "Diagnóstico completado para ${context.title}." }
            val isCaptcha = json.optBoolean("isCaptchaOrBotBlock", false)
            val actionRaw = json.optString("recommendedAction", "").trim()
            val action = PlaybackAiAction.entries.firstOrNull {
                it.name.equals(actionRaw, ignoreCase = true)
            } ?: if (isCaptcha) PlaybackAiAction.SEARCH_ALTERNATE_SITES else PlaybackAiAction.TRY_REPAIRED_URL

            val queries = sanitizeStringList(json.optJSONArray("alternateSearchQueries"))
                .ifEmpty { buildFallbackTitleQueries(context.title) }
                .distinctBy { it.lowercase() }
                .take(4)

            val urls = sanitizeStringList(json.optJSONArray("candidateStreamUrls"))
                .mapNotNull { raw ->
                    val cleaned = MediaUrlSanitizer.sanitizeMediaUrl(raw)
                    if (cleaned.startsWith("http", ignoreCase = true) &&
                        MediaUrlSanitizer.isValidPlayableUri(cleaned) &&
                        !VideoStreamExtractor.isAdOrTrackerUrl(cleaned)
                    ) {
                        cleaned
                    } else {
                        null
                    }
                }
                .distinct()
                .take(5)

            val suggestedReferer = MediaUrlSanitizer.sanitizeMediaUrl(
                json.optString("suggestedReferer", "")
            ).takeIf { it.startsWith("http", ignoreCase = true) }.orEmpty()

            val suggestedOrigin = MediaUrlSanitizer.sanitizeMediaUrl(
                json.optString("suggestedOrigin", "")
            ).takeIf { it.startsWith("http", ignoreCase = true) }
                ?.trimEnd('/')
                .orEmpty()

            val tip = json.optString("speedOptimizationTip", "")
                .trim()
                .ifBlank {
                    if (isCaptcha) {
                        "Saltando a fuentes sin verificación reCAPTCHA cuando haya espejos activos."
                    } else {
                        "Priorizando servidores directos en caché para arranque rápido."
                    }
                }

            return PlaybackAiDiagnosis(
                diagnosisSummary = summary,
                isCaptchaOrBotBlock = isCaptcha,
                recommendedAction = action,
                alternateSearchQueries = queries,
                candidateStreamUrls = urls,
                suggestedReferer = suggestedReferer,
                suggestedOrigin = suggestedOrigin,
                speedOptimizationTip = tip
            )
        }

        private fun sanitizeStringList(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val value = arr.optString(i).trim()
                if (value.isNotBlank()) out.add(value)
            }
            return out
        }

        private fun buildFallbackTitleQueries(title: String): List<String> {
            val cleaned = title
                .replace(Regex("""\((?:19|20)\d{2}\)"""), " ")
                .replace(Regex("""\[[^\]]+]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            return listOfNotNull(cleaned.takeIf { it.length >= 2 })
        }
    }
}

class PlaybackAiTimeoutException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/** IA no aprovisionada (App Check): degradación amable, nunca bloquea la reproducción. */
class PlaybackAiUnavailableException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)
