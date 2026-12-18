package com.retro99.epub.implementation

import com.retro99.base.text.percentDecode
import com.retro99.epub.implementation.text.MarkupToken
import com.retro99.epub.implementation.text.scanMarkup
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.ZipFormatException
import kotlinx.coroutines.CancellationException

internal data class ManifestItem(
    val id: String,
    /** The resource's path inside the archive. */
    val path: String,
    val mediaType: String,
    val mediaOverlayId: String?,
    /** The item's `properties`, such as `nav` or `cover-image`. */
    val properties: List<String> = emptyList(),
)

/** The parts of an EPUB package document (OPF) that text and timing reading need. */
internal data class EpubPackage(
    val manifest: Map<String, ManifestItem>,
    /** Linear spine items in reading order, for text reading. */
    val readingOrder: List<ManifestItem>,
    /** Every spine item in order, `linear="no"` ones included, as EPUB CFIs count them. */
    val spine: List<ManifestItem>,
    /** The book's `media:duration`, when the package declares one. */
    val mediaDurationText: String?,
    /** The EPUB 3 navigation document's path, when the manifest names one. */
    val navPath: String? = null,
    /** The EPUB 2 NCX's path, when the manifest has one. */
    val ncxPath: String? = null,
    /**
     * Fixed layout as Readium 3.4.0 reads it (LayoutAdapter): EPUB 3 by `rendition:layout`
     * pre-paginated; an older EPUB by option `fixed-layout` exactly `true` in the first platform
     * block of Apple's display-options file (Kobo's when Apple's is not XML), `rendition:layout` ignored.
     */
    val fixedLayout: Boolean = false,
    /** The package document's path. */
    val packagePath: String = "",
    /** Every manifest `<item>` with an href, in order: duplicates and ones with no id kept. */
    val items: List<ManifestItem> = emptyList(),
    /** The `properties` of each [readingOrder] itemref, such as `page-spread-left`. */
    val readingOrderProperties: List<List<String>> = emptyList(),
    /** The book-wide `rendition:spread`, when the package gives one. */
    val spread: String? = null,
    /** The spine's `page-progression-direction`, when it has one. */
    val pageProgression: String? = null,
    /** The item id an EPUB 2 `<meta name="cover">` names. */
    val coverId: String? = null,
) {
    companion object {
        const val MAX_PACKAGE_BYTES = 10L * 1024 * 1024
        private const val NCX_TYPE = "application/x-dtbncx+xml"

        suspend fun read(archive: ZipArchive): EpubPackage {
            val container = archive.read("META-INF/container.xml", MAX_PACKAGE_BYTES)
                ?.decodeToString()
                ?: throw ZipFormatException("No META-INF/container.xml")
            var opfPath: String? = null
            scanMarkup(container) { token ->
                if (opfPath == null && token is MarkupToken.StartTag && token.name == "rootfile") {
                    opfPath = token.attributes["full-path"]
                }
            }
            val packagePath = opfPath ?: throw ZipFormatException("No rootfile")
            val opf = archive.read(packagePath, MAX_PACKAGE_BYTES)?.decodeToString()
                ?: throw ZipFormatException("Missing package document $packagePath")
            // As Readium: Apple's file, or Kobo's when Apple's is missing, unreadable or not XML.
            val displayOptions = DISPLAY_OPTIONS_PATHS.firstNotNullOfOrNull { path ->
                val bytes = try {
                    archive.read(path, MAX_PACKAGE_BYTES)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null // A broken display-options entry is no display options; the book still opens.
                }
                bytes?.decodeToString()?.let(::displayOptionsOf)
            }
            return parse(opf, packagePath, displayOptions)
        }

        private val DISPLAY_OPTIONS_PATHS = listOf(
            "META-INF/com.apple.ibooks.display-options.xml",
            "META-INF/com.kobobooks.display-options.xml",
        )

        fun parse(opf: String, packagePath: String, displayOptions: Map<String, String>? = null): EpubPackage {
            val manifest = LinkedHashMap<String, ManifestItem>()
            val items = mutableListOf<ManifestItem>()
            val spine = mutableListOf<String>()
            val linearSpine = mutableListOf<Pair<String, List<String>>>()
            var spread: String? = null
            var readingSpread = false
            var pageProgression: String? = null
            var spineSeen = false
            var coverId: String? = null
            var mediaDuration: String? = null
            var readingDuration = false
            var navPath: String? = null
            var ncxPath: String? = null
            var layout: String? = null
            var readingLayout = false
            var version: String? = null
            scanMarkup(opf) { token ->
                when (token) {
                    is MarkupToken.StartTag -> when (token.name) {
                        "package" -> if (version == null) version = token.attributes["version"]
                        "item" -> {
                            val id = token.attributes["id"]
                            val href = token.attributes["href"]
                            if (href != null) {
                                val path = resolvePath(packagePath, href)
                                val properties = token.attributes["properties"].orEmpty().split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
                                val item = ManifestItem(
                                    id = id.orEmpty(),
                                    path = path,
                                    mediaType = token.attributes["media-type"].orEmpty(),
                                    mediaOverlayId = token.attributes["media-overlay"],
                                    properties = properties,
                                )
                                items += item
                                if (id != null) {
                                    manifest[id] = item
                                    if (navPath == null && "nav" in properties) navPath = path
                                    if (ncxPath == null && token.attributes["media-type"] == NCX_TYPE) ncxPath = path
                                }
                            }
                        }
                        "spine" -> if (!spineSeen) {
                            spineSeen = true
                            pageProgression = token.attributes["page-progression-direction"]
                        }
                        "itemref" -> {
                            val idref = token.attributes["idref"]
                            if (idref != null) {
                                spine += idref
                                if (token.attributes["linear"] != "no") {
                                    linearSpine += idref to token.attributes["properties"].orEmpty().split(' ', '\t', '\n', '\r')
                                }
                            }
                        }
                        "meta" -> {
                            readingDuration = token.attributes["property"] == "media:duration" &&
                                token.attributes["refines"] == null && !token.selfClosing
                            readingLayout = token.attributes["property"] == "rendition:layout" &&
                                token.attributes["refines"] == null && !token.selfClosing
                            readingSpread = token.attributes["property"] == "rendition:spread" &&
                                token.attributes["refines"] == null && !token.selfClosing
                            if (coverId == null && token.attributes["name"] == "cover") coverId = token.attributes["content"]
                        }
                    }
                    is MarkupToken.Text -> if (readingDuration && mediaDuration == null) {
                        mediaDuration = token.text.trim()
                    } else if (readingLayout && layout == null) {
                        layout = token.text.trim()
                    } else if (readingSpread && spread == null) {
                        spread = token.text.trim()
                    }
                    is MarkupToken.EndTag -> if (token.name == "meta") {
                        readingDuration = false
                        readingLayout = false
                        readingSpread = false
                    }
                }
            }
            return EpubPackage(
                manifest = manifest,
                readingOrder = linearSpine.mapNotNull { (idref, _) -> manifest[idref] },
                spine = spine.mapNotNull { idref -> manifest[idref] },
                mediaDurationText = mediaDuration,
                navPath = navPath,
                ncxPath = ncxPath,
                // Readium takes a missing or unreadable version for an EPUB 2.
                fixedLayout = if ((version?.substringBefore('.')?.toIntOrNull() ?: 2) >= 3) {
                    layout == "pre-paginated"
                } else {
                    displayOptions?.get("fixed-layout") == "true"
                },
                packagePath = packagePath,
                items = items,
                readingOrderProperties = linearSpine.filter { (idref, _) -> idref in manifest }.map { (_, properties) -> properties },
                spread = spread,
                pageProgression = pageProgression,
                coverId = coverId,
            )
        }
    }
}

/**
 * Resolves [href] (URL-encoded, relative to [basePath]'s folder, maybe with a fragment) to a
 * path inside the archive. The fragment is dropped.
 */
internal fun resolvePath(basePath: String, href: String): String {
    val withoutFragment = percentDecode(href.substringBefore('#'))
    if (withoutFragment.startsWith("/")) return normalizePath(withoutFragment.removePrefix("/"))
    val folder = basePath.substringBeforeLast('/', missingDelimiterValue = "")
    val joined = if (folder.isEmpty()) withoutFragment else "$folder/$withoutFragment"
    return normalizePath(joined)
}

private fun normalizePath(path: String): String {
    val parts = ArrayDeque<String>()
    path.split('/').forEach { part ->
        when (part) {
            "", "." -> Unit
            ".." -> parts.removeLastOrNull()
            else -> parts.addLast(part)
        }
    }
    return parts.joinToString("/")
}
