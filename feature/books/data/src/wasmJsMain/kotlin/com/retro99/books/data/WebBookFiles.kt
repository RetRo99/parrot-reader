@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class)

package com.retro99.books.data

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.map
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.books.data.source.LibraryLocalSource
import com.retro99.books.data.transfer.BookFileTransferFileStore
import com.retro99.books.domain.BookFileOrigin
import com.retro99.books.domain.DownloadedBookPreparer
import com.retro99.books.domain.FileImportManager
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.ImportedBookFile
import com.retro99.books.domain.StagedBookFile
import com.retro99.books.domain.StagedBookProtected
import com.retro99.epub.api.EpubFileChecker
import com.retro99.epub.api.isNarratedEpub
import com.retro99.mobi.api.MobiFile
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.WebFile
import io.github.vinceglb.filekit.name
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.await
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.js.Promise
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

// Spike: on the phones these three are registered only in the platform folders, so nothing at
// compile time says the browser needs them too.
//
// A book "file" on web is the address of its Readium manifest. The real import code runs
// unchanged on top of this store: "moving a file into the library" records which manifest a
// library path stands for, in `globalThis.parrotReader.files`, where the reader bridge looks it up.
// book-import.mjs keeps that link across reloads and deletes a book's cache with its last path.

private fun jsRemember(path: String, manifest: String): Promise<JsAny?> = js("globalThis.parrotBooks.remember(path, manifest)")
private fun jsManifest(path: String): String? = js("globalThis.parrotBooks.manifestOf(path)")
private fun jsForget(path: String): Promise<JsAny?> = js("globalThis.parrotBooks.forget(path)")
private fun jsBookInfo(manifestUrl: String): Promise<JsAny?> = js(
    """globalThis.parrotBooks.fetch(manifestUrl).then((r) => r.ok ? r.json() : Promise.reject(new Error("Book manifest not found (" + r.status + ")"))).then((m) => {
        const cover = (m.resources || []).find((r) => r.rel === "cover" || (Array.isArray(r.rel) && r.rel.includes("cover")));
        const author = m.metadata && m.metadata.author;
        return {
            title: (m.metadata && m.metadata.title) || "Untitled",
            author: typeof author === "string" ? author : (author && author.name) || null,
            // What AndroidEpubMetadataExtractor takes from Readium's metadata (book-import.mjs puts them in the manifest).
            description: (m.metadata && m.metadata.description) || null,
            published: (m.metadata && m.metadata.published) || null,
            identifier: (m.metadata && m.metadata.identifier) || null,
            cover: cover ? new URL(cover.href, manifestUrl).toString() : null,
            // A PDF that needs a password (book-import.mjs asks pdf.js); Android refuses it with Pdfium.
            locked: !!m.protected,
            pdf: (m.readingOrder || []).some((l) => l.type === "application/pdf"),
            // For the narration rule (lib/epub isNarratedEpub), decided in Kotlin.
            duration: (m.metadata && m.metadata.duration) || 0,
            types: (m.resources || []).map((r) => r.type || "").join("\n"),
            hrefs: (m.resources || []).map((r) => r.href || "").join("\n"),
        };
    })""",
)
private fun jsDuration(info: JsAny): Double = js("info.duration")
private fun jsResourceTypes(info: JsAny): String = js("info.types")
private fun jsResourceHrefs(info: JsAny): String = js("info.hrefs")
private fun jsNarrated(info: JsAny): Boolean =
    isNarratedEpub(jsDuration(info), jsResourceTypes(info).split("\n"), jsResourceHrefs(info).split("\n"))
private fun jsLocked(info: JsAny): Boolean = js("info.locked")
private fun jsIsPdf(info: JsAny): Boolean = js("info.pdf")
private fun jsTitle(info: JsAny): String = js("info.title")
private fun jsAuthor(info: JsAny): String? = js("info.author")
private fun jsCover(info: JsAny): String? = js("info.cover")
private fun jsDescription(info: JsAny): String? = js("info.description")
private fun jsPublished(info: JsAny): String? = js("info.published")
private fun jsIdentifier(info: JsAny): String? = js("info.identifier")

private fun jsKeepStaged(path: String, destination: String): Promise<JsAny?> = js("globalThis.parrotBooks.keepStaged(path, destination)")
private fun jsForgetPrepared(folder: String): Promise<JsAny?> = js("globalThis.parrotBooks.prepared.prune(folder, [])")

