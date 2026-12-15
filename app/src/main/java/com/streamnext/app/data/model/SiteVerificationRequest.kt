package com.streamnext.app.data.model

/**
 * Representa una solicitud de verificación humana (reCAPTCHA / Cloudflare / verificación de seguridad)
 * para un sitio web de streaming. Tras completar la verificación en el WebView interactivo,
 * se sincronizan las cookies con OkHttp y se reintenta automáticamente la acción solicitada.
 */
sealed interface SiteVerificationRetryAction {
    data class GlobalProviderSearch(val sourceId: String, val query: String) : SiteVerificationRetryAction
    data class SingleProviderSearch(val sourceId: String, val query: String) : SiteVerificationRetryAction
    data class MediaDetail(val item: CatalogMediaItem) : SiteVerificationRetryAction
    data class EpisodePlay(
        val detail: ExtractedMediaDetail,
        val episode: ExtractedEpisode,
        val initialPositionMs: Long = 0L
    ) : SiteVerificationRetryAction
    data class SessionEpisodePlay(
        val episode: ExtractedEpisode,
        val episodeIndex: Int
    ) : SiteVerificationRetryAction
    data object CatalogRefresh : SiteVerificationRetryAction
}

data class SiteVerificationRequest(
    val sourceId: String,
    val sourceName: String,
    val url: String,
    val isRecaptcha: Boolean = true,
    val retryAction: SiteVerificationRetryAction = SiteVerificationRetryAction.CatalogRefresh
)
