package com.retro99.server.storyteller

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.server.api.ServerNetworkClient
import com.retro99.server.storyteller.model.StorytellerAudioTrackApiModel
import com.retro99.server.storyteller.model.StorytellerAudiobookManifestApiModel
import com.retro99.server.storyteller.model.StorytellerLocationsApiModel
import com.retro99.server.storyteller.model.StorytellerLocatorApiModel
import com.retro99.server.storyteller.model.StorytellerPositionApiModel
import com.retro99.server.storyteller.model.toStorytellerApiModel
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressLocator
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import com.retro99.sync.domain.ProgressSnapshot
import io.ktor.http.HeadersBuilder
import io.ktor.util.reflect.TypeInfo
import kotlinx.coroutines.test.runTest
import retro99.network.api.QueryParamsScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StorytellerProgressTransportTest {
    @Test
    fun fetchMapsTheV2PositionEndpointToRemoteProgress() = runTest {
        val apiModel = StorytellerPositionApiModel(timestamp = 42L)
        val client = RecordingNetworkClient(
            getResult = Ok(apiModel),
        )
        val transport = StorytellerProgressTransport(client)

        val result = transport.fetchProgress(setOf("book-1"))

        assertEquals(listOf("GET:/api/v2/books/book-1/positions"), client.calls)
        assertEquals(42L, result.getValue("book-1").snapshot.timestamp)
        assertEquals("book-1", result.getValue("book-1").remoteBookId)
        assertEquals("book-1", result.getValue("book-1").entityId)
    }

    @Test
    fun pushMapsProgressAndAcceptsSuccessfulWrites() = runTest {
        val mutation = mutation()
        val client = RecordingNetworkClient(postResult = Ok(Unit))
        val transport = StorytellerProgressTransport(client)

        val result = transport.pushProgress(listOf(mutation))

        assertEquals(
            listOf("POST:/api/v2/books/book-1/positions"),
            client.calls,
        )
        assertEquals(
            mutation.snapshot.toStorytellerServerPosition(
                bookUuid = mutation.entityId,
                serverId = client.serverId,
                libraryBookId = mutation.libraryBookId,
            ).toStorytellerApiModel(),
            client.postBody,
        )
        assertIs<com.retro99.sync.domain.ProgressPushResult.Accepted>(result.single())
    }

    @Test
    fun failedWritesRemainRejectedWithoutInventingARevision() = runTest {
        val client = RecordingNetworkClient(
            postResult = Err(AppError.NetworkError(IllegalStateException("offline"))),
        )
        val transport = StorytellerProgressTransport(client)

        val result = transport.pushProgress(listOf(mutation()))
        val rejected = assertIs<com.retro99.sync.domain.ProgressPushResult.Rejected>(result.single())

        assertTrue(rejected.reason.contains("offline"))
        assertNull(rejected.retryAfterMillis)
    }

    @Test
    fun `a 409 followed by a successful fetch is a conflict carrying the server position`() =
        runTest {
            // Given
            val serverPosition = StorytellerPositionApiModel(timestamp = 500L)
            val client = RecordingNetworkClient(
                getResult = Ok(serverPosition),
                postResult = Err(AppError.ApiError(code = 409, message = "Timestamp older")),
            )
            val transport = StorytellerProgressTransport(client)

            // When
            val result = transport.pushProgress(listOf(mutation()))

            // Then
            val conflict = assertIs<ProgressPushResult.Conflict>(result.single())
            assertEquals("mutation-1", conflict.mutationId)
            assertEquals(500L, conflict.remote.snapshot.timestamp)
            assertEquals("book-1", conflict.remote.remoteBookId)
            assertEquals(
                listOf("POST:/api/v2/books/book-1/positions", "GET:/api/v2/books/book-1/positions"),
                client.calls,
            )
        }

    @Test
    fun `a 409 followed by a failed fetch is rejected with a long retry delay`() = runTest {
        // Given
        val client = RecordingNetworkClient(
            getResult = Err(AppError.NetworkError(IllegalStateException("offline"))),
            postResult = Err(AppError.ApiError(code = 409)),
        )
        val transport = StorytellerProgressTransport(client)

        // When
        val result = transport.pushProgress(listOf(mutation()))

        // Then
        val rejected = assertIs<ProgressPushResult.Rejected>(result.single())
        assertEquals(
            StorytellerProgressTransport.CONFLICT_RETRY_AFTER_MILLIS,
            rejected.retryAfterMillis,
        )
        assertTrue(rejected.retryAfterMillis!! >= 15 * 60 * 1000L)
    }

    @Test
    fun `a server error stays rejected on the short backoff`() = runTest {
        // Given
        val client = RecordingNetworkClient(postResult = Err(AppError.ApiError(code = 500)))
        val transport = StorytellerProgressTransport(client)

        // When
        val result = transport.pushProgress(listOf(mutation()))

        // Then
        val rejected = assertIs<ProgressPushResult.Rejected>(result.single())
        assertNull(rejected.retryAfterMillis)
        assertEquals(listOf("POST:/api/v2/books/book-1/positions"), client.calls)
    }

    @Test
    fun `a book Storyteller holds no position for yet has no remote progress and not a failure`() = runTest {
        // Given: Storyteller answers 404 "No position found" until a first position is written
        val client = RecordingNetworkClient(
            getResult = Err(AppError.ApiError(code = 404, message = "Resource not found: No position found")),
        )
        val transport = StorytellerProgressTransport(client)

        // When
        val result = transport.fetchProgress(setOf("book-1"))

        // Then
        assertTrue(result.isEmpty())
    }

    @Test
    fun `an audiobook place is sent with Storyteller's track href and Parrot's own track and offset`() = runTest {
        // Given
        val client = RecordingNetworkClient(getResults = mapOf(MANIFEST_PATH to Ok(pocahontasManifest())))
        val transport = StorytellerProgressTransport(client)

        // When
        val result = transport.pushProgress(listOf(audiobookMutation()))

        // Then
        assertIs<ProgressPushResult.Accepted>(result.single())
        assertEquals(listOf("GET:$MANIFEST_PATH", "POST:/api/v2/books/book-1/positions"), client.calls)
        val locator = (client.postBody as StorytellerPositionApiModel).locator!!
        assertEquals("storyofpocahontas_03_warner.mp3", locator.href)
        assertEquals("audio/mpeg", locator.type)
        val locations = locator.locations!!
        assertEquals(listOf("t=40.5"), locations.fragments)
        assertEquals(2, locations.chapterIndex)
        assertEquals(40_500L, locations.audioTimestampMs)
        assertEquals(6, locations.totalChapters)
        assertEquals(0.4, locations.totalProgression)
        assertEquals(2_000_000L, locations.bookTimeMs)
    }

    @Test
    fun `an ebook or readaloud place with a href is sent as before without reading the audio manifest`() = runTest {
        // Given: a readaloud place carries the text href and an audio offset
        val readaloud = mutation().let { it.copy(snapshot = it.snapshot.copy(audioTimestampMs = 12_000L)) }
        val client = RecordingNetworkClient()
        val transport = StorytellerProgressTransport(client)

        // When
        transport.pushProgress(listOf(readaloud))

        // Then
        assertEquals(listOf("POST:/api/v2/books/book-1/positions"), client.calls)
        val locator = (client.postBody as StorytellerPositionApiModel).locator!!
        assertEquals("chapter.xhtml", locator.href)
        assertNull(locator.locations!!.fragments)
        assertEquals(
            readaloud.snapshot.toStorytellerServerPosition("book-1", client.serverId, "library-book-1")
                .toStorytellerApiModel(),
            client.postBody,
        )
    }

    @Test
    fun `an audiobook place Parrot wrote reads back as the same track and offset`() = runTest {
        // Given
        val client = RecordingNetworkClient(getResults = mapOf(MANIFEST_PATH to Ok(pocahontasManifest())))
        val transport = StorytellerProgressTransport(client)
        transport.pushProgress(listOf(audiobookMutation()))
        val written = client.postBody as StorytellerPositionApiModel
        client.calls.clear()
        client.getResults = mapOf(POSITIONS_PATH to Ok(written))

        // When
        val snapshot = transport.fetchProgress(setOf("book-1")).getValue("book-1").snapshot

        // Then: the shape the player writes, so it is the same place, not a new one
        assertEquals(2, snapshot.chapterIndex)
        assertEquals(40_500L, snapshot.audioTimestampMs)
        assertEquals(2_000_000L, snapshot.bookTimeMs)
        assertNull(snapshot.locator?.href)
        assertEquals(audiobookMutation().snapshot.totalProgression, snapshot.totalProgression)
        assertEquals(listOf("GET:$POSITIONS_PATH"), client.calls)
    }

    @Test
    fun `an audiobook place in Storyteller's own app shape resumes the same track and offset`() = runTest {
        // Given: what Storyteller's web app writes (BookService.getAudiobookLocator)
        val storytellerApp = StorytellerPositionApiModel(
            timestamp = 1_000L,
            locator = StorytellerLocatorApiModel(
                href = "storyofpocahontas_03_warner.mp3",
                type = "audio/mpeg",
                locations = StorytellerLocationsApiModel(
                    fragments = listOf("t=40.5"),
                    progression = 0.04,
                    totalProgression = 0.4,
                ),
            ),
        )
        val client = RecordingNetworkClient(
            getResults = mapOf(POSITIONS_PATH to Ok(storytellerApp), MANIFEST_PATH to Ok(pocahontasManifest())),
        )
        val transport = StorytellerProgressTransport(client)

        // When
        val snapshot = transport.fetchProgress(setOf("book-1")).getValue("book-1").snapshot

        // Then
        assertEquals(2, snapshot.chapterIndex)
        assertEquals(40_500L, snapshot.audioTimestampMs)
        assertNull(snapshot.locator?.href)
        assertEquals(0.4, snapshot.totalProgression)
    }

    private fun pocahontasManifest() = StorytellerAudiobookManifestApiModel(
        readingOrder = (1..6).map { track ->
            StorytellerAudioTrackApiModel(href = "storyofpocahontas_0${track}_warner.mp3", type = "audio/mpeg")
        },
    )

    /** What the audiobook player saves: track index and offset, no href (AudiobookPositions.kt). */
    private fun audiobookMutation() = ProgressMutation(
        mutationId = "mutation-audio",
        entityId = "book-1",
        remoteBookId = "book-1",
        libraryBookId = null,
        kind = ProgressKind.EBOOK,
        snapshot = ProgressSnapshot(
            timestamp = 100L,
            createdAt = null,
            updatedAt = null,
            locator = ProgressLocator(href = null, type = null, title = null, target = null, cssSelector = null),
            audioTimestampMs = 40_500L,
            chapterIndex = 2,
            progression = 0.4,
            totalChapters = 6,
            totalDurationMs = 5_000_000L,
            totalProgression = 0.4,
            bookTimeMs = 2_000_000L,
            position = null,
        ),
        baseVersion = null,
        observedAt = "2026-10-16T10:00:00Z",
    )

    private companion object {
        const val POSITIONS_PATH = "/api/v2/books/book-1/positions"
        const val MANIFEST_PATH = "/api/v2/books/book-1/listen/manifest.json"
    }

    private fun mutation() = ProgressMutation(
        mutationId = "mutation-1",
        entityId = "book-1",
        remoteBookId = "book-1",
        libraryBookId = "library-book-1",
        kind = ProgressKind.EBOOK,
        snapshot = ProgressSnapshot(
            timestamp = 100L,
            createdAt = "2026-09-22T10:00:00Z",
            updatedAt = "2026-09-22T10:01:00Z",
            locator = ProgressLocator(
                href = "chapter.xhtml",
                type = "application/xhtml+xml",
                title = "Chapter 1",
                target = 7,
                cssSelector = null,
            ),
            audioTimestampMs = null,
            chapterIndex = 1,
            progression = 0.25,
            totalChapters = 4,
            totalDurationMs = null,
            totalProgression = 0.25,
            position = 7,
        ),
        baseVersion = null,
        observedAt = "2026-09-22T10:01:00Z",
    )
}