// Where the web keeps prepared chapter audio from Parrot Cloud; reader-ui WebPreparedChapterAudio names the same folder.
private const val PREPARED_AUDIO_FOLDER = "/tts-prepared/"
private const val LIBRARY_FOLDER = "/library/"

private fun jsExists(path: String): Boolean = js("globalThis.parrotBooks.exists(path)")
private fun jsUnstage(path: String) { js("globalThis.parrotBooks.unstage(path)") }
private fun jsFinishStaged(path: String): Promise<JsAny?> = js("globalThis.parrotBooks.finishStaged(path)")
private fun jsHashOf(path: String): String? = js("globalThis.parrotBooks.hashOf(path)")
private fun jsStage(memory: JsAny, path: String, offset: Double, address: Int, size: Int) {
    js("globalThis.parrotBooks.stage(path, offset, new Int8Array(memory.buffer, address, size).slice())")
}

/** A download being written: its SHA-256 so far, and the answer once it has been asked for. */
private class StagedDownload(val digest: Sha256Digest = Sha256Digest(), var size: Long = 0, var hash: String? = null)
private val stagedDownloads = mutableMapOf<String, StagedDownload>()

/**
 * A finished download is imported the way a picked file is (book-import.mjs unpacks it); after
 * that [path] stands for the book. The importer names the book by the browser's own SHA-256 of
 * the file, which must be the hash the engine checked.
 */
private suspend fun finishStagedDownload(path: String) {
    val staged = stagedDownloads[path] ?: return
    jsFinishStaged(path).await<JsAny?>()
    val imported = jsHashOf(path)
    if (staged.hash != null && imported != staged.hash) {
        jsForget(path).await<JsAny?>()
        error("Downloaded book was stored as $imported, expected ${staged.hash}")
    }
    stagedDownloads.remove(path)
}

private fun jsKeepCover(memory: JsAny, path: String, address: Int, size: Int): Promise<JsString?> =
    js("globalThis.parrotBooks.keepCover(path, new Int8Array(memory.buffer, address, size).slice())")

private fun jsReadStagedBook(path: String, name: String): Promise<JsAny> = js("globalThis.parrotBooks.readStaged(path, name)")
private fun jsImportAs(path: String, file: JsAny): Promise<JsAny?> = js("globalThis.parrotBooks.importAs(path, file)")
private fun jsFileOf(memory: JsAny, address: Int, size: Int, name: String): JsAny =
    js("new File([new Int8Array(memory.buffer, address, size).slice()], name)")
private var pickedFiles = 0

private fun jsHead(file: JsAny, size: Int): Promise<JsString> =
    js("file.slice(0, size).arrayBuffer().then((bytes) => Array.from(new Uint8Array(bytes)).join(','))")
private fun jsSha256Of(file: JsAny): Promise<JsString> = js("globalThis.parrotBooks.sha256Of(file)")
private fun jsSameFile(a: JsAny, b: JsAny): Boolean = js("a === b")
private fun jsAbortController(): JsAny = js("new AbortController()")
private fun jsAbort(controller: JsAny) { js("controller.abort()") }
private fun jsConvertMobi(file: JsAny, controller: JsAny): Promise<JsAny> = js("globalThis.parrotBooks.convertMobi(file, controller)")
private fun jsConvertedEpub(reply: JsAny): JsAny? = js("reply.epub || null")
private fun jsConvertFailure(reply: JsAny): String? = js("reply.failure || null")

/** The file to import: [file] itself, or for a Kindle file its EPUB, made in the worker. Throws what the reader is to be told. */
private suspend fun epubOf(file: JsAny, fileName: String): JsAny {
    val head = jsHead(file, MobiFile.HEADER_BYTES).await<JsString>().toString()
        .split(',').filter { it.isNotEmpty() }.map { it.toInt().toByte() }.toByteArray()
    val controller = jsAbortController()
    return epubFor(
        head = head,
        fileName = fileName,
        file = file,
        convert = {
            val reply = jsConvertMobi(file, controller).await<JsAny>()
            KindleReply(jsConvertedEpub(reply), jsConvertFailure(reply))
        },
        abort = { jsAbort(controller) },
    )
}

/**
 * Web implementation of [FileImportManager]. book-import.mjs unpacks the picked file in the page
 * and lets a staging path stand for it, as for a download; that path is handed to
 * [StagedBookImporter]. It ends in ".epub", as Android's staged copy does: the shared importer
 * asks the EPUB checker (protected books) only for such a path.
 */
