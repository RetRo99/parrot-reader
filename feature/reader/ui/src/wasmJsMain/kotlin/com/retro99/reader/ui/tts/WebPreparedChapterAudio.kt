@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.CloudBookFileRecord
import com.retro99.books.domain.PREPARED_AUDIO_MEDIA_TYPE
import com.retro99.cloudaccount.domain.CloudProfileLinkRepository
import com.retro99.user.api.UserRegistry
import com.retro99.epub.implementation.zip.RandomAccessSource
import com.retro99.epub.implementation.zip.ZipFormatException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import kotlinx.coroutines.await
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

private fun jsSize(destination: String): Promise<JsAny?> = js("globalThis.parrotBooks.prepared.size(destination)")
private fun jsRead(destination: String, offset: Double, length: Int): Promise<JsAny?> =
    js("globalThis.parrotBooks.prepared.read(destination, offset, length)")
private fun jsTotal(): Promise<JsAny?> = js("globalThis.parrotBooks.prepared.total()")
private fun jsDeleteAll(): Promise<JsAny?> = js("globalThis.parrotBooks.prepared.deleteAll()")
private fun jsPrune(folder: String, keep: String): Promise<JsAny?> = js("globalThis.parrotBooks.prepared.prune(folder, JSON.parse(keep))")
private fun jsAudioUrl(memory: JsAny, address: Int, size: Int): String =
    js("globalThis.parrotBooks.prepared.audioUrl(new Uint8Array(memory.buffer, address, size).slice())")
private fun jsNumber(value: JsAny?): Double = js("Number(value)")
private fun jsLength(bytes: JsAny): Int = js("bytes.length")
private fun jsCopyToWasm(memory: JsAny, bytes: JsAny, size: Int, address: Int) { js("new Int8Array(memory.buffer, address, size).set(bytes)") }

/**
 * One chapter's prepared audio as the speech glue takes it: per sentence, the address of its
 * audio and its length (null: the browser speaks it), the speed the audio was made at and its voice.
 */
internal class WebPreparedChapter(val urls: List<String?>, val durationsMs: List<Long?>, val madeAtRate: Float, val voiceId: String?)

/**
 * Chapters a phone prepared and backed up to Parrot Cloud, for read aloud on the web. The
 * archive comes through the shared transfer engine (content hash checked), is kept whole in
 * the browser's cache beside the books (book-import.mjs), and is verified with the phones' own
 * archive checks every time it is opened. Nothing is ever prepared or uploaded here.
 */
