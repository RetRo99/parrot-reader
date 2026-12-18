package com.retro99.epub.implementation

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.andThen
import com.github.michaelbull.result.onSuccess
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubChapterText
import com.retro99.epub.api.EpubContentsFinder
import com.retro99.epub.api.EpubPageList
import com.retro99.epub.api.EpubPageListReader
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTextReader
import com.retro99.epub.api.EpubTocEntry
import com.retro99.epub.api.EpubWebManifestReader
import com.retro99.epub.api.FoundContents
import com.retro99.epub.implementation.check.hasEncryptedContent
import com.retro99.epub.implementation.smil.SmilClockParser
import com.retro99.epub.implementation.text.XhtmlTextExtractor
import com.retro99.epub.implementation.zip.RandomAccessSource
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.openRandomAccessSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** How much of a file's start and end its fingerprint reads. */
internal const val FINGERPRINT_BYTES = 64 * 1024

/** Entries bigger than this are skipped: no chapter or SMIL file is legitimately this large. */
internal const val MAX_TEXT_ENTRY_BYTES = 10L * 1024 * 1024

internal val xhtmlMediaTypes = setOf("application/xhtml+xml", "text/html")

internal suspend fun EpubPackage.readTableOfContents(archive: ZipArchive): List<EpubTocEntry> {
    val navPath = navPath
    val ncxPath = ncxPath
    return navPath?.let { archive.read(it, MAX_TEXT_ENTRY_BYTES) }
        ?.let { nav -> TocParser.parseNav(nav.decodeToString(), navPath) }
        ?.takeIf { it.isNotEmpty() }
        ?: ncxPath?.let { archive.read(it, MAX_TEXT_ENTRY_BYTES) }
            ?.let { ncx -> TocParser.parseNcx(ncx.decodeToString(), ncxPath) }
            .orEmpty()
}

/**
 * Reads chapter text entry by entry through the ZIP central directory: the package document
 * and the spine's XHTML files only, never audio, and never the whole archive (BookBridge #414).
 */
