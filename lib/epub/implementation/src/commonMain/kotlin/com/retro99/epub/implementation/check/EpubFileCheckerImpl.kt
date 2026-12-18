package com.retro99.epub.implementation.check

import com.retro99.epub.api.ComicBook
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileChecker
import com.retro99.epub.api.EpubFileLimits
import com.retro99.epub.api.EpubFileProblem
import com.retro99.epub.api.FileHead
import com.retro99.epub.api.OpenComic
import com.retro99.epub.implementation.comic.ZipOpenComic
import com.retro99.epub.implementation.comic.readComicArchive
import com.retro99.epub.implementation.text.MarkupToken
import com.retro99.epub.implementation.text.scanMarkup
import com.retro99.epub.implementation.zip.RandomAccessSource
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.ZipEntry
import com.retro99.epub.implementation.zip.openRandomAccessSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single

@Single(binds = [EpubFileChecker::class])
class EpubFileCheckerImpl : EpubFileChecker {
    // Tests swap this to check archives built in memory.
    internal var openSource: suspend (String) -> RandomAccessSource? = ::openRandomAccessSource

    override suspend fun check(filePath: String): EpubFileCheck = withContext(Dispatchers.IO) {
        val source = try {
            openSource(filePath)
        } catch (_: Exception) {
            null
        } ?: return@withContext EpubFileCheck.NotAnEpub(EpubFileProblem.Unreadable)
        checkEpub(source)
    }

