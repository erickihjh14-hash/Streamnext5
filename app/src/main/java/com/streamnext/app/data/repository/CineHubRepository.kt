package com.streamnext.app.data.repository

import android.content.Context
import com.streamnext.app.R
import com.streamnext.app.data.firebase.OperationType
import com.streamnext.app.data.firebase.handleFirestoreError
import com.streamnext.app.data.model.ContentBookmark
import com.streamnext.app.data.model.HostedEpisode
import com.streamnext.app.data.model.HostedMediaItem
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.PERSONAL_SERVER_SOURCE_NAME
import com.streamnext.app.data.model.StreamingSource
import com.streamnext.app.data.model.WatchHistoryItem
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import com.streamnext.app.data.room.CineHubDatabase
import com.streamnext.app.data.room.LocalBookmarkRepository
import com.streamnext.app.data.room.LocalWatchHistoryRepository

class CineHubRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
    private val localStore: LocalUserLibraryStore? = null,
    private val sessionUserId: String? = null,
    private val roomHistoryRepo: LocalWatchHistoryRepository? = null,
    private val roomBookmarkRepo: LocalBookmarkRepository? = null
) {
    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        auth = Firebase.auth,
        localStore = LocalUserLibraryStore(
            context.applicationContext.getSharedPreferences("cinehub_local_library", Context.MODE_PRIVATE)
        ),
        roomHistoryRepo = LocalWatchHistoryRepository(
            CineHubDatabase.getDatabase(context.applicationContext).watchHistoryDao()
        ),
        roomBookmarkRepo = LocalBookmarkRepository(
            CineHubDatabase.getDatabase(context.applicationContext).bookmarkDao()
        )
    )

    private val activeLocalStore: LocalUserLibraryStore by lazy {
        localStore ?: LocalUserLibraryStore(null)
    }

    private val activeRoomHistory: LocalWatchHistoryRepository?
        get() = roomHistoryRepo

    private val activeRoomBookmarks: LocalBookmarkRepository?
        get() = roomBookmarkRepo

    private fun isLocalOnlyUser(userId: String): Boolean = isLocalOnlyUserId(userId)

    /**
     * Bucket local (Room/LocalStore, sin Firestore): sesión de invitado,
     * sesión `local_*` y perfiles locales `profile_*` (plan de pulido
     * final). Sin esto, el historial/marcadores de un perfil se leían por
     * la ruta de Firestore (`users/profile_...`) y la nube los rechazaba.
     * El ViewModel solo delega en el perfil cuando la cuenta es local; con
     * cuenta en la nube el bucket sigue siendo el uid.
     */

    /** Bucket local efectivo para una operación de biblioteca: el explícito
     *  (perfil) si es local; si no, la sesión local activa. */
    private fun effectiveLocalBucket(explicitUserId: String?): String? =
        explicitUserId?.takeIf { isLocalOnlyUser(it) } ?: activeLocalSessionId()

    private fun activeLocalSessionId(): String? {
        if (auth.currentUser != null) return null
        val sid = sessionUserId ?: return null
        return sid.takeIf { isLocalOnlyUser(it) }
    }

    private fun requireUserId(): String {
        return auth.currentUser?.uid
            ?: throw IllegalStateException("El usuario debe iniciar sesión con Google antes de acceder a Firestore.")
    }

    private fun sourcesCollection(uid: String) =
        db.collection("users").document(uid).collection("sources")

    private fun bookmarksCollection(uid: String) =
        db.collection("users").document(uid).collection("bookmarks")

    private fun historyCollection(uid: String) =
        db.collection("users").document(uid).collection("history")

    private fun hostedMediaCollection(uid: String) =
        db.collection("users").document(uid).collection("hosted_media")

    private fun hostedEpisodesCollection(uid: String, mediaId: String) =
        hostedMediaCollection(uid).document(mediaId).collection("episodes")

    fun observeSources(userId: String): Flow<List<StreamingSource>> = flow {
        if (isLocalOnlyUser(userId)) {
            emitAll(activeLocalStore.observeSources(userId))
            return@flow
        }
        val path = "users/$userId/sources"
        emitAll(
            sourcesCollection(userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        StreamingSource::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareByDescending<StreamingSource> { it.isFavorite }
                            .thenByDescending { it.createdAt ?: Timestamp(0, 0) }
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path) { auth }
                    }
                    throw error
                }
        )
    }

    fun observeBookmarks(userId: String): Flow<List<ContentBookmark>> = flow {
        val roomRepo = activeRoomBookmarks
        if (isLocalOnlyUser(userId)) {
            if (roomRepo != null) {
                emitAll(roomRepo.observeBookmarks(userId))
                return@flow
            }
            emitAll(activeLocalStore.observeBookmarks(userId))
            return@flow
        }
        val path = "users/$userId/bookmarks"
        emitAll(
            bookmarksCollection(userId)
                .snapshots()
                .map { snapshot ->
                    val bookmarks = snapshot.toObjects(
                        ContentBookmark::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareByDescending<ContentBookmark> { it.isFavorite }
                            .thenByDescending { it.lastOpenedAtMillis }
                            .thenByDescending { it.createdAt ?: Timestamp(0, 0) }
                    )
                    roomRepo?.let { repo ->
                        CoroutineScope(Dispatchers.IO).launch {
                            bookmarks.forEach { bm -> repo.saveBookmark(userId, bm) }
                        }
                    }
                    bookmarks
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    
                    if (roomRepo != null) {
                        try {
                            emitAll(roomRepo.observeBookmarks(userId))
                            return@catch
                        } catch (_: Exception) {}
                    }
                    
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path) { auth }
                    }
                    throw error
                }
        )
    }

    fun observeHistory(userId: String): Flow<List<WatchHistoryItem>> = flow {
        if (isLocalOnlyUser(userId)) {
            val roomRepo = activeRoomHistory
            if (roomRepo != null) {
                emitAll(roomRepo.observeWatchHistory(userId))
                return@flow
            }
            emitAll(activeLocalStore.observeHistory(userId))
            return@flow
        }
        val path = "users/$userId/history"
        emitAll(
            historyCollection(userId)
                .orderBy("watchedAtMillis", Query.Direction.DESCENDING)
                .limit(100)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        WatchHistoryItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.watchedAtMillis }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path) { auth }
                    }
                    throw error
                }
        )
    }

    suspend fun addSource(
        name: String,
        url: String,
        category: String,
        description: String,
        accentHex: String,
        isFavorite: Boolean,
        useDesktopMode: Boolean,
        itemSelector: String = "",
        titleSelector: String = "",
        posterSelector: String = "",
        linkSelector: String = ""
    ): Result<String> {
        activeLocalSessionId()?.let { localId ->
            val id = activeLocalStore.addSource(
                localId,
                StreamingSource(
                    userId = localId,
                    name = name.trim().take(60),
                    url = url.trim().take(500),
                    category = category,
                    description = description.trim().take(200),
                    accentHex = accentHex,
                    isFavorite = isFavorite,
                    useDesktopMode = useDesktopMode,
                    itemSelector = itemSelector.trim().take(120),
                    titleSelector = titleSelector.trim().take(120),
                    posterSelector = posterSelector.trim().take(120),
                    linkSelector = linkSelector.trim().take(120)
                )
            )
            return Result.success(id)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = sourcesCollection(uid).document()
        val payload = mapOf(
            "userId" to uid,
            "name" to name.trim().take(60),
            "url" to url.trim().take(500),
            "category" to category,
            "description" to description.trim().take(200),
            "accentHex" to accentHex,
            "isFavorite" to isFavorite,
            "useDesktopMode" to useDesktopMode,
            "itemSelector" to itemSelector.trim().take(120),
            "titleSelector" to titleSelector.trim().take(120),
            "posterSelector" to posterSelector.trim().take(120),
            "linkSelector" to linkSelector.trim().take(120),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        return try {
            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun updateSource(source: StreamingSource): Result<Unit> {
        activeLocalSessionId()?.let { localId ->
            activeLocalStore.updateSource(localId, source)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        require(source.id.isNotBlank()) { "Source ID must not be blank" }
        val docRef = sourcesCollection(uid).document(source.id)
        val updates = mapOf(
            "name" to source.name.trim().take(60),
            "url" to source.url.trim().take(500),
            "category" to source.category,
            "description" to source.description.trim().take(200),
            "accentHex" to source.accentHex,
            "isFavorite" to source.isFavorite,
            "useDesktopMode" to source.useDesktopMode,
            "itemSelector" to source.itemSelector.trim().take(120),
            "titleSelector" to source.titleSelector.trim().take(120),
            "posterSelector" to source.posterSelector.trim().take(120),
            "linkSelector" to source.linkSelector.trim().take(120),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        return try {
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun toggleSourceFavorite(sourceId: String, isFavorite: Boolean): Result<Unit> {
        activeLocalSessionId()?.let { localId ->
            activeLocalStore.toggleSourceFavorite(localId, sourceId, isFavorite)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = sourcesCollection(uid).document(sourceId)
        return try {
            docRef.update(
                mapOf(
                    "isFavorite" to isFavorite,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun deleteSource(sourceId: String): Result<Unit> {
        activeLocalSessionId()?.let { localId ->
            activeLocalStore.deleteSource(localId, sourceId)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = sourcesCollection(uid).document(sourceId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun getSourceById(userId: String, sourceId: String): Result<StreamingSource?> {
        val docRef = sourcesCollection(userId).document(sourceId)
        return try {
            val snap = docRef.get().await()
            Result.success(
                snap.toObject(
                    StreamingSource::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun addBookmark(
        title: String,
        url: String,
        sourceName: String,
        posterUrl: String = "",
        mediaType: String = MediaType.MOVIE.wireValue,
        category: String,
        notes: String,
        isFavorite: Boolean,
        userId: String? = null
    ): Result<String> {
        val safeMediaType = MediaType.fromWire(mediaType).wireValue
        effectiveLocalBucket(userId)?.let { localId ->
            val bookmark = ContentBookmark(
                id = "lbm_" + java.util.UUID.randomUUID().toString().take(12),
                userId = localId,
                title = title.trim().take(120),
                url = url.trim().take(500),
                sourceName = sourceName.trim().take(60),
                posterUrl = posterUrl.trim().take(500),
                mediaType = safeMediaType,
                category = category,
                notes = notes.trim().take(300),
                isWatched = false,
                isFavorite = isFavorite,
                lastOpenedAtMillis = System.currentTimeMillis()
            )
            // Mismo id en Room y en el almacén local: la lectura usa Room si
            // está inyectado y el almacén si no; escribir en ambos mantiene
            // la migración a la nube (CloudLibrarySync lee de ambos).
            activeRoomBookmarks?.saveBookmark(localId, bookmark)
            val id = activeLocalStore.addBookmark(localId, bookmark)
            return Result.success(id)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = bookmarksCollection(uid).document()
        val payload = mapOf(
            "userId" to uid,
            "title" to title.trim().take(120),
            "url" to url.trim().take(500),
            "sourceName" to sourceName.trim().take(60),
            "posterUrl" to posterUrl.trim().take(500),
            "mediaType" to safeMediaType,
            "category" to category,
            "notes" to notes.trim().take(300),
            "isWatched" to false,
            "isFavorite" to isFavorite,
            "lastOpenedAtMillis" to System.currentTimeMillis(),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        return try {
            docRef.set(payload).await()
            val newBm = ContentBookmark(
                id = docRef.id,
                userId = uid,
                title = title.trim().take(120),
                url = url.trim().take(500),
                sourceName = sourceName.trim().take(60),
                posterUrl = posterUrl.trim().take(500),
                mediaType = safeMediaType,
                category = category,
                notes = notes.trim().take(300),
                isWatched = false,
                isFavorite = isFavorite,
                lastOpenedAtMillis = System.currentTimeMillis()
            )
            activeRoomBookmarks?.saveBookmark(uid, newBm)
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun updateBookmark(bookmark: ContentBookmark, userId: String? = null): Result<Unit> {
        effectiveLocalBucket(userId ?: bookmark.userId.ifBlank { null })?.let { localId ->
            activeRoomBookmarks?.saveBookmark(localId, bookmark)
            activeLocalStore.updateBookmark(localId, bookmark)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        require(bookmark.id.isNotBlank()) { "Bookmark ID must not be blank" }
        val docRef = bookmarksCollection(uid).document(bookmark.id)
        val safeMediaType = MediaType.fromWire(bookmark.mediaType).wireValue
        val updates = mapOf(
            "title" to bookmark.title.trim().take(120),
            "url" to bookmark.url.trim().take(500),
            "sourceName" to bookmark.sourceName.trim().take(60),
            "posterUrl" to bookmark.posterUrl.trim().take(500),
            "mediaType" to safeMediaType,
            "category" to bookmark.category,
            "notes" to bookmark.notes.trim().take(300),
            "isWatched" to bookmark.isWatched,
            "isFavorite" to bookmark.isFavorite,
            "lastOpenedAtMillis" to bookmark.lastOpenedAtMillis,
            "updatedAt" to FieldValue.serverTimestamp()
        )
        return try {
            docRef.update(updates).await()
            activeRoomBookmarks?.saveBookmark(uid, bookmark)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun toggleBookmarkFavorite(bookmarkId: String, isFavorite: Boolean, userId: String? = null): Result<Unit> {
        effectiveLocalBucket(userId)?.let { localId ->
            activeRoomBookmarks?.toggleFavorite(bookmarkId, isFavorite)
            activeLocalStore.toggleBookmarkFavorite(localId, bookmarkId, isFavorite)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = bookmarksCollection(uid).document(bookmarkId)
        return try {
            docRef.update(
                mapOf(
                    "isFavorite" to isFavorite,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            activeRoomBookmarks?.toggleFavorite(bookmarkId, isFavorite)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun toggleBookmarkWatched(bookmarkId: String, isWatched: Boolean, userId: String? = null): Result<Unit> {
        effectiveLocalBucket(userId)?.let { localId ->
            activeRoomBookmarks?.toggleWatched(bookmarkId, isWatched)
            activeLocalStore.toggleBookmarkWatched(localId, bookmarkId, isWatched)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = bookmarksCollection(uid).document(bookmarkId)
        return try {
            docRef.update(
                mapOf(
                    "isWatched" to isWatched,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            activeRoomBookmarks?.toggleWatched(bookmarkId, isWatched)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun markBookmarkOpened(bookmarkId: String, userId: String? = null): Result<Unit> {
        effectiveLocalBucket(userId)?.let { localId ->
            activeRoomBookmarks?.markOpened(bookmarkId)
            activeLocalStore.markBookmarkOpened(localId, bookmarkId)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = bookmarksCollection(uid).document(bookmarkId)
        return try {
            docRef.update(
                mapOf(
                    "lastOpenedAtMillis" to System.currentTimeMillis(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            activeRoomBookmarks?.markOpened(bookmarkId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun deleteBookmark(bookmarkId: String, userId: String? = null): Result<Unit> {
        effectiveLocalBucket(userId)?.let { localId ->
            activeRoomBookmarks?.deleteBookmark(bookmarkId)
            activeLocalStore.deleteBookmark(localId, bookmarkId)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = bookmarksCollection(uid).document(bookmarkId)
        return try {
            docRef.delete().await()
            activeRoomBookmarks?.deleteBookmark(bookmarkId)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    // --- Watch History (Cloud when signed in with Google, Local when signed in without Google) ---

    suspend fun recordWatchHistory(
        userId: String,
        title: String,
        detailUrl: String,
        streamUrl: String = "",
        posterUrl: String = "",
        sourceName: String = "",
        mediaType: String = MediaType.MOVIE.wireValue,
        episodeLabel: String = "",
        positionMs: Long = 0L,
        durationMs: Long = 0L
    ): Result<String> {
        val rawPrimaryUrl = detailUrl.trim().ifBlank { streamUrl.trim() }
        val safeDetailUrl = normalizeHistoryUrl(rawPrimaryUrl)
            ?: return Result.failure(IllegalArgumentException("URL inválida para el historial"))
        val safeTitle = title.trim().ifBlank { "Video" }.take(140)
        val safeStreamUrl = normalizeOptionalHistoryUrl(streamUrl)
        val safePosterUrl = normalizeOptionalHistoryUrl(posterUrl)
        val safeSourceName = sourceName.trim().take(60)
        val safeMediaType = MediaType.fromWire(mediaType).wireValue
        val safeEpisodeLabel = episodeLabel.trim().take(140)
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        val nowMs = System.currentTimeMillis().coerceAtLeast(1L)
        val docId = buildHistoryDocId(safeDetailUrl, safeEpisodeLabel, safeTitle, safeMediaType)

        if (isLocalOnlyUser(userId)) {
            val historyItem = WatchHistoryItem(
                id = docId,
                userId = userId,
                title = safeTitle,
                detailUrl = safeDetailUrl,
                streamUrl = safeStreamUrl,
                posterUrl = safePosterUrl,
                sourceName = safeSourceName,
                mediaType = safeMediaType,
                episodeLabel = safeEpisodeLabel,
                positionMs = safePos,
                durationMs = safeDur,
                watchedAtMillis = nowMs
            )
            activeRoomHistory?.saveWatchHistory(historyItem)
            val savedId = activeLocalStore.upsertHistory(userId, historyItem)
            return Result.success(savedId)
        }

        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = historyCollection(uid).document(docId)
        return try {
            val existingSnap = docRef.get().await()
            if (existingSnap.exists()) {
                val existingPos = existingSnap.getLong("positionMs") ?: 0L
                val existingDur = existingSnap.getLong("durationMs") ?: 0L
                val existingPoster = existingSnap.getString("posterUrl").orEmpty()
                val existingEpisode = existingSnap.getString("episodeLabel").orEmpty()
                val sameEpisode = existingEpisode.equals(safeEpisodeLabel, ignoreCase = true)
                val resolvedPos = when {
                    safePos > 0L -> safePos
                    sameEpisode -> existingPos
                    else -> 0L
                }
                val resolvedDur = when {
                    safeDur > 0L -> safeDur
                    sameEpisode -> existingDur
                    else -> 0L
                }
                val updates = mapOf(
                    "title" to safeTitle,
                    "detailUrl" to safeDetailUrl,
                    "streamUrl" to safeStreamUrl,
                    "posterUrl" to safePosterUrl.ifBlank { existingPoster },
                    "sourceName" to safeSourceName,
                    "mediaType" to safeMediaType,
                    "episodeLabel" to safeEpisodeLabel,
                    "positionMs" to resolvedPos,
                    "durationMs" to resolvedDur,
                    "watchedAtMillis" to nowMs,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updates).await()
            } else {
                val payload = mapOf(
                    "userId" to uid,
                    "title" to safeTitle,
                    "detailUrl" to safeDetailUrl,
                    "streamUrl" to safeStreamUrl,
                    "posterUrl" to safePosterUrl,
                    "sourceName" to safeSourceName,
                    "mediaType" to safeMediaType,
                    "episodeLabel" to safeEpisodeLabel,
                    "positionMs" to safePos,
                    "durationMs" to safeDur,
                    "watchedAtMillis" to nowMs,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(docId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun updateWatchProgress(
        userId: String,
        historyId: String,
        positionMs: Long,
        durationMs: Long
    ): Result<Unit> {
        if (historyId.isBlank()) return Result.success(Unit)
        val safePos = positionMs.coerceAtLeast(0L)
        val safeDur = durationMs.coerceAtLeast(0L)
        if (isLocalOnlyUser(userId)) {
            activeRoomHistory?.updateProgress(userId, historyId, safePos, safeDur, System.currentTimeMillis().coerceAtLeast(1L))
            activeLocalStore.updateHistoryProgress(userId, historyId, safePos, safeDur)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = historyCollection(uid).document(historyId)
        return try {
            docRef.update(
                mapOf(
                    "positionMs" to safePos,
                    "durationMs" to safeDur,
                    "watchedAtMillis" to System.currentTimeMillis().coerceAtLeast(1L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun deleteWatchHistoryItem(userId: String, historyId: String): Result<Unit> {
        if (isLocalOnlyUser(userId)) {
            activeRoomHistory?.deleteWatchHistoryItem(userId, historyId)
            activeLocalStore.deleteHistoryItem(userId, historyId)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = historyCollection(uid).document(historyId)
        return try {
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun clearWatchHistory(userId: String): Result<Unit> {
        if (isLocalOnlyUser(userId)) {
            activeRoomHistory?.clearWatchHistory(userId)
            activeLocalStore.clearHistory(userId)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val colRef = historyCollection(uid)
        return try {
            val snap = colRef.get().await()
            if (!snap.isEmpty) {
                val batch = db.batch()
                snap.documents.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, colRef.path) { auth }
            Result.failure(e)
        }
    }

    // --- Personal Media Server (Mi Servidor · Movies, Series & Episodes) ---

    fun observeHostedMedia(userId: String): Flow<List<HostedMediaItem>> = flow {
        if (isLocalOnlyUser(userId)) {
            emitAll(activeLocalStore.observeHostedMedia(userId))
            return@flow
        }
        val path = "users/$userId/hosted_media"
        emitAll(
            hostedMediaCollection(userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        HostedMediaItem::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareByDescending<HostedMediaItem> { it.pinned }
                            .thenByDescending { it.updatedAt ?: it.createdAt ?: Timestamp(0, 0) }
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path) { auth }
                    }
                    throw error
                }
        )
    }

    fun observeHostedEpisodes(userId: String, mediaId: String): Flow<List<HostedEpisode>> = flow {
        if (mediaId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        if (isLocalOnlyUser(userId)) {
            emitAll(activeLocalStore.observeHostedEpisodes(userId, mediaId))
            return@flow
        }
        val path = "users/$userId/hosted_media/$mediaId/episodes"
        emitAll(
            hostedEpisodesCollection(userId, mediaId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        HostedEpisode::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedWith(
                        compareBy<HostedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber }
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path) { auth }
                    }
                    throw error
                }
        )
    }

    suspend fun getHostedEpisodesOnce(userId: String, mediaId: String): Result<List<HostedEpisode>> {
        if (mediaId.isBlank()) return Result.success(emptyList())
        if (isLocalOnlyUser(userId)) {
            return Result.success(activeLocalStore.getHostedEpisodesOnce(userId, mediaId))
        }
        val col = hostedEpisodesCollection(userId, mediaId)
        return try {
            val snap = col.get().await()
            val list = snap.toObjects(
                HostedEpisode::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ).sortedWith(compareBy<HostedEpisode> { it.seasonNumber }.thenBy { it.episodeNumber })
            Result.success(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, col.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun addHostedMedia(
        title: String,
        mediaType: String,
        streamUrl: String,
        vidhideUrl: String = "",
        backupStreamUrl: String = "",
        posterUrl: String = "",
        synopsis: String = "",
        year: String = "",
        qualityLabel: String = "",
        originPageUrl: String = "",
        sourceLabel: String = PERSONAL_SERVER_SOURCE_NAME,
        pinned: Boolean = false,
        initialEpisodes: List<HostedEpisode> = emptyList()
    ): Result<String> {
        val safeStream = normalizeHistoryUrl(streamUrl.ifBlank { vidhideUrl }.ifBlank { backupStreamUrl })
            ?: return Result.failure(IllegalArgumentException("Debes indicar un enlace HTTP/HTTPS válido de stream o VidHide."))
        val safeMediaType = if (mediaType.equals(MediaType.SERIES.wireValue, ignoreCase = true)) {
            MediaType.SERIES.wireValue
        } else {
            MediaType.MOVIE.wireValue
        }
        val safeTitle = title.trim().ifBlank { "Video en Mi Servidor" }.take(140)
        val safeVidHide = normalizeOptionalHistoryUrl(vidhideUrl)
        val safeBackup = normalizeOptionalHistoryUrl(backupStreamUrl)
        val safePoster = normalizeOptionalHistoryUrl(posterUrl)
        val safeSynopsis = synopsis.trim().take(600)
        val safeYear = year.trim().take(12)
        val safeQuality = qualityLabel.trim().take(40)
        val safeOrigin = normalizeOptionalHistoryUrl(originPageUrl)
        val safeSourceLabel = sourceLabel.trim().ifBlank { PERSONAL_SERVER_SOURCE_NAME }.take(60)
        val cleanEpisodes = initialEpisodes.mapNotNull { ep ->
            val epStream = normalizeHistoryUrl(ep.streamUrl.ifBlank { ep.vidhideUrl }) ?: return@mapNotNull null
            ep.copy(
                seasonNumber = ep.seasonNumber.coerceIn(1, 200),
                episodeNumber = ep.episodeNumber.coerceIn(1, 5000),
                title = ep.title.trim().ifBlank { "Episodio ${ep.episodeNumber.coerceAtLeast(1)}" }.take(140),
                streamUrl = epStream,
                vidhideUrl = normalizeOptionalHistoryUrl(ep.vidhideUrl)
            )
        }

        activeLocalSessionId()?.let { localId ->
            val id = activeLocalStore.addHostedMedia(
                userId = localId,
                item = HostedMediaItem(
                    userId = localId,
                    title = safeTitle,
                    mediaType = safeMediaType,
                    streamUrl = safeStream,
                    vidhideUrl = safeVidHide,
                    backupStreamUrl = safeBackup,
                    posterUrl = safePoster,
                    synopsis = safeSynopsis,
                    year = safeYear,
                    qualityLabel = safeQuality,
                    originPageUrl = safeOrigin,
                    sourceLabel = safeSourceLabel,
                    pinned = pinned,
                    episodeCount = cleanEpisodes.size
                ),
                initialEpisodes = cleanEpisodes
            )
            return Result.success(id)
        }

        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = hostedMediaCollection(uid).document()
        val payload = mapOf(
            "userId" to uid,
            "title" to safeTitle,
            "mediaType" to safeMediaType,
            "streamUrl" to safeStream,
            "vidhideUrl" to safeVidHide,
            "backupStreamUrl" to safeBackup,
            "posterUrl" to safePoster,
            "synopsis" to safeSynopsis,
            "year" to safeYear,
            "qualityLabel" to safeQuality,
            "originPageUrl" to safeOrigin,
            "sourceLabel" to safeSourceLabel,
            "pinned" to pinned,
            "episodeCount" to cleanEpisodes.size,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        return try {
            docRef.set(payload).await()
            if (cleanEpisodes.isNotEmpty()) {
                val epCol = hostedEpisodesCollection(uid, docRef.id)
                cleanEpisodes.chunked(400).forEach { chunk ->
                    val batch = db.batch()
                    chunk.forEach { ep ->
                        val epRef = epCol.document()
                        batch.set(
                            epRef,
                            mapOf(
                                "userId" to uid,
                                "mediaId" to docRef.id,
                                "seasonNumber" to ep.seasonNumber,
                                "episodeNumber" to ep.episodeNumber,
                                "title" to ep.title,
                                "streamUrl" to ep.streamUrl,
                                "vidhideUrl" to ep.vidhideUrl,
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                    batch.commit().await()
                }
            }
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun updateHostedMedia(item: HostedMediaItem): Result<Unit> {
        val safeStream = normalizeHistoryUrl(item.streamUrl.ifBlank { item.vidhideUrl }.ifBlank { item.backupStreamUrl })
            ?: return Result.failure(IllegalArgumentException("Debes indicar un enlace HTTP/HTTPS válido."))
        val safeMediaType = if (item.mediaType.equals(MediaType.SERIES.wireValue, ignoreCase = true)) {
            MediaType.SERIES.wireValue
        } else {
            MediaType.MOVIE.wireValue
        }

        activeLocalSessionId()?.let { localId ->
            activeLocalStore.updateHostedMedia(
                localId,
                item.copy(
                    mediaType = safeMediaType,
                    streamUrl = safeStream,
                    vidhideUrl = normalizeOptionalHistoryUrl(item.vidhideUrl),
                    backupStreamUrl = normalizeOptionalHistoryUrl(item.backupStreamUrl),
                    posterUrl = normalizeOptionalHistoryUrl(item.posterUrl),
                    originPageUrl = normalizeOptionalHistoryUrl(item.originPageUrl)
                )
            )
            return Result.success(Unit)
        }

        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        require(item.id.isNotBlank()) { "Hosted media ID must not be blank" }
        val docRef = hostedMediaCollection(uid).document(item.id)
        val updates = mapOf(
            "title" to item.title.trim().ifBlank { "Video en Mi Servidor" }.take(140),
            "mediaType" to safeMediaType,
            "streamUrl" to safeStream,
            "vidhideUrl" to normalizeOptionalHistoryUrl(item.vidhideUrl),
            "backupStreamUrl" to normalizeOptionalHistoryUrl(item.backupStreamUrl),
            "posterUrl" to normalizeOptionalHistoryUrl(item.posterUrl),
            "synopsis" to item.synopsis.trim().take(600),
            "year" to item.year.trim().take(12),
            "qualityLabel" to item.qualityLabel.trim().take(40),
            "originPageUrl" to normalizeOptionalHistoryUrl(item.originPageUrl),
            "sourceLabel" to item.sourceLabel.trim().ifBlank { PERSONAL_SERVER_SOURCE_NAME }.take(60),
            "pinned" to item.pinned,
            "episodeCount" to item.episodeCount.coerceIn(0, 5000),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        return try {
            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun toggleHostedPinned(mediaId: String, pinned: Boolean): Result<Unit> {
        activeLocalSessionId()?.let { localId ->
            activeLocalStore.toggleHostedPinned(localId, mediaId, pinned)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = hostedMediaCollection(uid).document(mediaId)
        return try {
            docRef.update(
                mapOf(
                    "pinned" to pinned,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun deleteHostedMedia(mediaId: String): Result<Unit> {
        activeLocalSessionId()?.let { localId ->
            activeLocalStore.deleteHostedMedia(localId, mediaId)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val docRef = hostedMediaCollection(uid).document(mediaId)
        return try {
            val epsSnap = hostedEpisodesCollection(uid, mediaId).get().await()
            if (!epsSnap.isEmpty) {
                val batch = db.batch()
                epsSnap.documents.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun addHostedEpisode(
        mediaId: String,
        seasonNumber: Int,
        episodeNumber: Int,
        title: String,
        streamUrl: String,
        vidhideUrl: String = ""
    ): Result<String> {
        val safeStream = normalizeHistoryUrl(streamUrl.ifBlank { vidhideUrl })
            ?: return Result.failure(IllegalArgumentException("Debes indicar un enlace HTTP/HTTPS válido para el episodio."))
        val safeSeason = seasonNumber.coerceIn(1, 200)
        val safeEpNum = episodeNumber.coerceIn(1, 5000)
        val safeTitle = title.trim().ifBlank { "Episodio $safeEpNum" }.take(140)
        val safeVidHide = normalizeOptionalHistoryUrl(vidhideUrl)

        activeLocalSessionId()?.let { localId ->
            val id = activeLocalStore.addHostedEpisode(
                userId = localId,
                mediaId = mediaId,
                episode = HostedEpisode(
                    userId = localId,
                    mediaId = mediaId,
                    seasonNumber = safeSeason,
                    episodeNumber = safeEpNum,
                    title = safeTitle,
                    streamUrl = safeStream,
                    vidhideUrl = safeVidHide
                )
            )
            return Result.success(id)
        }

        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val mediaRef = hostedMediaCollection(uid).document(mediaId)
        val epCol = hostedEpisodesCollection(uid, mediaId)
        val epRef = epCol.document()
        return try {
            val existingCount = epCol.get().await().size()
            epRef.set(
                mapOf(
                    "userId" to uid,
                    "mediaId" to mediaId,
                    "seasonNumber" to safeSeason,
                    "episodeNumber" to safeEpNum,
                    "title" to safeTitle,
                    "streamUrl" to safeStream,
                    "vidhideUrl" to safeVidHide,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            mediaRef.update(
                mapOf(
                    "episodeCount" to (existingCount + 1).coerceIn(0, 5000),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(epRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, epRef.path) { auth }
            Result.failure(e)
        }
    }

    suspend fun deleteHostedEpisode(mediaId: String, episodeId: String): Result<Unit> {
        activeLocalSessionId()?.let { localId ->
            activeLocalStore.deleteHostedEpisode(localId, mediaId, episodeId)
            return Result.success(Unit)
        }
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val mediaRef = hostedMediaCollection(uid).document(mediaId)
        val epCol = hostedEpisodesCollection(uid, mediaId)
        val epRef = epCol.document(episodeId)
        return try {
            epRef.delete().await()
            val remainingCount = epCol.get().await().size()
            mediaRef.update(
                mapOf(
                    "episodeCount" to remainingCount.coerceIn(0, 5000),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, epRef.path) { auth }
            Result.failure(e)
        }
    }

    companion object {
        fun isLocalOnlyUserId(userId: String): Boolean =
            userId == "guest_user" || userId.startsWith("local_") || userId.startsWith("profile_")

        fun buildHistoryDocId(
            detailUrl: String,
            episodeLabel: String,
            title: String,
            mediaType: String = ""
        ): String {
            val normalizedType = mediaType.trim().lowercase()
            val normalizedTitle = title.trim().lowercase()
                .replace(Regex("[^a-z0-9]+"), " ")
                .trim()
            val seed = if (normalizedType == MediaType.SERIES.wireValue && normalizedTitle.isNotBlank()) {
                val host = runCatching {
                    java.net.URI(detailUrl.trim()).host.orEmpty().lowercase().removePrefix("www.")
                }.getOrDefault("")
                "series|$normalizedTitle|$host"
            } else {
                "${detailUrl.trim().lowercase()}|${episodeLabel.trim().lowercase()}|${title.trim().lowercase()}"
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }
            return "hist_${hex.take(28)}"
        }

        private fun normalizeHistoryUrl(raw: String): String? {
            val trimmed = raw.trim().take(2000)
            if (trimmed.length < 8) return null
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return null
            }
            return trimmed
        }

        private fun normalizeOptionalHistoryUrl(raw: String): String {
            val trimmed = raw.trim().take(2000)
            if (trimmed.length < 8) return ""
            if (!trimmed.startsWith("http://", ignoreCase = true) &&
                !trimmed.startsWith("https://", ignoreCase = true)
            ) {
                return ""
            }
            return trimmed
        }
    }
}