@Single
class WebPreparedChapterAudio(
    @Provided private val transfers: BookFileTransferManager,
    @Provided private val users: UserRegistry,
    @Provided private val profileLinks: CloudProfileLinkRepository,
) {
    private val archive = TtsPreparedChapterArchive()
    // shortcut: a chapter's blob addresses live as long as the page; revoke them if long sessions show memory growth.
    // Null: the archive matched none of those texts, so it is not read again for them.
    private val opened = mutableMapOf<Any, WebPreparedChapter?>()
    private val refreshed = mutableSetOf<String>()

    /** Which account state a lookup is made under: the active profile and whether it has a cloud link (a lookup under another state must be asked again). */
    internal suspend fun accountState(): String {
        // As cloudPreparedAudioPossible: trouble reading the profile or its link counts as linked (the old path runs); cancellation is not trouble.
        val profile = try {
            users.getActiveProfileIdOrDefault()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return "?|linked"
        }
        val linked = cloudPreparedAudioPossible({ profile }, profileLinks::getForLocalProfile)
        return "$profile|${if (linked) "linked" else "unlinked"}"
    }

    /**
     * The lookup and the account state it was made under, read once: that same state decides whether the cloud is asked at all
     * and tags the result, so a profile switch meanwhile cannot mislabel it. No cloud link: nothing prepared, at once (no 7 s wait for a session).
     */
    internal suspend fun lookup(bookId: String, serverId: String, chapterHref: String, texts: List<String>): Pair<String, WebPreparedChapter?> {
        val state = accountState()
        return state to if (state.endsWith("|linked")) forChapter(bookId, serverId, chapterHref, texts) else null
    }

    /** [texts]: the chapter's sentences in order. Null when the cloud holds nothing that plays for them. */
    private suspend fun forChapter(bookId: String, serverId: String, chapterHref: String, texts: List<String>): WebPreparedChapter? {
        // The phones' rule (PreparedChapterDownloadQueue.cloudPossibleFor): only library books are backed up.
        if (serverId != LOCAL_SERVER_ID || bookId.isEmpty() || texts.isEmpty()) return null
        val id = PreparedChapterId(bookId, serverId, chapterHref)
        return try {
            val files = candidates(bookId, chapterHref)
            val folder = chapterFolder(bookId, chapterHref)
            // The cache keeps only archives the cloud still lists for this chapter; with none listed
            // (nothing synced yet) nothing is pruned.
            if (files.isNotEmpty()) jsPrune(folder, buildJsonArray { files.forEach { add(JsonPrimitive(folder + it.contentHash + ".zip")) } }.toString()).await<JsAny?>()
            for (file in files) {
                val memo = preparedMemoKey(file.contentHash, texts)
                if (memo in opened) {
                    opened[memo]?.let { return it }
                    continue
                }
                val read = verified(id, file, folder + file.contentHash + ".zip") ?: continue
                val match = preparedSentenceAudio(read.manifest, texts)
                if (match.entries.all { it == null }) {
                    LOG.i { "Prepared chapter matched no sentence (${texts.size} sentences, ${read.manifest.sentences.size} prepared)" }
                    remember(memo, null)
                    continue
                }
                return WebPreparedChapter(
                    urls = match.entries.map { entry -> entry?.let { audioUrl(read.audio.getValue("${it.key}.$PREPARED_AUDIO_EXTENSION")) } },
                    durationsMs = match.durationsMs,
                    madeAtRate = match.synthesisRate,
                    voiceId = read.manifest.voiceId,
                ).also { remember(memo, it) }
            }
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Read aloud goes on with the browser's voice.
            LOG.e(error) { "Prepared chapter audio unavailable" }
            null
        }
    }

    private fun remember(memo: Any, chapter: WebPreparedChapter?) {
        // shortcut: forget everything past a few dozen chapters; an LRU if rereading them shows up slow.
        if (opened.size >= MEMO_CHAPTERS) opened.clear()
        opened[memo] = chapter
    }

    internal suspend fun totalBytes(): Long = jsNumber(jsTotal().await<JsAny?>()).toLong()

    internal suspend fun deleteAll() {
        opened.clear()
        jsDeleteAll().await<JsAny?>()
    }

    private suspend fun candidates(bookId: String, chapterHref: String): List<CloudBookFileRecord> {
        val found = preparedCloudFiles(transfers.cloudFilesFor(bookId), chapterHref)
        // Rows another device added since the last sync: asked for once per book and page.
        if (found.isNotEmpty() || !refreshed.add(bookId) || !transfers.refreshCloudFilesFor(bookId)) return found
        return preparedCloudFiles(transfers.cloudFilesFor(bookId), chapterHref)
    }

    /** Where a chapter's archives are kept: by book and chapter, so they can be pruned and removed with the book. */
    private fun chapterFolder(bookId: String, chapterHref: String): String =
        "$FOLDER$bookId/" + archive.chapterPathPrefix(chapterHref).removePrefix("tts-prepared/")

    // The verified content's hash names the copy ([destination]), so a chapter prepared again is a new file.
    private suspend fun verified(id: PreparedChapterId, file: CloudBookFileRecord, destination: String): PreparedChapterRead.Verified? {
        var size = jsNumber(jsSize(destination).await<JsAny?>()).toLong()
        if (size < 0) {
            if (!download(id.bookId, file, destination)) return null
            size = jsNumber(jsSize(destination).await<JsAny?>()).toLong()
            if (size < 0) return null
        }
        return when (val read = archive.read(CachedArchive(destination, size), id)) {
            is PreparedChapterRead.Verified -> read
            is PreparedChapterRead.Refused -> null.also { LOG.w { "Prepared chapter archive refused: ${read.reason}" } }
        }
    }

    private suspend fun download(bookId: String, file: CloudBookFileRecord, destination: String): Boolean {
        val transferId = transfers.enqueueAuxiliaryDownload(
            serverId = PARROT_CLOUD_SERVER_ID,
            libraryBookId = bookId,
            mediaType = PREPARED_AUDIO_MEDIA_TYPE,
            relativePath = file.relativePath,
            destinationPath = destination,
        )
        val ended = awaitPreparedDownload(transfers.observeForBook(PARROT_CLOUD_SERVER_ID, bookId), transferId, DOWNLOAD_BUDGET_MS)
        if (ended?.state != COMPLETED) LOG.w { "Prepared chapter download not ready (${ended?.state ?: "slow"}): ${ended?.lastError}" }
        return ended?.state == COMPLETED
    }

    private fun audioUrl(bytes: ByteArray): String = withScopedMemoryAllocator { allocator ->
        val memory = allocator.allocate(bytes.size.coerceAtLeast(1))
        for (i in bytes.indices) (memory + i).storeByte(bytes[i])
        jsAudioUrl(wasmMemory, memory.address.toInt(), bytes.size)
    }

    /** The kept archive, read a slice at a time from the cache. */
    private class CachedArchive(private val destination: String, override val size: Long) : RandomAccessSource {
        override suspend fun readFully(position: Long, length: Int): ByteArray {
            val slice = jsRead(destination, position.toDouble(), length).await<JsAny?>()
            if (slice == null || jsLength(slice) != length) throw ZipFormatException("Read past the end of the file")
            if (length == 0) return ByteArray(0)
            return withScopedMemoryAllocator { allocator ->
                val memory = allocator.allocate(length)
                jsCopyToWasm(wasmMemory, slice, length, memory.address.toInt())
                ByteArray(length) { i -> (memory + i).loadByte() }
            }
        }

        override fun close() = Unit
    }

    private companion object {
        val LOG = Logger.withTag("WebPreparedChapterAudio")
        // WebBookFileTransferFileStore keeps a download for this folder as a plain file.
        const val FOLDER = "/tts-prepared/"
        const val COMPLETED = "completed"
        // Under the reader's 60 s wait: a slow download leaves the chapter to the browser's voice, and goes on for the next play.
        const val DOWNLOAD_BUDGET_MS = 20_000L
    }
}

private const val MEMO_CHAPTERS = 48
