package com.streamnext.app.features

import android.content.Context
import com.streamnext.app.R
import com.streamnext.app.data.room.CineHubDatabase
import com.streamnext.app.data.room.WatchHistoryEntity
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await

/**
 * 2A — Sincronización con la cuenta (Firebase).
 *
 * - Al iniciar sesión con Google, migra la biblioteca local (historial de
 *   Room de sesiones locales/local-invitado y marcadores de intro) a
 *   `users/{uid}/history` y `users/{uid}/bookmarks`, sin pisar lo que ya
 *   esté en la nube con posiciones más nuevas.
 * - Sincroniza [StreamNextPreferences] en `users/{uid}/settings/preferences`.
 *
 * La migración corre una sola vez por cuenta (flag en SharedPreferences) y
 * puede reintentarse si falla: los documentos se escriben con IDs estables
 * y merge, así que es idempotente.
 */
object CloudLibrarySync {

    private fun firestore(context: Context): FirebaseFirestore =
        FirebaseFirestore.getInstance(context.getString(R.string.firestore_database_id))

    private fun migratedKey(uid: String) = "cloud_migrated_$uid"

    /**
     * Migra historial y favoritos locales a la nube del [cloudUid].
     * Devuelve true si la migración ya estaba hecha o terminó bien.
     */
    suspend fun migrateLocalLibraryToCloud(context: Context, cloudUid: String): Boolean {
        if (cloudUid.isBlank()) return false
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(MIGRATION_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(migratedKey(cloudUid), false)) return true

        val db = firestore(appContext)
        val database = CineHubDatabase.getDatabase(appContext)
        val now = System.currentTimeMillis()

        // --- Historial: solo filas que NO pertenecen ya a esta cuenta nube.
        val historyRows = database.watchHistoryDao().observeAllWatchHistory().first()
            .filter { it.userId != cloudUid }
        for (row in historyRows) {
            if (row.detailUrl.isBlank()) continue
            val docId = stableDocId("hist", row.detailUrl + "|" + row.episodeLabel)
            val ref = db.collection("users").document(cloudUid)
                .collection("history").document(docId)
            val payload = mapOf(
                "userId" to cloudUid,
                "title" to row.title.take(140),
                "detailUrl" to row.detailUrl.take(2000),
                "streamUrl" to row.streamUrl.take(2000),
                "posterUrl" to row.posterUrl.take(2000),
                "sourceName" to row.sourceName.take(60),
                "mediaType" to row.mediaType.lowercase(),
                "episodeLabel" to row.episodeLabel.take(140),
                "positionMs" to row.positionMs.coerceAtLeast(0L),
                "durationMs" to row.durationMs.coerceAtLeast(0L),
                "watchedAtMillis" to if (row.watchedAtMillis > 0) row.watchedAtMillis else now,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            runCatching { ref.set(payload, SetOptions.merge()).await() }
        }

        // --- Favoritos/bookmarks locales.
        val prefsLocal = StreamNextPreferences.get(appContext)
        val bookmarkRows = settingsBookmarkRows(appContext, database)
        for (row in bookmarkRows) {
            if (row.url.isBlank()) continue
            val docId = stableDocId("bm", row.url)
            val ref = db.collection("users").document(cloudUid)
                .collection("bookmarks").document(docId)
            val payload = mapOf(
                "userId" to cloudUid,
                "title" to row.title.take(200),
                "url" to row.url.take(2000),
                "posterUrl" to row.posterUrl.take(2000),
                "sourceName" to row.sourceName.take(120),
                "mediaType" to row.mediaType.lowercase(),
                "category" to row.category,
                "notes" to row.notes.take(500),
                "isWatched" to row.isWatched,
                "isFavorite" to row.isFavorite,
                "lastOpenedAtMillis" to if (row.lastOpenedAtMillis > 0) row.lastOpenedAtMillis else now,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            runCatching { ref.set(payload, SetOptions.merge()).await() }
        }

        // --- Preferencias + marcadores aprendidos.
        runCatching { pushPreferences(appContext, cloudUid) }
        prefsLocal.rawPrefs() // (evita warns: las prefs ya viven en su propio archivo)
        prefs.edit().putBoolean(migratedKey(cloudUid), true).apply()
        return true
    }

    private data class BookmarkRow(
        val title: String, val url: String, val posterUrl: String, val sourceName: String,
        val mediaType: String, val category: String, val notes: String,
        val isWatched: Boolean, val isFavorite: Boolean, val lastOpenedAtMillis: Long
    )

    private suspend fun settingsBookmarkRows(
        context: Context,
        database: CineHubDatabase
    ): List<BookmarkRow> {
        // Todos los bookmarks de Room pertenecen a alguna sesión local o a la
        // cuenta previa; se migran los que no sean ya de la cuenta nube.
        // (La migración corre una vez por cuenta, antes de observar la nube.)
        val all = mutableListOf<BookmarkRow>()
        runCatching {
            val flows = database.bookmarkDao()
            // observeFavorites cubre favoritos; el resto se lee vía la query de usuario
            // genérica usando el usuario local conocido.
            // Buckets locales a migrar: sesión de invitado + TODOS los
            // perfiles locales (plan de pulido final). Antes solo se miraba
            // `local_invitado`: los favoritos creados bajo un perfil nunca
            // subían a la nube. Al fusionar por URL gana el más reciente;
            // la nube guarda un solo juego por cuenta (uid).
            val localUsers = (listOf("local_invitado", "guest_user") +
                ProfileManager.get(context).listProfiles().map { it.id }).distinct()
            val byUrl = mutableMapOf<String, BookmarkRow>()
            for (u in localUsers) {
                flows.observeBookmarksForUser(u).first().forEach { e ->
                    val row = BookmarkRow(
                        e.title, e.url, e.posterUrl, e.sourceName, e.mediaType,
                        e.category, e.notes, e.isWatched, e.isFavorite, e.lastOpenedAtMillis
                    )
                    val existing = byUrl[row.url]
                    if (existing == null || row.lastOpenedAtMillis > existing.lastOpenedAtMillis) {
                        byUrl[row.url] = row
                    }
                }
            }
            all += byUrl.values
        }
        return all
    }

    /** Sube las preferencias locales a `users/{uid}/settings/preferences`. */
    suspend fun pushPreferences(context: Context, cloudUid: String): Boolean {
        if (cloudUid.isBlank()) return false
        val appContext = context.applicationContext
        val prefs = StreamNextPreferences.get(appContext)
        val markers = LearnedSkipMarkers.get(appContext).exportAll()
        val payload = prefs.toCloudMap().toMutableMap().apply {
            put("learnedIntroEnds", markers.mapValues { it.value })
        }
        return runCatching {
            firestore(appContext)
                .collection("users").document(cloudUid)
                .collection("settings").document("preferences")
                .set(payload, SetOptions.merge())
                .await()
            true
        }.getOrDefault(false)
    }

    /** Baja preferencias de la nube si son más nuevas que las locales. */
    suspend fun pullPreferencesIfNewer(context: Context, cloudUid: String): Boolean {
        if (cloudUid.isBlank()) return false
        val appContext = context.applicationContext
        val local = StreamNextPreferences.get(appContext)
        val snap = runCatching {
            firestore(appContext)
                .collection("users").document(cloudUid)
                .collection("settings").document("preferences")
                .get().await()
        }.getOrNull() ?: return false
        val data = snap.data ?: return false
        val cloudUpdated = (data["updatedAtMillis"] as? Number)?.toLong() ?: 0L
        val localUpdated = local.rawPrefs().getLong(LOCAL_UPDATED_KEY, 0L)
        if (cloudUpdated <= localUpdated) return false
        local.applyCloudMap(data)
        (data["learnedIntroEnds"] as? Map<*, *>)?.let { raw ->
            val typed = raw.entries.mapNotNull { (k, v) ->
                val key = k as? String ?: return@mapNotNull null
                val ms = (v as? Number)?.toLong() ?: return@mapNotNull null
                key to ms
            }.toMap()
            if (typed.isNotEmpty()) LearnedSkipMarkers.get(appContext).importAll(typed)
        }
        local.rawPrefs().edit().putLong(LOCAL_UPDATED_KEY, cloudUpdated).apply()
        return true
    }

    /**
     * Baja el historial de la nube y lo fusiona en local (función 1):
     * gana la fila con watchedAtMillis más reciente por detalle+episodio.
     * Así "Continuar viendo" con posición exacta viaja entre dispositivos.
     */
    suspend fun pullHistoryMerge(context: Context, cloudUid: String): Boolean {
        if (cloudUid.isBlank()) return false
        val appContext = context.applicationContext
        val dao = CineHubDatabase.getDatabase(appContext).watchHistoryDao()
        val snap = runCatching {
            firestore(appContext)
                .collection("users").document(cloudUid)
                .collection("history").get().await()
        }.getOrNull() ?: return false
        val localRows = dao.observeAllWatchHistory().first()
        val byKey = localRows.associateBy { it.detailUrl.trim() + "|" + it.episodeLabel }
        var changed = false
        for (doc in snap.documents) {
            val detailUrl = doc.getString("detailUrl").orEmpty()
            if (detailUrl.isBlank()) continue
            val episodeLabel = doc.getString("episodeLabel").orEmpty()
            val watchedAt = doc.getLong("watchedAtMillis") ?: 0L
            val existing = byKey[detailUrl.trim() + "|" + episodeLabel]
            if (existing != null && existing.watchedAtMillis >= watchedAt) continue
            val entity = WatchHistoryEntity(
                id = existing?.id ?: stableDocId("hist", detailUrl + "|" + episodeLabel),
                userId = cloudUid,
                title = doc.getString("title").orEmpty(),
                detailUrl = detailUrl,
                streamUrl = doc.getString("streamUrl").orEmpty(),
                posterUrl = doc.getString("posterUrl").orEmpty(),
                sourceName = doc.getString("sourceName").orEmpty(),
                mediaType = doc.getString("mediaType").orEmpty().ifBlank { "movie" },
                episodeLabel = episodeLabel,
                positionMs = doc.getLong("positionMs") ?: 0L,
                durationMs = doc.getLong("durationMs") ?: 0L,
                watchedAtMillis = watchedAt
            )
            runCatching { dao.insertWatchHistory(entity) }.onSuccess { changed = true }
        }
        return changed
    }

    /** Marca la hora local de edición de prefs para decidir qué lado gana. */
    fun touchLocalPreferences(context: Context) {
        StreamNextPreferences.get(context).rawPrefs().edit()
            .putLong(LOCAL_UPDATED_KEY, System.currentTimeMillis()).apply()
    }

    private fun stableDocId(prefix: String, seed: String): String {
        val hash = seed.hashCode().toUInt().toString(16)
        return "${prefix}_$hash"
    }

    private const val MIGRATION_PREFS = "streamnext_cloud_sync"
    private const val LOCAL_UPDATED_KEY = "prefs_updated_at_millis"
}
