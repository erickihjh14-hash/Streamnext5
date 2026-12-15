package com.streamnext.app.features

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.streamnext.app.data.extractor.UniversalCatalogResolver
import com.streamnext.app.data.extractor.WebCatalogExtractor
import com.streamnext.app.data.model.CatalogMediaItem
import com.streamnext.app.data.model.MediaType
import java.util.concurrent.TimeUnit

/**
 * Chequeo periódico en segundo plano de episodios nuevos (plan de pulido
 * final): lo programa el sistema con WorkManager — solo con red conectada y
 * batería no baja — en vez de hilos permanentes propios que Android penaliza.
 *
 * Para cada serie seguida cuyo detalle es del catálogo universal (IMDb),
 * vuelve a pedir su meta (Cinemeta/TVMaze vía [UniversalCatalogResolver]) y
 * compara el conteo de episodios con el conocido ([NewEpisodeNotifier]).
 * Las series de fuentes web no universales se siguen evaluando al abrir su
 * detalle, como hasta ahora.
 */
class EpisodeUpdateWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val known = NewEpisodeNotifier.knownCounts(context)
        if (known.isEmpty()) return Result.success()
        val titles = NewEpisodeNotifier.knownTitles(context)
        val resolver = UniversalCatalogResolver(WebCatalogExtractor().webFetcher)

        val current = mutableMapOf<String, Pair<String, Int>>()
        for (key in known.keys) {
            val ref = UniversalCatalogResolver.parseUniversalDetailUrl(key)
                ?: continue
            val item = CatalogMediaItem(
                id = ref.imdbId,
                title = titles[key].orEmpty(),
                posterUrl = "",
                detailUrl = key,
                sourceId = "universal",
                sourceName = "Catálogo Universal",
                category = "",
                mediaType = MediaType.SERIES
            )
            val detail = runCatching {
                resolver.fetchUniversalDetail(ref, item)
            }.getOrNull() ?: continue
            if (detail.episodes.isEmpty()) continue
            // La clave guardada es la URL del detalle normalizada; la del
            // meta devuelto puede variar en la query, así que se mapea de
            // vuelta a la clave conocida para comparar contra el registro.
            current[key] = detail.item.title to detail.episodes.size
        }
        if (current.isEmpty()) return Result.success()

        val updates = EpisodeUpdateDetector.detect(known, current)
        NewEpisodeNotifier.recordCounts(
            context,
            current.mapValues { it.value.second }
        )
        if (updates.isNotEmpty()) {
            NewEpisodeNotifier.notifyNewEpisodes(context, updates)
        }
        return Result.success()
    }
}

/** Programa el chequeo periódico de episodios (idempotente). */
object EpisodeUpdateScheduler {

    private const val UNIQUE_WORK_NAME = "episode_update_check"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<EpisodeUpdateWorker>(
            12, TimeUnit.HOURS
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
            )
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
    }
}
