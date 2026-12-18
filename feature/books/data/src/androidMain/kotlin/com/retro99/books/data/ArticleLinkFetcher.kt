package com.retro99.books.data

import com.retro99.books.domain.LinkKind
import com.retro99.books.domain.ReadAnything
import com.retro99.books.domain.ReadableDocument
import com.retro99.mobi.implementation.extractArticle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import kotlin.coroutines.cancellation.CancellationException
import java.net.URL
import java.nio.charset.Charset

/** What a shared link led to: a book's bytes, or why there is none. */
sealed interface LinkFetch {
    class Fetched(val document: ReadableDocument) : LinkFetch
    /** The page answered with this HTTP status, or the network failed or the address was no good ([status] 0). Never carries exception text. */
    class Failed(val status: Int) : LinkFetch
    data object NoText : LinkFetch
    data object UnsupportedType : LinkFetch
    data object TooLarge : LinkFetch
}

/**
 * Fetches a shared web address (Android only: a browser may not load other sites). A page is cut to its main text
 * ([extractArticle]) and kept as HTML, a PDF or EPUB behind the link is kept as it is, plain text as text. No new
 * HTTP client: [HttpURLConnection] is enough for one GET, with limits on time, redirects and size.
 */
@Single
class ArticleLinkFetcher {
    suspend fun fetch(address: String): LinkFetch = withContext(Dispatchers.IO) {
        try {
            fetchBlocking(address)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // A bad redirect address, a dropped connection, a stack overflow in a parser: all "could not read that page".
            LinkFetch.Failed(0)
        }
    }

    private fun fetchBlocking(address: String): LinkFetch {
        var url = clean(URL(address.trim()))
        repeat(MAX_REDIRECTS + 1) {
            require(url.protocol == "http" || url.protocol == "https") { "Only http and https links" }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/pdf,application/epub+zip,text/plain;q=0.8,*/*;q=0.5")
            }
            try {
                val status = connection.responseCode
                if (status in 300..399) {
                    val next = connection.getHeaderField("Location") ?: return LinkFetch.Failed(status)
                    val target = clean(URL(url, encode(next.trim())))
                    if (!redirectAllowed(url, target)) return LinkFetch.Failed(status)
                    url = target
                    return@repeat
                }
                if (status !in 200..299) return LinkFetch.Failed(status)
                return read(connection, url)
            } finally {
                connection.disconnect()
            }
        }
        return LinkFetch.Failed(0)
    }

    /** The address without a user name and password in it: nothing of the reader's is sent to a site. */
    private fun clean(url: URL): URL = if (url.userInfo == null) url else URL(url.protocol, url.host, url.port, url.file)

    /** Spaces and the characters a site writes into a Location header unescaped become percent codes. */
    private fun encode(location: String): String = buildString {
        for (c in location) append(if (c in " |\"<>^`{}\\" || c.code < 0x20) "%%%02X".format(c.code) else c.toString())
    }

    private fun read(connection: HttpURLConnection, url: URL): LinkFetch {
        val contentType = connection.contentType
        val kind = ReadAnything.linkKind(contentType, url.toString())
        if (kind == LinkKind.Unsupported) return LinkFetch.UnsupportedType
        val limit = if (kind == LinkKind.Html || kind == LinkKind.Text) ReadAnything.MAX_PAGE_BYTES else ReadAnything.MAX_FILE_BYTES
        val declared = connection.contentLengthLong
        if (declared > limit) return LinkFetch.TooLarge
        val out = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > limit) return LinkFetch.TooLarge
            }
        }
        val bytes = out.toByteArray()
        return when (kind) {
            LinkKind.Pdf -> LinkFetch.Fetched(ReadableDocument(stem(url) + ".pdf", bytes))
            LinkKind.Epub -> LinkFetch.Fetched(ReadableDocument(stem(url) + ".epub", bytes))
            LinkKind.Text -> ReadAnything.documentFromText(String(bytes, charsetOf(contentType, bytes))).let { it?.let(LinkFetch::Fetched) ?: LinkFetch.NoText }
            else -> {
                val article = extractArticle(String(bytes, charsetOf(contentType, bytes)), url.toString()) ?: return LinkFetch.NoText // time-capped inside
                LinkFetch.Fetched(ReadableDocument(ReadAnything.fileNameFor(article.title) + ".html", article.html.encodeToByteArray()))
            }
        }
    }

    /** The last path segment without its extension; the host when the path is empty. */
    private fun stem(url: URL): String {
        val last = url.path.trimEnd('/').substringAfterLast('/').let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
        return ReadAnything.fileNameFor(last.substringBeforeLast('.').ifBlank { url.host })
    }

    private fun charsetOf(contentType: String?, bytes: ByteArray): Charset {
        val named = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(contentType.orEmpty())?.groupValues?.get(1)
            ?: Regex("<meta[^>]+charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1))?.groupValues?.get(1)
        return runCatching { Charset.forName(named ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)
    }

    companion object {
        /** A redirect stays on http or https and never goes from https down to http. */
        internal fun redirectAllowed(from: URL, to: URL): Boolean =
            (to.protocol == "http" || to.protocol == "https") && !(from.protocol == "https" && to.protocol == "http")

        private const val MAX_REDIRECTS = 5
        private const val TIMEOUT_MS = 15_000
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Parrot/1.0 Mobile"
    }
}
