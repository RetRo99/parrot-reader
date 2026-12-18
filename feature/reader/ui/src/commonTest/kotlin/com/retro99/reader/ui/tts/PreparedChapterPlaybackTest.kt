package com.retro99.reader.ui.tts

import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.epub.implementation.zip.RandomAccessSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okio.Buffer
import okio.Path.Companion.toPath
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** The web's side of a chapter another device prepared: verify it in memory, match its sentences. */
class PreparedChapterPlaybackTest {
    private val id = PreparedChapterId("book-1", "local", "chapter-1.xhtml")
    private val keyer = TtsAudioCacheStore("/unused".toPath())
    private val texts = listOf("One sentence.", "Another sentence.", "A third.")

    private fun manifest(
        voiceId: String? = "kokoro:0",
        modelVersion: String? = "m-4",
        rate: Float = 1f,
        pitch: Float = 1f,
        sentences: List<String> = texts.take(2),
        bookId: String = id.bookId,
        keyRate: Float = TtsSpeechRate.synthesisRate(voiceId, rate),
    ) = PreparedChapterManifest(
        bookId = bookId, serverId = id.serverId, chapterHref = id.chapterHref,
        voiceId = voiceId, modelVersion = modelVersion, rate = rate, pitch = pitch, createdTimeMs = 1,
        sentences = sentences.mapIndexed { index, text ->
            PreparedSentenceEntry(
                keyer.key(voiceId.orEmpty(), modelVersion, keyRate, pitch, text),
                durationMs = 1_000L + index, bytes = 3,
            )
        },
        complete = true, totalBytes = 3L * sentences.size,
    )

    private fun zip(manifest: PreparedChapterManifest, extra: List<Pair<String, ByteArray>> = emptyList(), size: Int = 3): ByteArray {
        val manifestBytes = Json.encodeToString(manifest).encodeToByteArray()
        val entries = listOf<Pair<String, () -> ByteArray>>("manifest.json" to { manifestBytes }) +
            manifest.sentences.mapIndexed { index, entry -> "${entry.key}.m4a" to { ByteArray(size) { index.toByte() } } } +
            extra.map { (name, bytes) -> name to { bytes } }
        return Buffer().apply { writeStoredZip(entries) }.readByteArray()
    }

    private class Bytes(private val bytes: ByteArray) : RandomAccessSource {
        override val size: Long get() = bytes.size.toLong()
        override suspend fun readFully(position: Long, length: Int) = bytes.copyOfRange(position.toInt(), position.toInt() + length)
        override fun close() = Unit
    }

    @Test fun `a packed chapter is read in memory with every audio file`() = runTest {
        val made = manifest()
        val read = assertIs<PreparedChapterRead.Verified>(TtsPreparedChapterArchive().read(Bytes(zip(made)), id))
        assertEquals(made.sentences.map { it.key }, read.manifest.sentences.map { it.key })
        assertEquals(made.sentences.map { "${it.key}.m4a" }.toSet(), read.audio.keys)
        assertContentEquals(ByteArray(3) { 1 }, read.audio.getValue("${made.sentences[1].key}.m4a"))
    }

    @Test fun `an archive for another book is refused`() = runTest {
        val read = TtsPreparedChapterArchive().read(Bytes(zip(manifest(bookId = "book-2"))), id)
        assertEquals(PreparedChapterRead.Refused(PreparedArchiveRejection.IDENTITY_MISMATCH), read)
    }

    @Test fun `a file the manifest does not list is refused`() = runTest {
        val stray = "a".repeat(64) + ".m4a" to ByteArray(3)
        val read = TtsPreparedChapterArchive().read(Bytes(zip(manifest(), listOf(stray))), id)
        assertEquals(PreparedChapterRead.Refused(PreparedArchiveRejection.UNLISTED_ENTRY), read)
    }

    @Test fun `a file of the wrong size is refused`() = runTest {
        val read = TtsPreparedChapterArchive().read(Bytes(zip(manifest(), size = 4)), id)
        assertEquals(PreparedChapterRead.Refused(PreparedArchiveRejection.SIZE_MISMATCH), read)
    }

    @Test fun `an archive over the bound is refused before it is read`() = runTest {
        val read = TtsPreparedChapterArchive(maxBytes = 10).read(Bytes(zip(manifest())), id)
        assertEquals(PreparedChapterRead.Refused(PreparedArchiveRejection.TOO_LARGE), read)
    }

    @Test fun `each sentence gets the entry made for its text and the rest get none`() {
        val made = manifest()
        assertEquals(listOf(made.sentences[0], made.sentences[1], null), preparedSentenceAudio(made, texts).entries)
    }

