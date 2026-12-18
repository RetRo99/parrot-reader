package com.retro99.epub.implementation.comic

import com.retro99.epub.api.ComicBook
import com.retro99.epub.api.EpubFileLimits
import com.retro99.epub.api.OpenComic
import com.retro99.epub.implementation.zip.ZipArchive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val FLAG_ENCRYPTED = 0x1
private const val MAX_COMIC_INFO_BYTES = 1L * 1024 * 1024

/** A page bigger than this is not read (ZipArchive reads an entry whole). */
internal const val MAX_PAGE_BYTES = 64L * 1024 * 1024

// shortcut: avif is listed on every platform; C2 drops it where Coil cannot decode it.
private val PAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif")

/**
 * Reads [archive] (of [fileSize] bytes on disk) as a comic, or null when it is not one Parrot
 * opens. Only the directory, ComicInfo.xml and the first page are read.
 */
internal suspend fun readComicArchive(archive: ZipArchive, fileSize: Long, withCover: Boolean = true): ComicBook? {
    val entries = archive.directoryEntries
    if (entries.any { entry -> entry.flags and FLAG_ENCRYPTED != 0 }) return null
    if (entries.size > EpubFileLimits.MAX_ENTRIES) return null
    var uncompressed = 0L
    for (entry in entries) {
        if (entry.uncompressedSize < 0 || entry.compressedSize < 0) return null
        uncompressed += entry.uncompressedSize
        if (uncompressed > EpubFileLimits.MAX_UNCOMPRESSED_BYTES) return null
    }
    if (uncompressed > EpubFileLimits.RATIO_CHECK_FLOOR_BYTES &&
        uncompressed / EpubFileLimits.MAX_EXPANSION_RATIO > fileSize
    ) {
        return null
    }

    val pages = comicPages(archive.entries.keys)
    if (pages.isEmpty()) return null
    val info = archive.entries.keys.firstOrNull { name -> name.equals("ComicInfo.xml", ignoreCase = true) }
        ?.let { name -> archive.read(name, MAX_COMIC_INFO_BYTES)?.decodeToString() }
        ?.let(::parseComicInfo)
        .orEmpty()
    return ComicBook(
        pages = pages,
        title = info["Title"],
        series = info["Series"],
        number = info["Number"],
        writer = info["Writer"],
        rightToLeft = info["Manga"].equals("YesAndRightToLeft", ignoreCase = true),
        cover = if (withCover) archive.read(pages.first(), MAX_PAGE_BYTES) else null,
    )
}

/** [archive] open for page reads; one read at a time, because a file source seeks. */
internal class ZipOpenComic(private val archive: ZipArchive, book: ComicBook) : OpenComic {
    override val pages: List<String> = book.pages
    override val rightToLeft: Boolean = book.rightToLeft
    private val lock = Mutex()

    override suspend fun page(index: Int): ByteArray? {
        val name = pages.getOrNull(index) ?: return null
        return withContext(Dispatchers.IO) { lock.withLock {
            try {
                archive.read(name, MAX_PAGE_BYTES)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        } }
    }

    override fun close() = archive.close()
}

/**
 * The picture entries of a comic in reading order: no folders, nothing under `__MACOSX/`, no
 * hidden files or folders, no `Thumbs.db`; natural order on the whole path.
 */
internal fun comicPages(names: Collection<String>): List<String> = names
    .filter { name ->
        val parts = name.split('/')
        !name.endsWith("/") &&
            parts.none { part -> part.startsWith(".") || part.equals("__MACOSX", ignoreCase = true) } &&
            name.substringAfterLast('.', "").lowercase() in PAGE_EXTENSIONS
    }
    .sortedWith(NaturalOrder)

private val CHUNK = Regex("\\d+|\\D+")

/**
 * Natural order, case-insensitive: `page2` before `page10`, and the same for folders
 * (`ch2/` before `ch10/`). All three platforms sort with this, so page numbers agree.
 */
internal object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val left = CHUNK.findAll(a.lowercase()).map { it.value }.toList()
        val right = CHUNK.findAll(b.lowercase()).map { it.value }.toList()
        for (index in 0 until minOf(left.size, right.size)) {
            val x = left[index]
            val y = right[index]
            val result = if (x[0].isDigit() && y[0].isDigit()) {
                val xs = x.trimStart('0')
                val ys = y.trimStart('0')
                compareValues(xs.length, ys.length).takeIf { it != 0 } ?: xs.compareTo(ys)
            } else {
                x.compareTo(y)
            }
            if (result != 0) return result
        }
        return compareValues(left.size, right.size).takeIf { it != 0 } ?: a.compareTo(b)
    }
}

private val ELEMENT = Regex("<(Title|Series|Number|Writer|Manga)>([^<]*)</\\1>")
private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#\\d+|amp|lt|gt|quot|apos);")

/** The few ComicInfo.xml fields Parrot uses, by element name; blank ones are left out. */
internal fun parseComicInfo(xml: String): Map<String, String> = ELEMENT.findAll(xml)
    .mapNotNull { match ->
        val value = match.groupValues[2].replace(ENTITY) { entity ->
            when (val name = entity.groupValues[1]) {
                "amp" -> "&"
                "lt" -> "<"
                "gt" -> ">"
                "quot" -> "\""
                "apos" -> "'"
                else -> {
                    val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                    if (code != null && code in 1..0xFFFF) code.toChar().toString() else ""
                }
            }
        }.trim()
        if (value.isEmpty()) null else match.groupValues[1] to value
    }
    .toMap()
