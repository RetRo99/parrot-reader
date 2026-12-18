package com.retro99.reader.domain.xray

import com.github.michaelbull.result.get
import com.github.michaelbull.result.getError
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTextReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** The text of a book up to the reader's place: nothing at or after [bound] may be used. [names] are those seen by then. */
class AskBookText(val index: XRayIndex, val bound: Int, val names: List<String>)

/** The book's text could not be read, so no card can be made (the next lookup tries again). */
class XRayUnavailable(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * "Who is this?": the card for a name picked in a book, from the book's own text, on this device.
 * The index of a book is built once, off the main thread, and the last two are kept in memory
 * (nothing is stored). A person who changes the selection does not stop a build in progress.
 * A failed build is not kept: the next lookup builds again.
 */
@Single
class BookXRay(
    @Provided private val textReader: EpubTextReader,
    @Provided private val spineReader: EpubSpineReader,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val builds = LinkedHashMap<String, Deferred<XRayIndex>>()

    /**
     * The card for the selected [selection] in the book at [filePath]. [href] and [progression] say where the
     * reader is; [quote] and [before] are the selection's own text, which pins the place exactly. [language] is the
     * book's own; when it is missing the text decides whether the book is German (every noun capitalised: no card).
     * Null when it has nothing to say. [XRayUnavailable] when the file could not be read.
     */
    suspend fun card(
        filePath: String,
        selection: String,
        href: String,
        progression: Double?,
        quote: String = "",
        before: String = "",
        language: String? = null,
    ): XRayCard? {
        if (!hasText(filePath) || language.orEmpty().startsWith("de", ignoreCase = true)) return null
        if (selectionTokens(selection) == null) return null
        val index = indexOf(filePath)
        if (language.isNullOrBlank() && index.germanText) return null
        val bound = index.boundFor(href, progression, quote, before) ?: return null
        return withContext(Dispatchers.Default) { index.card(selection, bound) }
    }

    /**
     * The book's text before the reader's place, for "Ask this book": the index and the offset nothing may be read
     * from (the same bound as a card's), plus the names seen by then. Null when the book has no text to read or the
     * place is not in it. [XRayUnavailable] when the file could not be read.
     */
    suspend fun askText(
        filePath: String,
        href: String,
        progression: Double?,
        quote: String = "",
        before: String = "",
        language: String? = null,
    ): AskBookText? {
        if (!hasText(filePath)) return null
        val index = indexOf(filePath)
        val bound = index.boundFor(href, progression, quote, before) ?: return null
        val german = language.orEmpty().startsWith("de", ignoreCase = true) || language.isNullOrBlank() && index.germanText
        val names = if (german) emptyList() else withContext(Dispatchers.Default) { XRayQuery(index, bound).topNames(NAMES) }
        return AskBookText(index, bound, names)
    }

    /** A PDF or a comic has pictures and no text to read names from. */
    private fun hasText(filePath: String): Boolean = filePath.substringAfterLast('.').lowercase() !in NO_TEXT

    private suspend fun indexOf(filePath: String): XRayIndex {
        // A replaced file keeps its path but not its size and its first and last bytes, so it is indexed again.
        // When the file cannot even be fingerprinted nothing is kept: a key shared by different files would be wrong.
        val fingerprint = spineReader.readFileFingerprint(filePath).get()
            ?: return try { build(filePath) } catch (error: CancellationException) { throw error } catch (error: Throwable) { throw error as? XRayUnavailable ?: XRayUnavailable("The book's text could not be indexed", error) }
        val key = "$filePath|$fingerprint"
        val build = mutex.withLock {
            builds.remove(key)?.also { builds[key] = it }
                ?: scope.async { build(filePath) }.also {
                    builds[key] = it
                    while (builds.size > KEPT) builds.remove(builds.keys.first())
                }
        }
        try {
            return build.await()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            mutex.withLock { if (builds[key] === build) builds.remove(key) }
            throw error as? XRayUnavailable ?: XRayUnavailable("The book's text could not be indexed", error)
        }
    }

    private suspend fun build(filePath: String): XRayIndex {
        val builder = XRayIndex.Builder()
        val read = textReader.forEachChapterText(filePath) { href, text -> builder.add(href, text.orEmpty()) }
        read.getError()?.let { throw XRayUnavailable("The book's text could not be read: $it") }
        return builder.finish()
    }

    private companion object {
        const val KEPT = 2
        const val NAMES = 25
        val NO_TEXT = setOf("pdf", "cbz", "cbr", "cb7", "cbt")
    }
}
