package com.streamnext.app.data.model

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class SourceCategory(val label: String) {
    MOVIES("Películas"),
    SERIES("Series"),
    ANIME("Anime"),
    LIVE("En vivo"),
    SPORTS("Deportes"),
    DOCS("Documentales"),
    OTHER("Otro");

    companion object {
        fun fromLabel(label: String): SourceCategory =
            entries.firstOrNull { it.label == label } ?: OTHER
    }
}

enum class BookmarkCategory(val label: String) {
    WATCHLIST("Para ver"),
    MOVIES("Películas"),
    SERIES("Series"),
    LIVE("En vivo"),
    FAVORITES("Favoritos");

    companion object {
        fun fromLabel(label: String): BookmarkCategory =
            entries.firstOrNull { it.label == label } ?: WATCHLIST
    }
}

enum class MediaType(val wireValue: String, val displayLabel: String) {
    MOVIE("movie", "Película"),
    SERIES("series", "Serie"),
    LIVE("live", "En vivo");

    companion object {
        fun fromWire(value: String): MediaType =
            entries.firstOrNull { it.wireValue == value } ?: MOVIE
    }
}

enum class CatalogTypeFilter(val label: String) {
    ALL("Todo"),
    MOVIES("Películas"),
    SERIES("Series"),
    LIVE("En vivo")
}

enum class CatalogSortOption(val label: String) {
    RELEVANCE("Relevancia"),
    TITLE_ASC("A–Z"),
    TITLE_DESC("Z–A"),
    YEAR_DESC("Año (recientes)"),
    SOURCE("Sitio web")
}