internal class RecordingNetworkClient(
    override val serverId: String = "storyteller-1",
    override val baseUrl: String = "https://storyteller.example",
    var getResult: AppResult<Any?> = Ok(null),
    var postResult: AppResult<Any?> = Ok(Unit),
    /** Answers by path, before [getResult]. */
    var getResults: Map<String, AppResult<Any?>> = emptyMap(),
) : ServerNetworkClient {
    val calls = mutableListOf<String>()
    var postBody: Any? = null

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T> getWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> {
        calls += "GET:$path"
        return (getResults[path] ?: getResult) as AppResult<T>
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T> postWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        body: Any?,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> {
        calls += "POST:$path"
        postBody = body
        return postResult as AppResult<T>
    }

    override suspend fun <T> patchWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        body: Any?,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = error("PATCH is not used by Storyteller progress tests")

    override suspend fun <T> deleteWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        body: Any?,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = error("DELETE is not used by Storyteller progress tests")

    override suspend fun <T> postFormWithTypeInfo(
        path: String,
        typeInfo: TypeInfo,
        formData: Map<String, String>,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<T> = error("POST form is not used by Storyteller progress tests")

    override suspend fun downloadFile(
        path: String,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
    ): AppResult<ByteArray> = error("Downloads are not used by Storyteller progress tests")

    override suspend fun downloadFileToPath(
        path: String,
        destinationPath: String,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
        tap: retro99.network.api.DownloadTap?,
    ): AppResult<String> = error("Downloads are not used by Storyteller progress tests")

    override suspend fun downloadFileToPathWithProgress(
        path: String,
        destinationPath: String,
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit,
        queryBuilder: QueryParamsScope.() -> Unit,
        headers: HeadersBuilder.() -> Unit,
        tap: retro99.network.api.DownloadTap?,
    ): AppResult<String> = error("Downloads are not used by Storyteller progress tests")

    override fun close() = Unit
}
