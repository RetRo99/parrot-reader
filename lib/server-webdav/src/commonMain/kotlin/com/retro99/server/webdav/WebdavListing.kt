package com.retro99.server.webdav

import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.ReaderCapabilities
import com.retro99.opds.api.OpdsUrlResolver
import com.retro99.server.api.*
import io.ktor.http.decodeURLPart

/** What kind of book file a WebDAV file name is, or null for a file Parrot cannot add (a picture, a document, an unknown extension). */
internal fun webdavMediaType(fileName: String): CatalogueMediaType? {
    val extension = fileName.substringAfterLast('.', "").lowercase()
    val (type, subtype) = when (extension) {
        "epub" -> if (BookKind.EPUB in ReaderCapabilities.readableKinds) "application" to "epub+zip" else return null
        "pdf" -> if (BookKind.PDF in ReaderCapabilities.readableKinds) "application" to "pdf" else return null
        "cbz" -> if (BookKind.COMIC in ReaderCapabilities.readableKinds) "application" to "vnd.comicbook+zip" else return null
        "m4b", "m4a" -> if (ReaderCapabilities.importsAudiobooks) "audio" to "mp4" else return null
        "mp3" -> if (ReaderCapabilities.importsAudiobooks) "audio" to "mpeg" else return null
        "ogg", "oga", "opus" -> if (ReaderCapabilities.importsAudiobooks) "audio" to "ogg" else return null
        "flac" -> if (ReaderCapabilities.importsAudiobooks) "audio" to "flac" else return null
        else -> return null
    }
    return CatalogueMediaType(type, subtype, emptyMap())
}

/** A folder, or a file Parrot can add: the entries a page lists. */
internal fun isListed(entry: WebdavEntry): Boolean = entry.isCollection || webdavMediaType(hrefName(entry)) != null

/** The last segment of an entry's href, percent-decoded. */
private fun hrefName(entry: WebdavEntry): String =
    entry.href.substringBefore('?').trimEnd('/').substringAfterLast('/').let { runCatching { it.decodeURLPart() }.getOrDefault(it) }

/** A file name Parrot reads as an ebook: a folder holding one of these is not an audiobook folder. */
private fun isEbookName(fileName: String): Boolean = fileName.substringAfterLast('.', "").lowercase() in setOf("epub", "pdf", "cbz")

/** One audio file of a folder, as the folder's audiobook plays it. */
internal class WebdavTrack(val url: String, val name: String, val size: Long?, val mediaType: CatalogueMediaType)

/** Names in the order a person reads them: case ignored, digit runs by value ("Chapter 2" before "Chapter 10"). */
internal fun naturalNameCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        if (a[i].isDigit() && b[j].isDigit()) {
            var ie = i; while (ie < a.length && a[ie].isDigit()) ie++
            var je = j; while (je < b.length && b[je].isDigit()) je++
            val x = a.substring(i, ie).trimStart('0')
            val y = b.substring(j, je).trimStart('0')
            val byValue = if (x.length != y.length) x.length.compareTo(y.length) else x.compareTo(y)
            if (byValue != 0) return byValue
            i = ie; j = je
        } else {
            val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
            if (c != 0) return c
            i++; j++
        }
    }
    return (a.length - i).compareTo(b.length - j)
}

/**
 * A PROPFIND listing as a catalogue page: sub-folders are navigation entries, book files are
 * downloadable publications. The folder itself, entries on another host and files Parrot cannot
 * add are left out. Folders come first, then files, each in name order.
 *
 * A folder whose own files include two or more audio tracks, none of them an .m4b, and no ebook is one audiobook: its tracks are
 * replaced by one publication named after the folder, whose address is the folder's. The tracks are listed
 * again when it is downloaded ([tracks]).
 */