    override suspend fun containerProblem(filePath: String): EpubFileProblem? = withContext(Dispatchers.IO) {
        val source = try {
            openSource(filePath)
        } catch (_: Exception) {
            null
        } ?: return@withContext null
        // ZipArchive.open closes the source itself when it is not a ZIP; anything this cannot read is not judged here.
        try {
            ZipArchive.open(source).use { zip -> certainNonEpubProblem(zip) }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun isKindleConversion(filePath: String): Boolean = withContext(Dispatchers.IO) {
        val source = try {
            openSource(filePath)
        } catch (_: Exception) {
            null
        } ?: return@withContext false
        isKindleConversion(source)
    }

    override suspend fun readBytes(filePath: String, offset: Long, length: Int): ByteArray? = withContext(Dispatchers.IO) {
        val source = try { openSource(filePath) } catch (_: Exception) { null } ?: return@withContext null
        try {
            if (offset < 0) null
            else if (offset >= source.size) ByteArray(0)
            else source.readFully(offset, minOf(length.toLong(), source.size - offset).toInt())
        } catch (_: Exception) {
            null
        } finally {
            runCatching { source.close() }
        }
    }

    override suspend fun readHead(filePath: String, maxBytes: Int): FileHead? = withContext(Dispatchers.IO) {
        val source = try {
            openSource(filePath)
        } catch (_: Exception) {
            null
        } ?: return@withContext null
        val header = try {
            source.readFully(0, minOf(maxBytes.toLong(), source.size).toInt())
        } catch (_: Exception) {
            source.close()
            return@withContext null
        }
        // ZipArchive.open closes the source itself when it is not a ZIP.
        val names = try {
            ZipArchive.open(source).use { zip -> zip.directoryEntries.map { it.name } }
        } catch (_: Exception) {
            null
        }
        FileHead(header, names)
    }

    override suspend fun readComic(filePath: String): ComicBook? = withContext(Dispatchers.IO) {
        val source = try {
            openSource(filePath)
        } catch (_: Exception) {
            null
        } ?: return@withContext null
        val fileSize = source.size
        // ZipArchive.open closes the source itself when it is not a ZIP.
        try {
            ZipArchive.open(source).use { zip -> readComicArchive(zip, fileSize) }
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun openComic(filePath: String): OpenComic? = withContext(Dispatchers.IO) {
        val source = try {
            openSource(filePath)
        } catch (_: Exception) {
            null
        } ?: return@withContext null
        val fileSize = source.size
        val zip = try {
            ZipArchive.open(source)
        } catch (_: Exception) {
            return@withContext null
        }
        val book = try {
            readComicArchive(zip, fileSize, withCover = false)
        } catch (_: Exception) {
            null
        }
        if (book == null) {
            zip.close()
            null
        } else {
            ZipOpenComic(zip, book)
        }
    }
}

private const val LOCAL_HEADER_SIGNATURE = 0x04034b50
private const val LOCAL_HEADER_SIZE = 30L
private const val FLAG_ENCRYPTED = 0x1
private const val MIMETYPE_ENTRY = "mimetype"
private const val EPUB_MIMETYPE = "application/epub+zip"
private const val CONTAINER_ENTRY = "META-INF/container.xml"
private const val ENCRYPTION_ENTRY = "META-INF/encryption.xml"
private const val MAX_MIMETYPE_BYTES = 64L
private const val MAX_META_INF_BYTES = 1L * 1024 * 1024
private const val MAX_PACKAGE_BYTES = 10L * 1024 * 1024

/** Font obfuscation (IDPF and Adobe). It scrambles embedded fonts and is not DRM. */
private val FONT_OBFUSCATION_ALGORITHMS = setOf(
    "http://www.idpf.org/2008/embedding",
    "http://ns.adobe.com/pdf/enc#rc",
)

/**
 * What the MOBI/AZW3 converter writes into the package document (lib/mobi Epub.kt): the fixed "modified" meta element, and its
 * identifier id. Both are required, and the date only counts as that element's value (not in dc:date, a comment or an attribute).
 */
private val KINDLE_CONVERSION_MODIFIED = Regex("""<meta\s+property\s*=\s*["']dcterms:modified["']\s*>\s*2000-01-01T00:00:00Z\s*</meta>""")
private val KINDLE_CONVERSION_UNIQUE_ID = Regex("""unique-identifier\s*=\s*["']bookid["']""")
private val KINDLE_CONVERSION_IDENTIFIER = Regex("""<dc:identifier\s+id\s*=\s*["']bookid["']""")

private fun String.isKindleConversionPackage() =
    KINDLE_CONVERSION_MODIFIED.containsMatchIn(this) && KINDLE_CONVERSION_UNIQUE_ID.containsMatchIn(this) && KINDLE_CONVERSION_IDENTIFIER.containsMatchIn(this)

/** Whether the package document of the EPUB in [source] carries the converter's stamp; closes [source]. */
internal suspend fun isKindleConversion(source: RandomAccessSource): Boolean = try {
    ZipArchive.open(source).use { zip ->
        val entry = resolvePackage(zip).entry
        entry != null && zip.read(entry.name, MAX_PACKAGE_BYTES)?.decodeToString()?.isKindleConversionPackage() == true
    }
} catch (_: Exception) {
    runCatching { source.close() }
    false
}

/** Checks [source] and closes it. */
internal suspend fun checkEpub(source: RandomAccessSource): EpubFileCheck {
    fun invalid(problem: EpubFileProblem) = EpubFileCheck.NotAnEpub(problem)
    try {
        if (source.size == 0L) {
            source.close()
            return invalid(EpubFileProblem.Empty)
        }
        if (source.size < 4 || source.readFully(0, 4).littleEndianInt() != LOCAL_HEADER_SIGNATURE) {
            source.close()
            return invalid(EpubFileProblem.NotAZip)
        }
    } catch (_: Exception) {
        runCatching { source.close() }
        return invalid(EpubFileProblem.NotAZip)
    }
    val archive = try {
        ZipArchive.open(source)
    } catch (_: Exception) {
        // No end record or a broken directory: a truncated download lands here.
        return invalid(EpubFileProblem.NotAZip)
    }
    return archive.use { zip ->
        try {
            checkArchive(zip, source.size)
        } catch (_: Exception) {
            invalid(EpubFileProblem.MalformedArchive)
        }
    }
}

private suspend fun checkArchive(archive: ZipArchive, fileSize: Long): EpubFileCheck {
    fun invalid(problem: EpubFileProblem) = EpubFileCheck.NotAnEpub(problem)
    val entries = archive.directoryEntries
    val layout = archive.layout

    if (entries.any { entry -> entry.flags and FLAG_ENCRYPTED != 0 }) return EpubFileCheck.Protected
    if (hasEncryptedContent(archive)) return EpubFileCheck.Protected

    if (layout.declaredEntryCount > EpubFileLimits.MAX_ENTRIES || entries.size > EpubFileLimits.MAX_ENTRIES) {
        return invalid(EpubFileProblem.TooManyEntries)
    }
    if (entries.isEmpty() || entries.size.toLong() != layout.declaredEntryCount) {
        return invalid(EpubFileProblem.MalformedArchive)
    }
    var uncompressed = 0L
    for (entry in entries) {
        if (entry.uncompressedSize < 0 || entry.compressedSize < 0) return invalid(EpubFileProblem.MalformedArchive)
        uncompressed += entry.uncompressedSize
        if (uncompressed > EpubFileLimits.MAX_UNCOMPRESSED_BYTES) return invalid(EpubFileProblem.TooLargeUncompressed)
    }
    if (uncompressed > EpubFileLimits.RATIO_CHECK_FLOOR_BYTES &&
        uncompressed / EpubFileLimits.MAX_EXPANSION_RATIO > fileSize
    ) {
        return invalid(EpubFileProblem.TooLargeUncompressed)
    }
    if (entries.any { entry -> !isSafeEntryPath(entry.name) }) return invalid(EpubFileProblem.UnsafeEntryPath)
    if (!hasPlainLayout(archive, entries)) return invalid(EpubFileProblem.MalformedArchive)

    val first = entries.first()
    if (first.name != MIMETYPE_ENTRY || first.localHeaderOffset != 0L) return invalid(EpubFileProblem.MimetypeNotFirst)
    val mimetype = archive.read(MIMETYPE_ENTRY, MAX_MIMETYPE_BYTES)?.decodeToString()?.trim()
    if (mimetype != EPUB_MIMETYPE) return invalid(EpubFileProblem.WrongMimetype)

    val resolved = resolvePackage(archive)
    resolved.problem?.let { return invalid(it) }
    // Too large to judge here: the strict check still does not call it an EPUB.
    val packageEntry = resolved.entry ?: return invalid(EpubFileProblem.NoPackageDocument)
    val packageDocument = archive.read(packageEntry.name, MAX_PACKAGE_BYTES)
        ?: return invalid(EpubFileProblem.NoPackageDocument)
    // The package document must be XML with a <package> root, not another archive or a stub.
    if (!looksLikePackageDocument(packageDocument)) return invalid(EpubFileProblem.NoPackageDocument)

    return EpubFileCheck.Valid
}

/**
 * True when the archive is laid out the way a ZIP writer lays it out: the first entry at byte 0,
 * no entry reaching into the next one or into the directory, no name used twice, the directory
 * directly before the end record and nothing after it. This is what rules out a ZIP glued onto
 * another file, an archive hidden inside or after the real one, and entries that share data.
 */
private fun hasPlainLayout(archive: ZipArchive, entries: List<ZipEntry>): Boolean {
    val layout = archive.layout
    if (layout.trailingBytes != 0L) return false
    if (layout.directoryOffset < 0 || layout.directoryOffset + layout.directorySize != layout.directoryLimit) return false
    if (entries.map { entry -> entry.name }.toSet().size != entries.size) return false
    val byOffset = entries.sortedBy { entry -> entry.localHeaderOffset }
    if (byOffset.first().localHeaderOffset != 0L) return false
    for (index in byOffset.indices) {
        val entry = byOffset[index]
        // The local header's extra field can only make the real end later than this.
        val minimumEnd = entry.localHeaderOffset + LOCAL_HEADER_SIZE +
            entry.name.encodeToByteArray().size + entry.compressedSize
        val limit = byOffset.getOrNull(index + 1)?.localHeaderOffset ?: layout.directoryOffset
        if (minimumEnd > limit) return false
    }
    return true
}

internal fun isSafeEntryPath(name: String): Boolean {
    if (name.isEmpty() || name.startsWith('/') || '\\' in name) return false
    if (name.any { character -> character.code < 0x20 || character.code == 0x7f }) return false
    // A drive letter is an absolute path on some systems.
    if (name.length >= 2 && name[1] == ':' && name[0].isLetter()) return false
    return name.split('/').none { segment -> segment == ".." }
}

private fun looksLikePackageDocument(bytes: ByteArray): Boolean {
    val text = bytes.decodeToString(0, minOf(bytes.size, 64 * 1024)).trimStart('﻿', ' ', '\t', '\r', '\n')
    if (!text.startsWith("<")) return false
    var isPackage = false
    var seenRoot = false
    scanMarkup(text) { token ->
        if (!seenRoot && token is MarkupToken.StartTag) {
            seenRoot = true
            isPackage = token.name == "package"
        }
    }
    return isPackage
}

/** True when META-INF/encryption.xml encrypts content (anything but font obfuscation). */
internal suspend fun hasEncryptedContent(archive: ZipArchive): Boolean {
    if (!archive.entries.containsKey(ENCRYPTION_ENTRY)) return false
    val encryption = archive.read(ENCRYPTION_ENTRY, MAX_META_INF_BYTES)?.decodeToString()
        // Too large to inspect or stored in a way we cannot read: do not guess it is harmless.
        ?: return true
    return encryptsContent(encryption)
}

/** True when encryption.xml encrypts anything with a method other than font obfuscation. */
private fun encryptsContent(encryptionXml: String): Boolean {
    var inEncryptedData = 0
    var algorithmSeen = false
    var encrypted = false
    scanMarkup(encryptionXml) { token ->
        when (token) {
            is MarkupToken.StartTag -> when (token.name) {
                "encrypteddata" -> {
                    if (!token.selfClosing) inEncryptedData++
                    algorithmSeen = false
                }
                // Only the method directly describing the data; a KeyInfo method wraps a key.
                "encryptionmethod" -> if (inEncryptedData > 0 && !algorithmSeen) {
                    algorithmSeen = true
                    val algorithm = token.attributes.entries
                        .firstOrNull { attribute -> attribute.key.equals("algorithm", ignoreCase = true) }
                        ?.value?.trim()?.lowercase()
                    if (algorithm !in FONT_OBFUSCATION_ALGORITHMS) encrypted = true
                }
            }
            is MarkupToken.EndTag -> if (token.name == "encrypteddata") {
                // Data with no declared method is encrypted with something we do not know.
                if (!algorithmSeen) encrypted = true
                if (inEncryptedData > 0) inEncryptedData--
            }
            is MarkupToken.Text -> Unit
        }
    }
    return encrypted
}

private fun ByteArray.littleEndianInt(): Int =
    (this[0].toInt() and 0xFF) or ((this[1].toInt() and 0xFF) shl 8) or
        ((this[2].toInt() and 0xFF) shl 16) or ((this[3].toInt() and 0xFF) shl 24)

/**
 * Conservative: [EpubFileProblem.NoContainer] only with no container.xml and no .opf anywhere in the zip.
 * An .opf the container fails to name can still be found by the reader, so that is accepted.
 */
internal suspend fun certainNonEpubProblem(archive: ZipArchive): EpubFileProblem? =
    resolvePackage(archive).problem.takeIf { problem ->
        problem == EpubFileProblem.NoContainer && archive.directoryEntries.none { it.name.endsWith(".opf", ignoreCase = true) }
    }

/** What [resolvePackage] found: the package document's entry, or the [problem] that makes the archive no EPUB. Both null: too large to judge. */
internal class PackageResolution(val entry: ZipEntry?, val problem: EpubFileProblem?)

/**
 * Finds the package document the way readers do, leniently: no container.xml at all (any case) is
 * [EpubFileProblem.NoContainer]; a rootfile (any namespace prefix) whose full-path matches no entry after
 * percent-decoding, dropping a leading "/" or "./", and a case-insensitive fallback is
 * [EpubFileProblem.NoPackageDocument]. A container too large to read is never a reason to refuse.
 */
internal suspend fun resolvePackage(archive: ZipArchive): PackageResolution {
    val containerEntry = archive.entries[CONTAINER_ENTRY]
        ?: archive.directoryEntries.firstOrNull { entry -> entry.name.equals(CONTAINER_ENTRY, ignoreCase = true) }
        ?: return PackageResolution(null, EpubFileProblem.NoContainer)
    val container = archive.read(containerEntry.name, MAX_META_INF_BYTES)?.decodeToString()
        ?: return PackageResolution(null, null)
    val paths = mutableListOf<String>()
    scanMarkup(container) { token ->
        if (token is MarkupToken.StartTag && token.name.substringAfter(':') == "rootfile") {
            token.attributes.entries
                .firstOrNull { attribute -> attribute.key.substringAfter(':').equals("full-path", ignoreCase = true) }
                ?.value?.takeIf { it.isNotBlank() }?.let { paths += it }
        }
    }
    for (path in paths) {
        findEntry(archive, path)?.let { return PackageResolution(it, null) }
    }
    return PackageResolution(null, EpubFileProblem.NoPackageDocument)
}

private fun findEntry(archive: ZipArchive, path: String): ZipEntry? {
    val containerFolder = CONTAINER_ENTRY.substringBeforeLast('/')
    for (candidate in listOf(path, percentDecode(path)).distinct()) {
        val slashed = candidate.trim().replace('\\', '/')
        // As written from the archive's root, then relative to the container's own folder ("../OEBPS/x.opf").
        for (raw in listOf(slashed, "$containerFolder/$slashed")) {
            val resolved = resolveDots(raw.removePrefix("/").removePrefix("./")) ?: continue
            archive.entries[resolved]?.let { return it }
            val folded = foldName(resolved)
            archive.directoryEntries.firstOrNull { entry -> foldName(entry.name) == folded }?.let { return it }
        }
    }
    return null
}

/** Drops "." and resolves ".." steps; null when the path climbs out of the archive. */
private fun resolveDots(path: String): String? {
    val out = ArrayList<String>()
    for (segment in path.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (out.isEmpty()) return null else out.removeAt(out.lastIndex)
            else -> out += segment
        }
    }
    return out.joinToString("/")
}

/**
 * A name compared leniently: lower case, backslashes as slashes, and accents folded so the same letter
 * in NFC and NFD matches. shortcut: Latin letters only (Latin-1 and Latin Extended-A); upgrade with a
 * real Unicode normaliser when a non-Latin script shows up in a folder name.
 */
internal fun foldName(name: String): String = buildString {
    for (ch in name.replace('\\', '/')) {
        val code = ch.code
        if (code in 0x0300..0x036F) continue // a combining mark: the NFD half of an accented letter
        val index = PRECOMPOSED.indexOf(ch)
        append((if (index >= 0) BASE_LETTERS[index] else ch).lowercaseChar())
    }
}

private const val PRECOMPOSED = "ÀÁÂÃÄÅÇÈÉÊËÌÍÎÏÑÒÓÔÕÖÙÚÛÜÝàáâãäåçèéêëìíîïñòóôõöùúûüýÿĀāĂăĄąĆćĈĉĊċČčĎďĒēĔĕĖėĘęĚěĜĝĞğĠġĢģĤĥĨĩĪīĬĭĮįĴĵĶķĹĺĻļĽľŃńŅņŇňŌōŎŏŐőŔŕŖŗŘřŚśŜŝŞşŠšŢţŤťŨũŪūŬŭŮůŰűŲųŴŵŶŷŸŹźŻżŽž"
private const val BASE_LETTERS = "AAAAAACEEEEIIIINOOOOOUUUUYaaaaaaceeeeiiiinooooouuuuyyAaAaAaCcCcCcCcDdEeEeEeEeEeGgGgGgGgHhIiIiIiIiJjKkLlLlLlNnNnNnOoOoOoRrRrRrSsSsSsSsTtTtUuUuUuUuUuUuWwYyYZzZzZz"

/** "%C3%A9" to "é"; a malformed escape stays as written. */
internal fun percentDecode(text: String): String {
    if ('%' !in text) return text
    val bytes = ArrayList<Byte>()
    var i = 0
    while (i < text.length) {
        val hex = if (text[i] == '%' && i + 3 <= text.length) text.substring(i + 1, i + 3) else null
        val value = hex?.takeIf { it.length == 2 }?.toIntOrNull(16)
        if (value != null) {
            bytes += value.toByte()
            i += 3
        } else {
            bytes.addAll(text[i].toString().encodeToByteArray().toList())
            i++
        }
    }
    return bytes.toByteArray().decodeToString()
}
