package com.streamnext.app.features

import android.content.Context
import android.os.StatFs
import com.streamnext.app.data.model.DownloadQualityOption
import com.streamnext.app.data.model.ExtractedStream
import java.io.File

/**
 * 1B — Calidad de descarga según espacio libre.
 *
 * Estima el tamaño de cada opción (bitrate típico × duración si se conoce,
 * o tamaño por hora) y recomienda la mejor calidad que quepa dejando un
 * colchón libre para no llenar el teléfono.
 */
object SmartQualityPolicy {

    /** Colchón mínimo que debe quedar libre tras descargar. */
    const val RESERVE_BYTES: Long = 1_500L * 1024 * 1024 // 1.5 GB

    fun freeSpaceBytes(context: Context): Long = runCatching {
        val dir: File = context.applicationContext.filesDir
        StatFs(dir.absolutePath).availableBytes
    }.getOrDefault(0L)

    /** Bitrate típico sostenido por altura de video (bps). */
    fun typicalBitrateBps(maxHeightPx: Int?): Long = when {
        maxHeightPx == null -> 2_800_000L
        maxHeightPx >= 2000 -> 14_000_000L
        maxHeightPx >= 1000 -> 5_500_000L
        maxHeightPx >= 700 -> 2_500_000L
        maxHeightPx >= 450 -> 1_100_000L
        else -> 650_000L
    }

    fun estimateBytes(maxHeightPx: Int?, durationMs: Long): Long {
        val effectiveDurationMs = if (durationMs > 0) durationMs else 45L * 60_000L // ~45 min típico
        val bitrate = typicalBitrateBps(maxHeightPx)
        return (bitrate / 8) * (effectiveDurationMs / 1000)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val gb = bytes / 1_073_741_824.0
        val mb = bytes / 1_048_576.0
        return when {
            gb >= 1.0 -> String.format(java.util.Locale.US, "%.1f GB", gb)
            else -> String.format(java.util.Locale.US, "%.0f MB", mb)
        }
    }

    data class ScoredOption(
        val option: DownloadQualityOption,
        val estimatedBytes: Long,
        val fitsWithReserve: Boolean,
        val isRecommended: Boolean
    )

    /**
     * Ordena/recomienda: la opción recomendada es la de mayor calidad cuyo
     * tamaño estimado quepa en (espacio libre − reserva). Si ninguna cabe,
     * la de menor calidad (y ninguna queda marcada como "cabe").
     */
    fun score(
        options: List<DownloadQualityOption>,
        freeBytes: Long,
        durationMs: Long = 0L,
        explicitBitrateBps: Long? = null
    ): List<ScoredOption> {
        if (options.isEmpty()) return emptyList()
        val usable = (freeBytes - RESERVE_BYTES).coerceAtLeast(0L)
        val estimates = options.map { opt ->
            val est = if (explicitBitrateBps != null && explicitBitrateBps > 0 &&
                durationMs > 0 && opt.maxBitrateBps != null
            ) {
                // Escala el bitrate explícito si la opción lo declara.
                (explicitBitrateBps / 8) * (durationMs / 1000)
            } else {
                estimateBytes(opt.maxHeightPx, durationMs)
            }
            est
        }
        // Mayor altura primero, null (Auto) tratada como la más alta.
        val byQualityDesc = options.indices.sortedByDescending { i ->
            options[i].maxHeightPx ?: Int.MAX_VALUE
        }
        val recommendedIndex = byQualityDesc.firstOrNull { estimates[it] <= usable }
            ?: byQualityDesc.lastOrNull()
        return options.mapIndexed { i, opt ->
            ScoredOption(
                option = opt,
                estimatedBytes = estimates[i],
                fitsWithReserve = estimates[i] <= usable,
                isRecommended = i == recommendedIndex
            )
        }
    }

    fun recommendedOption(
        options: List<DownloadQualityOption>,
        freeBytes: Long,
        durationMs: Long = 0L
    ): DownloadQualityOption? =
        score(options, freeBytes, durationMs).firstOrNull { it.isRecommended }?.option

    /** Etiqueta corta para mostrar junto a una opción en la hoja de descarga. */
    fun badgeFor(scored: ScoredOption): String = when {
        scored.isRecommended && scored.fitsWithReserve -> "Recomendado según tu espacio"
        scored.isRecommended -> "La opción más liviana disponible"
        !scored.fitsWithReserve -> "Sin espacio suficiente (${formatBytes(scored.estimatedBytes)})"
        else -> formatBytes(scored.estimatedBytes)
    }
}
