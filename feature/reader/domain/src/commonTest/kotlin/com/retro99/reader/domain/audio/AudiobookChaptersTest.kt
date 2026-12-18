package com.retro99.reader.domain.audio

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.base.result.CompletableResult
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.fakes.FakeRepositoryProvider
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.audio.AudioChapter
import com.retro99.server.api.audio.ByteArraySource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class AudiobookChaptersTest {
    private val chapters = listOf(AudioChapter("One", 0, 100), AudioChapter("Two", 100, 300))

    private class Server(var answer: AppResult<ServerBook>) : ServerBooksRepository {
        override val serverId = "abs"
        override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flowOf(Ok(emptyList()))
        override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flowOf(answer)
        override suspend fun fetchBookFromServer(uuid: String): AppResult<ServerBook> = answer
        override suspend fun saveBook(book: ServerBook): CompletableResult = Ok(Unit)
        override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = Ok(emptyList())
    }

    private fun book(chapters: List<AudioChapter>) = ServerBook(
        uuid = "b", serverId = "abs", title = "T", description = null, coverUrl = null, authors = emptyList(),
        narrators = emptyList(), series = emptyList(), tags = emptyList(), hasEbook = false, hasAudiobook = true,
        hasReadaloud = false, audioChapters = chapters,
    )

    @Test
    fun `the server's chapters are asked for and kept for when it cannot be asked`() = runTest {
        val server = Server(Ok(book(chapters)))
        val useCase = GetAudiobookChaptersUseCase(FakeRepositoryProvider(books = listOf(server)), InMemoryPreferences())
        assertEquals(chapters, useCase.fromServer("abs", "b"))
        server.answer = Err(AppError.NotFoundError("offline"))
        assertEquals(chapters, useCase.fromServer("abs", "b"))
    }

    @Test
    fun `a server that lists none clears what was kept`() = runTest {
        val server = Server(Ok(book(chapters)))
        val useCase = GetAudiobookChaptersUseCase(FakeRepositoryProvider(books = listOf(server)), InMemoryPreferences())
        useCase.fromServer("abs", "b")
        server.answer = Ok(book(emptyList()))
        assertEquals(emptyList(), useCase.fromServer("abs", "b"))
        server.answer = Err(AppError.NotFoundError("offline"))
        assertEquals(emptyList(), useCase.fromServer("abs", "b"))
    }

    @Test
    fun `a server that is not signed in gives no chapters`() = runTest {
        assertEquals(emptyList(), GetAudiobookChaptersUseCase(FakeRepositoryProvider(), InMemoryPreferences()).fromServer("x", "b"))
    }

    @Test
    fun `the server's list wins and the files are not read`() {
        var read = false
        val chosen = chooseChapters(chapters, 300) { read = true; emptyList() }
        assertEquals(chapters, chosen)
        assertEquals(false, read)
    }

    @Test
    fun `without the server's list the files' chapters are used and fewer than two are none`() {
        assertEquals(chapters, chooseChapters(emptyList(), 300) { chapters })
        assertEquals(emptyList(), chooseChapters(emptyList(), 300) { listOf(AudioChapter("Only", 0, 300)) })
        assertEquals(emptyList(), chooseChapters(listOf(AudioChapter("Only", 0, 300)), 300) { emptyList() })
    }

    /** An ID3v2.3 tag with one CHAP frame per chapter (start ms to title), ends at the next start. */
    private fun id3(vararg chapters: Pair<Long, String>, end: Long): ByteArray {
        fun u32(v: Long) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
        val frames = chapters.mapIndexed { i, (start, title) ->
            val tit2 = "TIT2".encodeToByteArray() + u32(1L + title.length) + byteArrayOf(0, 0) + byteArrayOf(0) + title.encodeToByteArray()
            val body = "c$i".encodeToByteArray() + 0 + u32(start) + u32(chapters.getOrNull(i + 1)?.first ?: end) + u32(0) + u32(0) + tit2
            "CHAP".encodeToByteArray() + u32(body.size.toLong()) + byteArrayOf(0, 0) + body
        }.fold(ByteArray(0)) { a, b -> a + b }
        val size = frames.size
        val syncsafe = byteArrayOf(((size shr 21) and 0x7F).toByte(), ((size shr 14) and 0x7F).toByte(), ((size shr 7) and 0x7F).toByte(), (size and 0x7F).toByte())
        return "ID3".encodeToByteArray() + byteArrayOf(3, 0, 0) + syncsafe + frames + ByteArray(50) { 0x55 }
    }

    @Test
    fun `embedded chapters of several files are placed and an unreadable file has none`() {
        val files = mapOf(
            "a" to id3(0L to "A1", 40L to "A2", end = 100),
            "b" to ByteArray(20),
            "c" to id3(0L to "C1", end = 100),
        )
        val result = embeddedChapters(listOf("a", "b", "c", "gone"), listOf("t1", "t2", "t3", "t4"), listOf(100, 50, 100, 10)) { path ->
            files[path]?.let(::ByteArraySource)
        }
        assertEquals(listOf("A1", "A2", "t2", "C1", "t4"), result.map { it.title })
        assertEquals(listOf(0L, 40L, 100L, 150L, 250L), result.map { it.startMs })
        assertEquals(listOf(40L, 100L, 150L, 250L, 260L), result.map { it.endMs })
    }
}