@Immutable
@IgnoreExtraProperties
data class StreamingSource(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val url: String = "",
    val category: String = SourceCategory.MOVIES.label,
    val description: String = "",
    val accentHex: String = "#E50914",
    val isFavorite: Boolean = false,
    val useDesktopMode: Boolean = true,
    val itemSelector: String = "",
    val titleSelector: String = "",
    val posterSelector: String = "",
    val linkSelector: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Immutable
@Keep
@IgnoreExtraProperties
data class ContentBookmark(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val url: String = "",
    val sourceName: String = "",
    val posterUrl: String = "",
    val mediaType: String = MediaType.MOVIE.wireValue,
    val category: String = BookmarkCategory.WATCHLIST.label,
    val notes: String = "",
    val isWatched: Boolean = false,
    val isFavorite: Boolean = false,
    val lastOpenedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Immutable
@Keep
@IgnoreExtraProperties
data class WatchHistoryItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val detailUrl: String = "",
    val streamUrl: String = "",
    val posterUrl: String = "",
    val sourceName: String = "",
    val mediaType: String = MediaType.MOVIE.wireValue,
    val episodeLabel: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watchedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Immutable
data class CatalogMediaItem(
    val id: String,
    val title: String,
    val posterUrl: String,
    val detailUrl: String,
    val directStreamUrl: String = "",
    val sourceId: String,
    val sourceName: String,
    val category: String,
    val mediaType: MediaType = MediaType.MOVIE,
    val year: String = "",
    val synopsis: String = "",
    val useDesktopMode: Boolean = true,
    val qualityHint: String = ""
)

@Immutable
data class ExtractedEpisode(
    val seasonNumber: Int = 1,
    val episodeNumber: Int,
    val title: String,
    val detailUrl: String,
    val directStreamUrl: String = ""
)

@Immutable
data class ExtractedSubtitle(
    val url: String,
    val language: String = "es",
    val label: String = "Español",
    val mimeType: String = "text/vtt"
)

@Immutable
data class ExtractedStream(
    val label: String,
    val url: String,
    val isDirectMedia: Boolean,
    val refererUrl: String = "",
    val originUrl: String = "",
    val userAgent: String = "",
    val customHeaders: Map<String, String> = emptyMap(),
    val isVerified: Boolean = false,
    val subtitleTracks: List<ExtractedSubtitle> = emptyList()
)

@Immutable
data class ExtractedMediaDetail(
    val item: CatalogMediaItem,
    val fullSynopsis: String,
    val backdropUrl: String,
    val year: String,
    val genres: List<String>,
    val streams: List<ExtractedStream>,
    val episodes: List<ExtractedEpisode>,
    val detectedQualityTags: List<String> = emptyList(),
    val episodesSourceNote: String = ""
)

enum class OfflineDownloadStatus(val wireValue: String, val displayLabel: String) {
    QUEUED("queued", "En cola"),
    DOWNLOADING("downloading", "Descargando"),
    PAUSED("paused", "Pausada"),
    WAITING_WIFI("waiting_wifi", "Esperando Wi-Fi"),
    COMPLETED("completed", "Lista offline"),
    FAILED("failed", "Error");

    companion object {
        fun fromWire(value: String): OfflineDownloadStatus =
            entries.firstOrNull { it.wireValue == value } ?: QUEUED
    }
}

@Immutable
data class DownloadQualityOption(
    val id: String,
    val label: String,
    val formatBadge: String,
    val stream: ExtractedStream,
    val maxHeightPx: Int? = null,
    val maxBitrateBps: Int? = null,
    val estimatedSizeLabel: String = ""
)

enum class CompletenessStatus(val label: String) {
    CHECKING("Verificando..."),
    COMPLETE("Completa"),
    INCOMPLETE("Incompleta"),
    NO_STREAMS("Sin enlaces"),
    UNVERIFIED("Sin verificar")
}

enum class QualityTier(val label: String, val shortBadge: String, val rank: Int) {
    UHD_4K("4K UHD", "4K", 5),
    FHD_1080P("1080p HD", "1080p", 4),
    HD_720P("720p HD", "720p", 3),
    WEB_HD("HD Web", "HD", 3),
    SD_480P("480p SD", "SD", 2),
    CAM_LOW("CAM / TS", "CAM", 1),
    UNKNOWN("Sin verificar", "", 0)
}

@Immutable
data class MediaVerificationInfo(
    val detailUrl: String,
    val completeness: CompletenessStatus = CompletenessStatus.CHECKING,
    val completenessDetail: String = "",
    val qualityTier: QualityTier = QualityTier.UNKNOWN,
    val qualityLabel: String = "",
    val availableQualities: List<String> = emptyList(),
    val streamCount: Int = 0,
    val directStreamCount: Int = 0,
    val seasonCount: Int = 0,
    val episodeCount: Int = 0,
    val episodeGapCount: Int = 0,
    val isMatchConfirmed: Boolean = true,
    val aiVerificationNote: String = ""
)

@Immutable
data class PresetStreamingProvider(
    val id: String,
    val name: String,
    val url: String,
    val category: String,
    val description: String,
    val accentHex: String,
    val defaultEnabled: Boolean = true,
    val useDesktopMode: Boolean = true
)

@Immutable
data class SourceCatalogSection(
    val sourceId: String,
    val sourceName: String,
    val sourceUrl: String,
    val category: String,
    val accentHex: String,
    val isCustom: Boolean = true,
    val items: List<CatalogMediaItem>,
    val errorMessage: String? = null
)

@Immutable
sealed interface ProviderSearchItemState {
    data object Loading : ProviderSearchItemState
    data class Success(val results: List<CatalogMediaItem>) : ProviderSearchItemState
    data class Error(val error: Throwable) : ProviderSearchItemState
}

@Immutable
data class ProviderSearchResult(
    val sourceId: String,
    val sourceName: String,
    val sourceUrl: String,
    val accentHex: String,
    val isCustom: Boolean,
    val state: ProviderSearchItemState
)

@Immutable
sealed interface WebSearchState {
    data object Idle : WebSearchState
    data object Searching : WebSearchState
    data object SearchingMore : WebSearchState
    data class SuccessSearching(
        val query: String,
        val sourceId: String,
        val sourceName: String,
        val results: List<CatalogMediaItem>,
        val hasMore: Boolean,
        val fromCache: Boolean = false
    ) : WebSearchState
    data class FailedSearching(
        val query: String,
        val sourceName: String,
        val error: Throwable,
        val httpCode: Int? = null
    ) : WebSearchState
    data object GlobalSearching : WebSearchState
    data class SuccessGlobalSearching(
        val query: String,
        val providerResults: List<ProviderSearchResult>,
        val fromCache: Boolean = false,
        val isWave1Completed: Boolean = false
    ) : WebSearchState
}

object UrlValidator {
    fun normalizeAndValidate(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val lower = withScheme.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        if (withScheme.length < 10 || withScheme.length > 500) return null
        val afterScheme = withScheme.substringAfter("://")
        if (afterScheme.isBlank() || !afterScheme.contains('.') || afterScheme.contains(' ')) return null
        return withScheme
    }
}

const val PERSONAL_SERVER_SOURCE_ID = "__personal_server__"
const val PERSONAL_SERVER_SOURCE_NAME = "Mi Servidor"
const val PERSONAL_SERVER_ACCENT_HEX = "#10B981"

@Immutable
@Keep
@IgnoreExtraProperties
data class HostedMediaItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val mediaType: String = MediaType.MOVIE.wireValue,
    val streamUrl: String = "",
    val vidhideUrl: String = "",
    val backupStreamUrl: String = "",
    val posterUrl: String = "",
    val synopsis: String = "",
    val year: String = "",
    val qualityLabel: String = "",
    val originPageUrl: String = "",
    val sourceLabel: String = PERSONAL_SERVER_SOURCE_NAME,
    val pinned: Boolean = false,
    val episodeCount: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun primaryPlayableUrl(): String =
        vidhideUrl.takeIf { it.isNotBlank() && streamUrl.isBlank() }
            ?: streamUrl.ifBlank { vidhideUrl }.ifBlank { backupStreamUrl }

    fun effectiveDetailUrl(): String =
        originPageUrl.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: streamUrl.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: vidhideUrl.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: backupStreamUrl.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: "https://servidor.streamnext.local/media/$id"

    fun toCatalogMediaItem(): CatalogMediaItem {
        val resolvedType = if (mediaType.equals(MediaType.SERIES.wireValue, ignoreCase = true)) {
            MediaType.SERIES
        } else {
            MediaType.MOVIE
        }
        val preferredDirect = listOf(streamUrl, backupStreamUrl, vidhideUrl)
            .firstOrNull { it.startsWith("http", ignoreCase = true) }
            .orEmpty()
        return CatalogMediaItem(
            id = "hosted_$id",
            title = title,
            posterUrl = posterUrl,
            detailUrl = effectiveDetailUrl(),
            directStreamUrl = preferredDirect,
            sourceId = PERSONAL_SERVER_SOURCE_ID,
            sourceName = if (vidhideUrl.isNotBlank()) "$PERSONAL_SERVER_SOURCE_NAME · VidHide" else PERSONAL_SERVER_SOURCE_NAME,
            category = if (resolvedType == MediaType.SERIES) "Series" else "Películas",
            mediaType = resolvedType,
            year = year,
            synopsis = synopsis,
            useDesktopMode = true,
            qualityHint = qualityLabel.ifBlank {
                if (vidhideUrl.isNotBlank()) "VidHide HD" else "Directo"
            }
        )
    }
}

@Immutable
@Keep
@IgnoreExtraProperties
data class HostedEpisode(
    @DocumentId val id: String = "",
    val userId: String = "",
    val mediaId: String = "",
    val seasonNumber: Int = 1,
    val episodeNumber: Int = 1,
    val title: String = "",
    val streamUrl: String = "",
    val vidhideUrl: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun toExtractedEpisode(): ExtractedEpisode {
        val primary = streamUrl.ifBlank { vidhideUrl }
        return ExtractedEpisode(
            seasonNumber = seasonNumber.coerceAtLeast(1),
            episodeNumber = episodeNumber.coerceAtLeast(1),
            title = title.ifBlank { "Episodio $episodeNumber" },
            detailUrl = vidhideUrl.ifBlank { primary },
            directStreamUrl = primary
        )
    }
}

@Immutable
data class VidHideUploadResult(
    val fileCode: String,
    val embedUrl: String,
    val watchUrl: String,
    val directStreamUrl: String = "",
    val statusMessage: String = ""
)