@Single(binds = [FileImportManager::class, DownloadedBookPreparer::class])
class WebFileImportManager(
    @Provided private val metadataExtractor: EpubMetadataExtractor,
    @Provided private val libraryLocalSource: LibraryLocalSource,
    @Provided private val epubFileChecker: EpubFileChecker,
) : FileImportManager, DownloadedBookPreparer {

    private val stagedBookImporter = StagedBookImporter(metadataExtractor, libraryLocalSource, epubFileChecker)

    override suspend fun prepareDownloadedBook(path: String, epubPath: String, fileName: String): AppResult<String> =
        try {
            val file = jsReadStagedBook(path, fileName).await<JsAny>()
            val epub = epubOf(file, fileName)
            if (jsSameFile(file, epub)) {
                Ok(path)
            } else {
                withContext(NonCancellable) { jsImportAs(epubPath, epub).await<JsAny?>() }
                Ok(epubPath)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Err(AppError.UnknownError(e))
        }

    // The bytes stay in JavaScript: copying them into Kotlin one at a time is far too slow.
    override suspend fun importEpubFile(platformFile: PlatformFile): AppResult<ImportedBookFile> =
        importJsFile(platformFile.name, allowCloudRevival = true) { (platformFile.webFile as? WebFile.FileWrapper)?.file ?: error("Not a file: $platformFile") }

    // Copied out of the wasm memory once, in one call, as a download's pieces are.
    override suspend fun importEpubBytes(fileName: String, bytes: ByteArray): AppResult<ImportedBookFile> =
        importJsFile(fileName) {
            withScopedMemoryAllocator { allocator ->
                val memory = allocator.allocate(bytes.size)
                for (i in bytes.indices) (memory + i).storeByte(bytes[i])
                jsFileOf(wasmMemory, memory.address.toInt(), bytes.size, fileName)
            }
        }

    private suspend fun importJsFile(
        fileName: String,
        allowCloudRevival: Boolean = false,
        file: () -> JsAny,
    ): AppResult<ImportedBookFile> {
        val staged = "/staging/picked-${pickedFiles++}.epub"
        return try {
            val picked = file()
            val epub = epubOf(picked, fileName)
            // A Kindle or document file is converted: the book is named by the file picked, not by its conversion.
            val originalHash = if (jsSameFile(picked, epub)) null else jsSha256Of(picked).await<JsString>().toString()
            jsImportAs(staged, epub).await<JsAny?>()
            stagedBookImporter.importOrThrow(
                StagedBookFile(path = staged, origin = BookFileOrigin.Import, fileName = fileName, originalContentHash = originalHash),
                allowCloudRevival = allowCloudRevival,
            )
                .map { imported -> imported.asImportedBookFile() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Err(AppError.UnknownError(e))
        } finally {
            // The staged copy is always gone afterwards, as on Android: a book that was refused
            // leaves nothing in the browser's storage.
            withContext(NonCancellable) { jsForget(staged).await<JsAny?>() }
        }
    }
}

@Single(binds = [EpubMetadataExtractor::class])
class WebEpubMetadataExtractor : EpubMetadataExtractor {
    override suspend fun extractMetadata(filePath: String): AppResult<EpubMetadata> = try {
        // The shared download finalizer asks this of the file it has just finished writing.
        finishStagedDownload(filePath)
        val info = checkNotNull(jsBookInfo(jsManifest(filePath) ?: filePath).await())
        if (jsLocked(info)) Err(AppError.UnknownError(lockedFileRefusal(isPdf = jsIsPdf(info)))) else Ok(
            EpubMetadata(
                title = jsTitle(info),
                author = jsAuthor(info),
                description = jsDescription(info),
                // The cover stays where it is, in the book's cache. Its address travels as the
                // "bytes", so it cannot be mistaken for another book's; the store hands it back
                // as the cover path (writeCover).
                coverBytes = jsCover(info)?.encodeToByteArray(),
                hasMediaOverlays = jsNarrated(info),
                publicationDate = jsPublished(info),
                isbn = isbnFromIdentifier(jsIdentifier(info)),
            ),
        )
    } catch (e: Throwable) {
        Err(AppError.NotFoundError(e.message))
    }

    // A comic's first page is kept in the book's own cache; its address stands for the cover, as above.
    override suspend fun coverFromPicture(filePath: String, picture: ByteArray): ByteArray {
        val keeping = withScopedMemoryAllocator { allocator ->
            val memory = allocator.allocate(picture.size.coerceAtLeast(1))
            for (i in picture.indices) (memory + i).storeByte(picture[i])
            jsKeepCover(wasmMemory, filePath, memory.address.toInt(), picture.size)
        }
        return checkNotNull(keeping.await<JsString?>()) { "No book for $filePath" }.toString().encodeToByteArray()
    }
}

@Single(binds = [BookFileTransferFileStore::class])
class WebBookFileTransferFileStore : BookFileTransferFileStore {
    // shortcut: the web keeps no audiobook folders (no web audio storage yet); upgrade with web audio storage.
    override val keepsAudiobooks: Boolean get() = false
    override fun stagingPath(transferId: String): String = "/staging/$transferId"
    // EPUB paths stay as they always were; other kinds end in their own extension.
    override fun libraryFilePath(libraryBookId: String, mediaType: String, extension: String): String =
        "$LIBRARY_FOLDER$libraryBookId.$mediaType" + if (extension == "epub") "" else ".$extension"
    override suspend fun exists(path: String): Boolean = jsExists(path)
    override suspend fun size(path: String): Long = fileSizeBytes(path)
    // The engine asks this before it reserves an upload. A book imported before the packed file was
    // kept has nothing to send, so it is refused here, before anything reaches the server.
    override fun contentHash(path: String): String {
        // A download: the hash of the pieces as they were written (this cannot wait for the browser's).
        stagedDownloads[path]?.let { staged ->
            return staged.hash ?: staged.digest.digest().toHexString().also { staged.hash = it }
        }
        check(fileSizeBytes(path) > 0) { "This book kept no packed file to upload; import it again" }
        return calculateFileContentHash(path)
    }
    override suspend fun truncate(path: String) {
        stagedDownloads.remove(path)
        jsUnstage(path)
    }
    // The pieces of a download are gathered in JavaScript (book-import.mjs). Each one is put into
    // the wasm memory and copied out in one call: a call per byte is far too slow.
    override suspend fun write(path: String, offset: Long, bytes: ByteArray) {
        val staged = if (offset == 0L) StagedDownload().also { stagedDownloads[path] = it } else stagedDownloads[path]
        check(staged != null && staged.hash == null && staged.size == offset) { "Download piece out of order at $offset" }
        withScopedMemoryAllocator { allocator ->
            val memory = allocator.allocate(bytes.size)
            for (i in bytes.indices) (memory + i).storeByte(bytes[i])
            jsStage(wasmMemory, path, offset.toDouble(), memory.address.toInt(), bytes.size)
        }
        staged.digest.update(bytes, 0, bytes.size)
        staged.size += bytes.size
    }
    override suspend fun moveToImportedStore(stagingPath: String, destinationPath: String) {
        // A chapter's prepared audio (an auxiliary download) is kept as it arrived, never imported as a book.
        if (destinationPath.startsWith(PREPARED_AUDIO_FOLDER)) {
            stagedDownloads.remove(stagingPath)
            jsKeepStaged(stagingPath, destinationPath).await<JsAny?>()
            return
        }
        finishStagedDownload(stagingPath)
        jsRemember(destinationPath, jsManifest(stagingPath) ?: stagingPath).await<JsAny?>()
        jsForget(stagingPath).await<JsAny?>()
    }
    // Only written to the import journal; nothing is ever stored there.
    override fun coverPath(libraryBookId: String): String = "/covers/$libraryBookId"
    // The "bytes" are the address of the cover in the book's own cache (WebEpubMetadataExtractor).
    override suspend fun writeCover(libraryBookId: String, bytes: ByteArray): String = bytes.decodeToString()
    override suspend fun delete(path: String): Boolean {
        stagedDownloads.remove(path)
        jsUnstage(path)
        jsForget(path).await<JsAny?>()
        // A book's ebook EPUB leaving the library takes the book's kept prepared audio with it (by book id, as
        // WebPreparedChapterAudio keeps it); its audiobook or other files leaving do not.
        if (path.startsWith(LIBRARY_FOLDER) && path.endsWith(".${BookType.EBOOK.value}")) jsForgetPrepared(PREPARED_AUDIO_FOLDER + path.removePrefix(LIBRARY_FOLDER).substringBefore('.') + "/").await<JsAny?>()
        return true
    }
}
