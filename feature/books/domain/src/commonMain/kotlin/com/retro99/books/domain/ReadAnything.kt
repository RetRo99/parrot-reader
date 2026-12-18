package com.retro99.books.domain

import com.github.michaelbull.result.onSuccess
import com.retro99.base.result.AppResult
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.coroutines.flow.first
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

/** A text or page that becomes a book: [fileName] tells the import how to read [bytes] (".txt", ".html", ".pdf"). */
class ReadableDocument(val fileName: String, val bytes: ByteArray)

/** What the bytes behind a shared link are, from its Content-Type and, failing that, its address. */
enum class LinkKind { Html, Pdf, Epub, Text, Unsupported }

/** Pure parts of "read anything": what a share or paste holds, and what a link leads to. */
object ReadAnything {
    /** The longest title taken from a text's first line. */
    const val MAX_TITLE = 60
    /** A shared page, as bytes, over this is refused. A PDF or EPUB link may be larger. */
    const val MAX_PAGE_BYTES = 5 shl 20
    const val MAX_FILE_BYTES = 40 shl 20

    private val URL = Regex("https?://[^\\s<>\"']+", RegexOption.IGNORE_CASE)
    private const val VERSE_AVERAGE = 28
    private val LIST_MARKER = Regex("^\\s*([-*\u2022\u2013]|\\d+[.)])\\s")
    /** What the "Read later" shelf is called in each language the app speaks: found by these when its saved id is gone. */
    internal val READ_LATER_NAMES = listOf("Read later", "Sp\u00e4ter lesen", "Leer m\u00e1s tarde", "\u00c0 lire plus tard", "Ler mais tarde", "Da leggere dopo")
    private val FORBIDDEN = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]")

    /**
     * The one web address a share is about: the text is that address, or a short note around it (Chrome sends it
     * alone; other apps send "Title https://..."). A text that has more to say, or two addresses, is read as text.
     */
    fun linkIn(text: String): String? {
        val matches = URL.findAll(text.trim()).toList()
        val only = matches.singleOrNull() ?: return null
        val rest = text.trim().removeRange(only.range).trim()
        return only.value.trimEnd('.', ',', ')', ';').takeIf { rest.length <= 200 }
    }

    /** [text] as a TXT book, or null when it holds no characters worth reading. Its first line names it. */
    fun documentFromText(text: String): ReadableDocument? {
        val clean = joinBrokenLines(text.removePrefix("\uFEFF").replace("\u0000", "").trim())
        if (clean.isEmpty()) return null
        val title = clean.lineSequence().map { it.trim() }.first { it.isNotEmpty() }
        return ReadableDocument(fileNameFor(title) + ".txt", clean.encodeToByteArray())
    }

    /**
     * Copied and shared text is often wrapped by the app it came from: a line that ends without a full stop, question or
     * exclamation mark and is followed by a line that starts in lower case is one sentence, and is joined. Every other line end stays,
     * so a list or a poem keeps its lines.
     */
    internal fun joinBrokenLines(text: String): String {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').replace('\u000C', '\n').split('\n')
        // Verse, lyrics and lists: a run of three or more short lines is left as written.
        val verse = BooleanArray(lines.size)
        var start = 0
        while (start < lines.size) {
            var end = start
            while (end < lines.size && lines[end].isNotBlank()) end++
            val run = lines.subList(start, end)
            if (run.size >= 3 && run.sumOf { it.trim().length } / run.size < VERSE_AVERAGE) for (k in start until end) verse[k] = true
            start = end + 1
        }
        val out = StringBuilder()
        for ((i, line) in lines.withIndex()) {
            if (i > 0) {
                val previous = lines[i - 1].trimEnd()
                val joins = !verse[i] && !verse[i - 1] && previous.isNotEmpty() && line.isNotBlank() &&
                    previous.last() !in ".!?:;,\u2026\"'\u201D\u2019)" && line.trimStart().first().isLowerCase() &&
                    !LIST_MARKER.containsMatchIn(previous) && !LIST_MARKER.containsMatchIn(line)
                out.append(if (joins) ' ' else '\n')
            }
            out.append(if (i > 0 && out.endsWith(" ")) line.trimStart() else line)
        }
        return out.toString().trim()
    }

    /** A file stem from a title: no path or reserved characters, at most [MAX_TITLE] long, never empty. */
    fun fileNameFor(title: String): String =
        title.replace(FORBIDDEN, " ").replace(Regex("\\s+"), " ").trim().trim('.').take(MAX_TITLE).trim().trim('.').ifEmpty { "Pasted text" }

    fun linkKind(contentType: String?, url: String): LinkKind {
        val type = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        return when {
            type == "application/pdf" || (type.isEmpty() || type == "application/octet-stream") && path.endsWith(".pdf") -> LinkKind.Pdf
            type == "application/epub+zip" || (type.isEmpty() || type == "application/octet-stream") && path.endsWith(".epub") -> LinkKind.Epub
            type == "text/html" || type == "application/xhtml+xml" -> LinkKind.Html
            type == "text/plain" -> LinkKind.Text
            type.isEmpty() -> LinkKind.Html
            else -> LinkKind.Unsupported
        }
    }
}

/** Puts a [ReadableDocument] through the library's import, then on the "Read later" shelf. */
@Factory
class ReadAnythingImporter(
    @Provided private val fileImport: FileImportManager,
    @Provided private val shelves: ShelvesRepository,
    @Provided private val preferences: Preferences,
) {
    suspend fun import(fileName: String, bytes: ByteArray, shelfName: String): AppResult<ImportedBookFile> =
        fileImport.importEpubBytes(fileName, bytes).onSuccess { imported ->
            // A shelf that cannot be made (a blank name) leaves the book in the library, which is still a success.
            shelfId(shelfName)?.let { shelves.addBookToShelf(it, imported.libraryBookId) }
        }

    /**
     * The shelf by the id kept from the first time (it survives a rename and a change of language), else by any of its
     * names in the app's languages, else a new one named [shelfName].
     */
    private suspend fun shelfId(shelfName: String): String? {
        val all = shelves.observeShelves().first()
        val id = preferences.getStringOrNull(PreferencesKey.ReadLaterShelfId)?.takeIf { saved -> all.any { it.id == saved } }
            ?: all.firstOrNull { shelf -> (ReadAnything.READ_LATER_NAMES + shelfName.trim()).any { it.equals(shelf.name, ignoreCase = true) } }?.id
            ?: shelves.createShelf(shelfName)
        if (id != null) preferences.putString(PreferencesKey.ReadLaterShelfId, id)
        return id
    }

    suspend fun importText(text: String, shelfName: String): AppResult<ImportedBookFile>? =
        ReadAnything.documentFromText(text)?.let { import(it.fileName, it.bytes, shelfName) }
}
