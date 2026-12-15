package com.streamnext.app.data.repository

import com.streamnext.app.base.FirestoreEmulatorTestBase
import com.streamnext.app.data.model.BookmarkCategory
import com.streamnext.app.data.model.MediaType
import com.streamnext.app.data.model.SourceCategory
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CineHubRepositoryRuleTest : FirestoreEmulatorTestBase() {

    @Test
    fun sourceLifecycle_authenticatedOwner_succeedsAndEmits() = runBlocking {
        val uid = signInTestUser(ALICE_EMAIL)
        val repository = CineHubRepository(firestore, auth)

        val sourceId = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.addSource(
                name = "CineIndy",
                url = "https://cineindy.example.org",
                category = SourceCategory.MOVIES.label,
                description = "Películas independientes",
                accentHex = "#E50914",
                isFavorite = false,
                useDesktopMode = true,
                itemSelector = "article.movie",
                titleSelector = "h2.title",
                posterSelector = "img.poster",
                linkSelector = "a"
            ).getOrThrow()
        }
        assertTrue(sourceId.isNotBlank())

        val emitted = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeSources(uid).first { list -> list.any { it.id == sourceId } }
        }
        assertTrue(emitted.any { it.id == sourceId && it.name == "CineIndy" && it.itemSelector == "article.movie" })

        val favResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.toggleSourceFavorite(sourceId, true)
        }
        assertTrue(favResult.isSuccess)

        val deleteResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.deleteSource(sourceId)
        }
        assertTrue(deleteResult.isSuccess)
    }

    @Test
    fun bookmarkLifecycle_authenticatedOwner_succeedsAndEmits() = runBlocking {
        val uid = signInTestUser(ALICE_EMAIL)
        val repository = CineHubRepository(firestore, auth)

        val bookmarkId = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.addBookmark(
                title = "Documental Cosmos",
                url = "https://archive.org/details/cosmos_doc",
                sourceName = "Documentales",
                posterUrl = "https://archive.org/services/img/cosmos_doc",
                mediaType = MediaType.MOVIE.wireValue,
                category = BookmarkCategory.WATCHLIST.label,
                notes = "Ver hoy",
                isFavorite = true
            ).getOrThrow()
        }
        assertTrue(bookmarkId.isNotBlank())

        val emitted = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeBookmarks(uid).first { list -> list.any { it.id == bookmarkId } }
        }
        assertTrue(emitted.any { it.id == bookmarkId && it.title == "Documental Cosmos" })

        val watchedResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.toggleBookmarkWatched(bookmarkId, true)
        }
        assertTrue(watchedResult.isSuccess)

        val deleteResult = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.deleteBookmark(bookmarkId)
        }
        assertTrue(deleteResult.isSuccess)
    }

    @Test
    fun crossUserSourceAccess_failsWithPermissionDenied() = runBlocking {
        val aliceUid = signInTestUser(ALICE_EMAIL)
        val aliceRepo = CineHubRepository(firestore, auth)
        val sourceId = withTimeout(DEFAULT_TIMEOUT_MS) {
            aliceRepo.addSource(
                name = "Privado",
                url = "https://privado.example.org",
                category = SourceCategory.SERIES.label,
                description = "",
                accentHex = "#06B6D4",
                isFavorite = false,
                useDesktopMode = false
            ).getOrThrow()
        }

        signInTestUser(BOB_EMAIL)
        val bobRepo = CineHubRepository(firestore, auth)
        val result = withTimeout(DEFAULT_TIMEOUT_MS) {
            bobRepo.getSourceById(aliceUid, sourceId)
        }
        assertTrue(result.isFailure)
        val fsEx = result.exceptionOrNull()?.unwrapFirestoreException()
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, fsEx?.code)
    }

    @Test
    fun observeSources_unauthenticated_failsWithPermissionDenied() = runBlocking {
        auth.signOut()
        val repository = CineHubRepository(firestore, auth)
        var caught: Throwable? = null
        try {
            withTimeout(FLOW_TIMEOUT_MS) {
                repository.observeSources("alice_uid").first()
            }
        } catch (t: Throwable) {
            caught = t
        }
        val fsEx = caught?.unwrapFirestoreException()
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, fsEx?.code)
    }

    @Test
    fun historyLifecycle_authenticatedOwner_succeedsAndEmits() = runBlocking {
        val uid = signInTestUser(ALICE_EMAIL)
        val repository = CineHubRepository(firestore, auth)

        val historyId = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.recordWatchHistory(
                userId = uid,
                title = "Interestelar",
                detailUrl = "https://cineweb.test/pelicula/interestelar",
                streamUrl = "https://cdn.cineweb.test/hls/interestelar.m3u8",
                posterUrl = "https://cineweb.test/posters/interestelar.jpg",
                sourceName = "CineWeb",
                mediaType = MediaType.MOVIE.wireValue,
                episodeLabel = "",
                positionMs = 15_000L,
                durationMs = 600_000L
            ).getOrThrow()
        }
        assertTrue(historyId.isNotBlank())

        val emitted = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeHistory(uid).first { list -> list.any { it.id == historyId } }
        }
        assertEquals("Interestelar", emitted.first { it.id == historyId }.title)

        val progressRes = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.updateWatchProgress(uid, historyId, 95_000L, 600_000L)
        }
        assertTrue(progressRes.isSuccess)

        val updated = withTimeout(FLOW_TIMEOUT_MS) {
            repository.observeHistory(uid).first { list ->
                list.any { it.id == historyId && it.positionMs == 95_000L }
            }
        }
        assertEquals(95_000L, updated.first { it.id == historyId }.positionMs)

        val deleteRes = withTimeout(DEFAULT_TIMEOUT_MS) {
            repository.deleteWatchHistoryItem(uid, historyId)
        }
        assertTrue(deleteRes.isSuccess)
    }

    @Test
    fun localNonGoogleHistory_persistsUpdatesAndClearsWithoutFirebaseAuth() = runBlocking {
        auth.signOut()
        val localUid = "local_invitado_test"
        val localStore = LocalUserLibraryStore(null)
        val repository = CineHubRepository(
            db = firestore,
            auth = auth,
            localStore = localStore,
            sessionUserId = localUid
        )

        val id1 = repository.recordWatchHistory(
            userId = localUid,
            title = "Blade Runner",
            detailUrl = "https://cineweb.test/pelicula/blade-runner",
            streamUrl = "https://cdn.cineweb.test/br.m3u8",
            posterUrl = "",
            sourceName = "CineWeb",
            mediaType = MediaType.MOVIE.wireValue,
            positionMs = 30_000L,
            durationMs = 180_000L
        ).getOrThrow()

        val listAfterAdd = repository.observeHistory(localUid).first()
        assertEquals(1, listAfterAdd.size)
        assertEquals("Blade Runner", listAfterAdd.first().title)

        repository.updateWatchProgress(localUid, id1, 75_000L, 180_000L).getOrThrow()
        val listAfterProgress = repository.observeHistory(localUid).first()
        assertEquals(75_000L, listAfterProgress.first().positionMs)

        repository.clearWatchHistory(localUid).getOrThrow()
        val listAfterClear = repository.observeHistory(localUid).first()
        assertTrue(listAfterClear.isEmpty())
    }

    private companion object {
        const val ALICE_EMAIL = "alice@cinehub.test"
        const val BOB_EMAIL = "bob@cinehub.test"
        const val DEFAULT_TIMEOUT_MS = 5000L
        const val FLOW_TIMEOUT_MS = 3000L
    }
}