internal class WebdavListingMapper(
    private val resolver: OpdsUrlResolver,
    private val target: (String) -> CatalogueTarget,
) {
    /**
     * The audio files of the folder [requestUrl] in play order (natural name order), with the same filters as [map]:
     * the folder itself, other hosts and folders are not tracks.
     */
    fun tracks(requestUrl: String, entries: List<WebdavEntry>): List<WebdavTrack> {
        val here = comparable(requestUrl)
        val found = mutableListOf<WebdavTrack>()
        for (entry in entries) {
            if (entry.isCollection) continue
            val resolved = try { resolver.resolve(requestUrl, entry.href.replace("#", "%23").replace("?", "%3F")) } catch (_: Exception) { continue }
            if (!sameOrigin(resolved, requestUrl) || comparable(resolved) == here) continue
            val name = nameOf(resolved)
            val mediaType = webdavMediaType(name)?.takeIf { it.type == "audio" } ?: continue
            found += WebdavTrack(resolved.substringBefore('#'), name, entry.size, mediaType)
        }
        return found.sortedWith(Comparator<WebdavTrack> { x, y -> naturalNameCompare(x.name, y.name) }.thenBy { it.name })
    }

    /** The page of the server's own address is titled with the server's name; any other folder with its own. */
    fun map(requestUrl: String, serverName: String, isRoot: Boolean, entries: List<WebdavEntry>, status: CatalogueFetchStatus): CatalogueFeedDocument {
        val here = comparable(requestUrl)
        var title: String? = null
        val folders = mutableListOf<Pair<String, CataloguePublication>>()
        val files = mutableListOf<Pair<String, CataloguePublication>>()
        for (entry in entries) {
            // An href is a path: a raw # or ? in it is part of the name, not a fragment or a query.
            val resolved = try { resolver.resolve(requestUrl, entry.href.replace("#", "%23").replace("?", "%3F")) } catch (_: Exception) { continue }
            if (!sameOrigin(resolved, requestUrl)) continue
            val name = nameOf(resolved)
            if (comparable(resolved) == here) {
                title = entry.displayName?.takeIf { it.isNotBlank() } ?: name.takeIf { it.isNotBlank() }
                continue
            }
            if (name.isBlank()) continue
            if (entry.isCollection) {
                val url = resolved.substringBefore('#').let { if (it.endsWith("/")) it else "$it/" }
                folders += name to folder(url, name, requestUrl)
            } else {
                val mediaType = webdavMediaType(name) ?: continue
                files += name to file(resolved.substringBefore('#'), name.substringBeforeLast('.'), mediaType, entry.size, requestUrl)
            }
        }
        val order = Comparator<Pair<String, CataloguePublication>> { x, y -> naturalNameCompare(x.first, y.first) }.thenBy { it.first }
        val tracks = tracks(requestUrl, entries)
        // An .m4b is a whole audiobook already: a folder of them (an author's) is a shelf, not one book.
        val isAudiobook = tracks.size >= 2 && tracks.none { it.name.endsWith(".m4b", ignoreCase = true) } &&
            entries.none { !it.isCollection && isEbookName(hrefName(it)) }
        // A server may leave the folder's own response out: its address then names the page.
        val pageTitle = if (isRoot) serverName else title ?: nameOf(requestUrl).takeIf { it.isNotBlank() } ?: serverName
        if (isAudiobook) {
            val trackUrls = tracks.map { it.url }.toSet()
            files.removeAll { (_, publication) -> publication.identity.value in trackUrls }
            val folderUrl = requestUrl.substringBefore('#').substringBefore('?').let { if (it.endsWith("/")) it else "$it/" }
            val size = tracks.map { it.size }.takeIf { sizes -> sizes.all { it != null } }?.sumOf { it!! }
            files += pageTitle to file(folderUrl, pageTitle, tracks.first().mediaType, size, requestUrl)
        }
        return CatalogueFeedDocument(
            metadata = CatalogueFeedMetadata(text(pageTitle), null, null, emptyList(), null, null, null),
            navigation = folders.sortedWith(order).map { it.second },
            publications = files.sortedWith(order).map { it.second },
            groups = emptyList(),
            facets = emptyList(),
            pagination = CataloguePagination(null, null, null, null),
            search = null,
            up = emptyList(),
            responseUrl = requestUrl,
            self = null,
            referencedBy = null,
            warnings = emptyList(),
            fetchStatus = status,
            context = target(requestUrl),
        )
    }

    private fun text(value: String) = CatalogueText(mapOf("und" to value))

    private fun folder(url: String, name: String, base: String): CataloguePublication {
        val link = CatalogueLink(url, url, false, base, listOf("subsection"), CatalogueMediaType("application", "atom+xml", emptyMap()), null, null, null, null, emptyMap(), target(url))
        return publication(url, name, listOf(link), emptyList(), CatalogueAcquisitionAction.NotAvailable(CatalogueUnavailableReason.UnsupportedFormat))
    }

    private fun file(url: String, title: String, mediaType: CatalogueMediaType, size: Long?, base: String): CataloguePublication {
        val link = CatalogueLink(url, url, false, base, listOf("http://opds-spec.org/acquisition"), mediaType, null, size, null, null, emptyMap(), null)
        val action = CatalogueAcquisitionAction.Download(link)
        return publication(url, title, listOf(link), listOf(CatalogueFileChoice(link, action, isOpenable = true)), action)
    }

    private fun publication(
        identity: String,
        title: String,
        links: List<CatalogueLink>,
        choices: List<CatalogueFileChoice>,
        action: CatalogueAcquisitionAction,
    ) = CataloguePublication(
        identity = CatalogueIdentity(identity, CatalogueIdentity.Scope.Nominal),
        title = text(title), updated = null, authors = emptyList(), otherContributors = emptyList(), languages = emptyList(),
        summary = null, content = null, rights = null, publisher = null, published = null, year = null,
        identifiers = emptyList(), images = emptyList(), links = links, editionLabel = null, seller = null, lender = null,
        acquisitionChoices = choices, acquisitionAction = action, acquisitionProviderName = null, unsupportedMediaType = null,
    )

    private companion object {
        /** The last path segment, percent-decoded: the folder's or file's own name. */
        fun nameOf(url: String): String =
            pathOf(url).trimEnd('/').substringAfterLast('/').let { runCatching { it.decodeURLPart() }.getOrDefault(it) }

        fun pathOf(url: String): String = url.substringAfter("://").substringAfter('/', "").substringBefore('?').substringBefore('#')

        /** The address with no trailing slash, no query and no fragment, for telling a folder from the entry that is the page itself. */
        fun comparable(url: String): String {
            val origin = url.substringBefore("://").lowercase() + "://" + url.substringAfter("://").substringBefore('/').lowercase()
            val path = pathOf(url).trimEnd('/').let { runCatching { it.decodeURLPart() }.getOrDefault(it) }
            return "$origin/$path"
        }
    }
}