@Single(binds = [EpubTextReader::class, EpubSpineReader::class, EpubPageListReader::class, EpubWebManifestReader::class, EpubContentsFinder::class])
class EpubTextReaderImpl(
    @Provided private val analytics: Analytics,
) : EpubTextReader, EpubSpineReader, EpubPageListReader, EpubWebManifestReader, EpubContentsFinder {

    private val foundContentsLock = Mutex()
    private val foundContents = mutableMapOf<String, FoundContents?>()

    internal var openSource: suspend (String) -> RandomAccessSource? = ::openRandomAccessSource

    override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> =
        withContext(Dispatchers.IO) {
            try {
                val source = openSource(filePath)
                    ?: return@withContext Err(AppError.NotFoundError("EPUB not found"))
                ZipArchive.open(source).use { archive ->
                    val epubPackage = EpubPackage.read(archive)
                    val chapters = epubPackage.readingOrder
                        .filter { item -> item.mediaType in xhtmlMediaTypes }
                        .map { item ->
                            val bytes = archive.read(item.path, MAX_TEXT_ENTRY_BYTES)
                            if (bytes == null) logSkipped(archive.entries[item.path] != null)
                            val extracted = XhtmlTextExtractor.extract(
                                bytes?.decodeToString().orEmpty(),
                            )
                            EpubChapterText(
                                href = item.path,
                                title = extracted.title,
                                text = extracted.text,
                                elementOffsets = extracted.elementOffsets,
                                entryLength = archive.entries[item.path]?.compressedSize?.let { if (epubPackage.fixedLayout) 0L else it }, // fixed layout: one position per file
                            )
                        }
                    Ok(chapters)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Err(AppError.UnknownError(exception))
            }
        }

    override suspend fun forEachChapterText(
        filePath: String,
        onChapter: suspend (href: String, text: String?) -> Unit,
    ): AppResult<Unit> = withArchive(filePath) { archive ->
        if (hasEncryptedContent(archive)) return@withArchive Err(AppError.NotFoundError("EPUB content is encrypted"))
        EpubPackage.read(archive).readingOrder
            .filter { item -> item.mediaType in xhtmlMediaTypes }
            .forEach { item ->
                currentCoroutineContext().ensureActive()
                val bytes = archive.read(item.path, MAX_TEXT_ENTRY_BYTES)
                if (bytes == null) logSkipped(archive.entries[item.path] != null)
                onChapter(item.path, bytes?.let { XhtmlTextExtractor.extract(it.decodeToString()).text })
            }
        Ok(Unit)
    }.andThen { it }

    override suspend fun readFileFingerprint(filePath: String): AppResult<String> =
        withContext(Dispatchers.IO) {
            try {
                val source = openSource(filePath) ?: return@withContext Err(AppError.NotFoundError("EPUB not found"))
                source.use {
                    val edge = minOf(it.size, FINGERPRINT_BYTES.toLong()).toInt()
                    val head = it.readFully(0, edge).contentHashCode()
                    val tail = it.readFully(it.size - edge, edge).contentHashCode()
                    Ok("${it.size}:$head:$tail")
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Err(AppError.UnknownError(exception))
            }
        }

    override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> =
        withContext(Dispatchers.IO) {
            try {
                val source = openSource(filePath)
                    ?: return@withContext Err(AppError.NotFoundError("EPUB not found"))
                ZipArchive.open(source).use { archive ->
                    Ok(EpubPackage.read(archive).spine.map { item -> item.path })
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Err(AppError.UnknownError(exception))
            }
        }

    override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> =
        withArchive(filePath) { archive -> EpubPackage.read(archive).readingOrder.map { item -> item.path } }

    override suspend fun readReadingOrderEntryLengths(filePath: String): AppResult<List<Pair<String, Long>>> =
        withArchive(filePath) { archive ->
            val epub = EpubPackage.read(archive)
            // Readium gives every file of a fixed-layout book one position (createFixed), whatever its size: length 0 counts as one.
            epub.readingOrder.mapNotNull { item -> archive.entries[item.path]?.let { item.path to if (epub.fixedLayout) 0L else it.compressedSize } }
        }

    override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> =
        withArchive(filePath) { archive -> archive.read(href, MAX_TEXT_ENTRY_BYTES)?.decodeToString() }

    override suspend fun readChapterSourcePrefix(filePath: String, href: String, maxBytes: Int): AppResult<String?> =
        withArchive(filePath) { archive -> archive.readPrefix(href, maxBytes)?.decodeToString() }

    override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> =
        withArchive(filePath) { archive -> EpubPackage.read(archive).readTableOfContents(archive) }

    /** toc-fallback: chapters found in the text, cached per file for the app's life (a book's files do not change). */
    override suspend fun findContents(filePath: String): AppResult<FoundContents?> = foundContentsLock.withLock {
        if (filePath in foundContents) return@withLock Ok(foundContents[filePath])
        withArchive(filePath) { archive ->
            val epubPackage = EpubPackage.read(archive)
            val files = epubPackage.readingOrder.filter { it.mediaType in xhtmlMediaTypes }.mapNotNull { item ->
                archive.read(item.path, MAX_TEXT_ENTRY_BYTES)?.decodeToString()?.let { ContentsFile(item.path, it) }
            }
            val stylesheets = epubPackage.manifest.values.filter { it.mediaType == "text/css" }.mapNotNull { item ->
                archive.read(item.path, MAX_TEXT_ENTRY_BYTES)?.decodeToString()
            }
            ContentsFinder.find(files, stylesheets)
        }.onSuccess { found -> foundContents[filePath] = found }
    }

    override suspend fun readWebManifest(filePath: String): AppResult<String> =
        withArchive(filePath) { archive -> WebManifest.read(archive, SmilClockParser(analytics)::parse).toString() }

    override suspend fun readLanguage(filePath: String): AppResult<String?> = withArchive(filePath) { archive ->
        val packagePath = EpubPackage.read(archive).packagePath
        archive.read(packagePath, EpubPackage.MAX_PACKAGE_BYTES)?.decodeToString()?.let { opf -> PackageMetadata.parse(opf).language }
    }

    private suspend fun <T> withArchive(filePath: String, read: suspend (ZipArchive) -> T): AppResult<T> =
        withContext(Dispatchers.IO) {
            try {
                val source = openSource(filePath)
                    ?: return@withContext Err(AppError.NotFoundError("EPUB not found"))
                ZipArchive.open(source).use { archive -> Ok(read(archive)) }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Err(AppError.UnknownError(exception))
            }
        }

    override suspend fun readPageList(filePath: String): AppResult<EpubPageList> =
        withContext(Dispatchers.IO) {
            try {
                val source = openSource(filePath)
                    ?: return@withContext Err(AppError.NotFoundError("EPUB not found"))
                ZipArchive.open(source).use { archive ->
                    val epubPackage = EpubPackage.read(archive)
                    val readingOrder = epubPackage.readingOrder.map { item -> item.path }
                    val navPath = epubPackage.navPath
                    val ncxPath = epubPackage.ncxPath
                    val nav = navPath?.let { archive.read(it, MAX_TEXT_ENTRY_BYTES) }?.decodeToString()
                    var pages = if (navPath != null && nav != null) PageListParser.parseNav(nav, navPath) else emptyList()
                    if (pages.isEmpty()) {
                        pages = ncxPath?.let { archive.read(it, MAX_TEXT_ENTRY_BYTES) }
                            ?.let { ncx -> PageListParser.parseNcx(ncx.decodeToString(), ncxPath) }
                            .orEmpty()
                    }
                    Ok(
                        EpubPageList(
                            readingOrder = readingOrder,
                            pages = pages.filter { page -> page.href in readingOrder },
                            fixedLayout = epubPackage.fixedLayout,
                            bodyStartHref = if (navPath != null && nav != null) PageListParser.bodyStartHref(nav, navPath) else null,
                        ),
                    )
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Err(AppError.UnknownError(exception))
            }
        }

    private fun logSkipped(exists: Boolean) {
        analytics.logBreadcrumb(
            DiagnosticContext(
                operation = "epub_text_read",
                stage = "chapter",
                outcome = "skipped",
                reasonCode = if (exists) "entry_too_large" else "entry_missing",
            ),
        )
    }
}