    @Test fun `the keys follow the manifest's own voice rate and pitch`() {
        val made = manifest(voiceId = "system", modelVersion = null, rate = 1.3f, pitch = 0.9f)
        assertEquals(listOf(made.sentences[0], made.sentences[1], null), preparedSentenceAudio(made, texts).entries)
        // The same texts keyed for other settings match nothing.
        val other = manifest(rate = 1.3f).let { it.copy(rate = 1f) }
        assertEquals(listOf(null, null, null), preparedSentenceAudio(other, texts).entries)
    }

    @Test fun `a text that differs by one character has no prepared audio`() {
        assertNull(preparedSentenceAudio(manifest(), listOf("One sentence")).entries[0])
    }

    @Test fun `only this chapter's available prepared archives are candidates`() {
        val archive = TtsPreparedChapterArchive()
        val prefix = archive.chapterPathPrefix(id.chapterHref)
        fun file(path: String, status: String = "available", size: Long = 10, type: String = PREPARED_AUDIO_MEDIA_TYPE) =
            CloudBookFileRecord(path, type, path, "f.zip", status, size, "h", "sha256", 1)
        val chosen = preparedCloudFiles(
            listOf(
                file(prefix + "b".repeat(64) + ".zip"),
                file(prefix + "a".repeat(64) + ".zip"),
                file(archive.chapterPathPrefix("chapter-2.xhtml") + "a".repeat(64) + ".zip"),
                file(prefix + "c".repeat(64) + ".zip", status = "deleted"),
                file(prefix + "d".repeat(64) + ".zip", size = 0),
                file(prefix + "e".repeat(64) + ".zip", type = "application/epub+zip"),
            ),
            id.chapterHref,
        )
        assertEquals(listOf(prefix + "a".repeat(64) + ".zip", prefix + "b".repeat(64) + ".zip"), chosen.map { it.relativePath })
    }

    @Test fun `a Supertonic chapter made above its cap plays as made at the capped rate`() {
        val made = manifest(voiceId = SUPERTONIC_VOICE_PREFIX + "0", modelVersion = null, rate = 2f)
        val match = preparedSentenceAudio(made, texts)
        assertEquals(listOf(made.sentences[0], made.sentences[1], null), match.entries)
        assertEquals(TtsSpeechRate.SUPERTONIC_MAX_SYNTHESIS, match.synthesisRate)
        assertEquals(2f / TtsSpeechRate.SUPERTONIC_MAX_SYNTHESIS, preparedPlaybackSpeed(match.synthesisRate, 2f))
    }

    @Test fun `a Supertonic chapter prepared above the cap before it existed plays as made at its own rate`() {
        val made = manifest(voiceId = SUPERTONIC_VOICE_PREFIX + "0", modelVersion = null, rate = 2f, keyRate = 2f)
        val match = preparedSentenceAudio(made, texts)
        assertEquals(listOf(made.sentences[0], made.sentences[1], null), match.entries)
        assertEquals(2f, match.synthesisRate)
        assertEquals(1f, preparedPlaybackSpeed(match.synthesisRate, 2f))
    }

    @Test fun `a sentence plays for its length less its known priming`() {
        val made = manifest().let { it.copy(sentences = listOf(it.sentences[0].copy(durationMs = 1_000L, primingUs = 85_333L))) }
        assertEquals(listOf(915L, null, null), preparedSentenceAudio(made, texts).durationsMs)
    }

    @Test fun `texts with the same hash code are told apart by the memo key`() {
        assertEquals(listOf("Aa").hashCode(), listOf("BB").hashCode())
        assertNotEquals(preparedMemoKey("h", listOf("Aa")), preparedMemoKey("h", listOf("BB")))
        assertEquals(preparedMemoKey("h", listOf("Aa")), preparedMemoKey("h", listOf("Aa")))
    }

    private fun row(state: String = "pending", attempts: Int = 0, error: String? = null, willRetry: Boolean = false) =
        BookFileTransfer("t-1", "parrot-cloud", "book-1", "download", PREPARED_AUDIO_MEDIA_TYPE, state, 0, 10, attempts, error, willRetry = willRetry)

    @Test fun `a finished download is reported as finished`() = runTest {
        val rows = MutableStateFlow(listOf(row()))
        var ended: BookFileTransfer? = null
        val waiting = launch { ended = awaitPreparedDownload(rows, "t-1", budgetMs = 20_000L) }
        advanceTimeBy(1_000L)
        rows.value = listOf(row(state = "completed"))
        waiting.join()
        assertEquals("completed", ended?.state)
    }

    @Test fun `a download that fails once and will retry is not waited for`() = runTest {
        val ended = awaitPreparedDownload(flowOf(listOf(row(attempts = 1, error = "offline", willRetry = true))), "t-1", 20_000L)
        assertEquals(1, ended?.attemptCount)
        assertEquals(0L, currentTime)
    }

    @Test fun `a slow download is waited for no longer than its budget`() = runTest {
        val ended = awaitPreparedDownload(MutableStateFlow(listOf(row(state = "running"))), "t-1", 20_000L)
        assertNull(ended)
        assertEquals(20_000L, currentTime)
    }
}
