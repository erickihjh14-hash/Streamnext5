package com.streamnext.app.features

import android.content.Context
import android.content.SharedPreferences

/**
 * Preferencias unificadas de StreamNext (funciones 1B/2A/3A/4A/5A/6A).
 *
 * Se guardan localmente en SharedPreferences y, si el usuario inicia sesión
 * con Google, se sincronizan a Firestore (`users/{uid}/settings/preferences`)
 * para que viajen entre dispositivos (2A).
 */
class StreamNextPreferences(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** Idioma preferido de subtítulos (código BCP-47 corto: "es", "en"…). Nunca vacío. */
    var subtitleLanguage: String
        get() = prefs.getString(KEY_SUBTITLE_LANGUAGE, "es")?.takeIf { it.isNotBlank() } ?: "es"
        set(value) {
            prefs.edit().putString(KEY_SUBTITLE_LANGUAGE, value.ifBlank { "es" }).apply()
        }

    /** Activar subtítulo automáticamente en el idioma preferido si la fuente lo trae. */
    var autoSubtitles: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SUBTITLES, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_SUBTITLES, value).apply() }

    /** Escala de tamaño del subtítulo: 0.8 / 1.0 / 1.25 / 1.5 */
    var subtitleTextScale: Float
        get() = prefs.getFloat(KEY_SUBTITLE_TEXT_SCALE, 1.0f).coerceIn(0.6f, 2.0f)
        set(value) { prefs.edit().putFloat(KEY_SUBTITLE_TEXT_SCALE, value.coerceIn(0.6f, 2.0f)).apply() }

    /** Delay de subtítulos en ms (+600 = se muestran tarde, -600 = se adelantan). */
    var subtitleDelayMs: Long
        get() = prefs.getLong(KEY_SUBTITLE_DELAY_MS, 0L).coerceIn(-3_000L, 3_000L)
        set(value) { prefs.edit().putLong(KEY_SUBTITLE_DELAY_MS, value.coerceIn(-3_000L, 3_000L)).apply() }

    /** 5A: calidad forzada. Nombre de VideoResolutionPreference o "AUTO". */
    var forcedQuality: String
        get() = prefs.getString(KEY_FORCED_QUALITY, "AUTO") ?: "AUTO"
        set(value) { prefs.edit().putString(KEY_FORCED_QUALITY, value).apply() }

    /** 4A: modo de salto de intro: OFF / CARDS (botón) / AUTO (salta solo). */
    var skipIntroMode: String
        get() = prefs.getString(KEY_SKIP_INTRO_MODE, "CARDS") ?: "CARDS"
        set(value) { prefs.edit().putString(KEY_SKIP_INTRO_MODE, value).apply() }

    /** 4A: mostrar/ejecutar salto de outro (últimos ~2 min). */
    var skipOutroEnabled: Boolean
        get() = prefs.getBoolean(KEY_SKIP_OUTRO, true)
        set(value) { prefs.edit().putBoolean(KEY_SKIP_OUTRO, value).apply() }

    /** 1B: elegir automáticamente la calidad según el espacio libre (recomendación). */
    var smartDownloadQuality: Boolean
        get() = prefs.getBoolean(KEY_SMART_DOWNLOAD_QUALITY, true)
        set(value) { prefs.edit().putBoolean(KEY_SMART_DOWNLOAD_QUALITY, value).apply() }

    /** 6A: filtro de idioma de búsqueda: ALL / LATINO / CASTELLANO / SUBTITULADO / INGLES. */
    var searchLanguageFilter: String
        get() = prefs.getString(KEY_SEARCH_LANGUAGE, "ALL") ?: "ALL"
        set(value) { prefs.edit().putString(KEY_SEARCH_LANGUAGE, value).apply() }

    /** 6A: calidad mínima de búsqueda: "", "720", "1080". */
    var searchMinQuality: String
        get() = prefs.getString(KEY_SEARCH_MIN_QUALITY, "") ?: ""
        set(value) { prefs.edit().putString(KEY_SEARCH_MIN_QUALITY, value).apply() }

    /** Telemetría anónima de fallos (solo host + categoría). Apagable. */
    var telemetryEnabled: Boolean
        get() = prefs.getBoolean(KEY_TELEMETRY_ENABLED, true)
        set(value) { prefs.edit().putBoolean(KEY_TELEMETRY_ENABLED, value).apply() }

    /** API key gratuita de OpenSubtitles para subtítulos automáticos (vacío = desactivado). */
    var openSubtitlesApiKey: String
        get() = prefs.getString(KEY_OPENSUBTITLES_API_KEY, "") ?: ""
        set(value) { prefs.edit().putString(KEY_OPENSUBTITLES_API_KEY, value.trim()).apply() }

    /** Descargar automáticamente el siguiente episodio al reproducir uno (solo WiFi). */
    var autoNextEpisodeDownload: Boolean
        get() = prefs.getBoolean(KEY_AUTO_NEXT_DOWNLOAD, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_NEXT_DOWNLOAD, value).apply() }

    /** Guía de bienvenida de 3 pantallas ya mostrada (primer inicio). */
    var onboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false)
        set(value) { prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, value).apply() }

    /** Dispositivo elegido en el onboarding: `low`, `powerful` o `tv`. */
    var onboardingDevice: String
        get() = prefs.getString(KEY_ONBOARDING_DEVICE, "") ?: ""
        set(value) { prefs.edit().putString(KEY_ONBOARDING_DEVICE, value).apply() }

    fun toCloudMap(): Map<String, Any> = mapOf(
        "subtitleLanguage" to subtitleLanguage,
        "autoSubtitles" to autoSubtitles,
        "subtitleTextScale" to subtitleTextScale.toDouble(),
        "subtitleDelayMs" to subtitleDelayMs,
        "forcedQuality" to forcedQuality,
        "skipIntroMode" to skipIntroMode,
        "skipOutroEnabled" to skipOutroEnabled,
        "smartDownloadQuality" to smartDownloadQuality,
        "searchLanguageFilter" to searchLanguageFilter,
        "searchMinQuality" to searchMinQuality,
        "telemetryEnabled" to telemetryEnabled,
        "autoNextEpisodeDownload" to autoNextEpisodeDownload,
        "updatedAtMillis" to System.currentTimeMillis()
    )

    fun applyCloudMap(map: Map<String, Any?>) {
        (map["subtitleLanguage"] as? String)?.let { subtitleLanguage = it }
        (map["autoSubtitles"] as? Boolean)?.let { autoSubtitles = it }
        (map["subtitleTextScale"] as? Number)?.let { subtitleTextScale = it.toFloat() }
        (map["subtitleDelayMs"] as? Number)?.let { subtitleDelayMs = it.toLong() }
        (map["forcedQuality"] as? String)?.let { forcedQuality = it }
        (map["skipIntroMode"] as? String)?.let { skipIntroMode = it }
        (map["skipOutroEnabled"] as? Boolean)?.let { skipOutroEnabled = it }
        (map["smartDownloadQuality"] as? Boolean)?.let { smartDownloadQuality = it }
        (map["searchLanguageFilter"] as? String)?.let { searchLanguageFilter = it }
        (map["searchMinQuality"] as? String)?.let { searchMinQuality = it }
        (map["telemetryEnabled"] as? Boolean)?.let { telemetryEnabled = it }
        (map["autoNextEpisodeDownload"] as? Boolean)?.let { autoNextEpisodeDownload = it }
    }

    fun rawPrefs(): SharedPreferences = prefs

    companion object {
        const val PREFS_NAME = "streamnext_prefs_v2"
        private const val KEY_SUBTITLE_LANGUAGE = "subtitle_language"
        private const val KEY_AUTO_SUBTITLES = "auto_subtitles"
        private const val KEY_SUBTITLE_TEXT_SCALE = "subtitle_text_scale"
        private const val KEY_SUBTITLE_DELAY_MS = "subtitle_delay_ms"
        private const val KEY_FORCED_QUALITY = "forced_quality"
        private const val KEY_SKIP_INTRO_MODE = "skip_intro_mode"
        private const val KEY_SKIP_OUTRO = "skip_outro_enabled"
        private const val KEY_SMART_DOWNLOAD_QUALITY = "smart_download_quality"
        private const val KEY_SEARCH_LANGUAGE = "search_language_filter"
        private const val KEY_SEARCH_MIN_QUALITY = "search_min_quality"
        private const val KEY_TELEMETRY_ENABLED = "telemetry_enabled"
        private const val KEY_OPENSUBTITLES_API_KEY = "opensubtitles_api_key"
        private const val KEY_AUTO_NEXT_DOWNLOAD = "auto_next_episode_download"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed_v1"
        private const val KEY_ONBOARDING_DEVICE = "onboarding_device"

        @Volatile private var instance: StreamNextPreferences? = null

        fun get(context: Context): StreamNextPreferences =
            instance ?: synchronized(this) {
                instance ?: StreamNextPreferences(context).also { instance = it }
            }
    }
}
