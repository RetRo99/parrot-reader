package com.retro99.server.audiobookshelf

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.get
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.server.audiobookshelf.model.AudiobookshelfMeApiModel
import com.retro99.server.audiobookshelf.model.AudiobookshelfMediaProgressApiModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudiobookshelfReaderRepositoryTest {
    private val first = AudiobookshelfMediaProgressApiModel(
        libraryItemId = "book-1", duration = 6415.1, progress = 0.34, currentTime = 2209.9,
        ebookLocation = "epubcfi(/6/6!/4)", ebookProgress = 0.18, lastUpdate = 42L,
    )

    @Test
    fun `the positions of many books are one request and match the per-book request`() = runTest {
        val perBook = AudiobookshelfReaderRepository(RecordingNetworkClient(getResult = Ok(first)), NoLocalSource)
            .getRemotePosition("book-1").get()

        val client = RecordingNetworkClient(
            getResult = Ok(
                AudiobookshelfMeApiModel(
                    mediaProgress = listOf(
                        first,
                        AudiobookshelfMediaProgressApiModel(libraryItemId = "podcast", episodeId = "ep-1", currentTime = 3.0),
                    ),
                ),
            ),
        )
        val result = AudiobookshelfReaderRepository(client, NoLocalSource)
            .getRemotePositions(listOf("book-1", "book-2", "podcast"))

        assertEquals(listOf("GET:/api/me"), client.calls)
        assertEquals(perBook, result["book-1"])
        // No progress yet, and an episode is not the book's: known, and none.
        assertEquals(setOf("book-1", "book-2", "podcast"), result.keys)
        assertNull(result["book-2"])
        assertNull(result["podcast"])
    }

    @Test
    fun `a failed request leaves every book unknown so the last known place stays`() = runTest {
        val client = RecordingNetworkClient(getResult = Err(AppError.ApiError(500, "Server error")))
        assertEquals(emptyMap(), AudiobookshelfReaderRepository(client, NoLocalSource).getRemotePositions(listOf("a", "b")))
        assertEquals(listOf("GET:/api/me"), client.calls)
    }
}

private object NoLocalSource : ServerPositionLocalSource {
    override suspend fun getPosition(bookUuid: String): AppResult<ServerPosition?> = error("unused")
    override suspend fun savePosition(position: ServerPosition): CompletableResult = error("unused")
    override suspend fun savePositionWithSync(position: ServerPosition, remoteAccountId: String): CompletableResult = error("unused")
    override suspend fun getAllPositions(): AppResult<List<ServerPosition>> = error("unused")
    override suspend fun deletePosition(bookUuid: String): CompletableResult = error("unused")
    override fun observePosition(bookUuid: String): Flow<ServerPosition?> = error("unused")
    override fun observeAllPositions(): Flow<List<ServerPosition>> = error("unused")
}
