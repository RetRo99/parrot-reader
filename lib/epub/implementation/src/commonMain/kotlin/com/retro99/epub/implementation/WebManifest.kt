package com.retro99.epub.implementation

import com.retro99.epub.implementation.text.MarkupElement
import com.retro99.epub.implementation.text.markupTree
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.ZipFormatException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * The Readium web publication manifest the web reader reads for an EPUB (book-import.mjs keeps
 * it in the book's cache), and the content type of each file of the book by its path. Hrefs are
 * spelled by [webPath] and [webLink]: positions.json and saved places carry them.
 */
internal object WebManifest {

    /** [seconds] reads the package's media:duration (a clock value). */
    suspend fun read(archive: ZipArchive, seconds: (String) -> Double?): JsonObject {
        val epub = EpubPackage.read(archive)
        val opf = archive.read(epub.packagePath, EpubPackage.MAX_PACKAGE_BYTES)?.decodeToString()
            ?: throw ZipFormatException("Missing package document ${epub.packagePath}")
        val nav = epub.navPath?.let { path -> archive.read(path, MAX_TEXT_ENTRY_BYTES)?.let { TocParser.navTree(it.decodeToString(), path) } }
        val toc = nav?.ifEmpty { null }
            ?: epub.ncxPath?.let { path -> archive.read(path, MAX_TEXT_ENTRY_BYTES)?.let { TocParser.ncxTree(it.decodeToString(), path) } }
            .orEmpty()
        return build(epub, opf, toc, seconds)
    }

    fun build(epub: EpubPackage, opf: String, toc: List<TocNode>, seconds: (String) -> Double?): JsonObject {
        val about = PackageMetadata.parse(opf)
        // shortcut: the book-wide layout only; a page that overrides it on its itemref is not read.
        // shortcut: a fixed-layout book imported on web before this keeps the reflowable manifest it
        // got then (a cache is reused as it is); deleting it and importing it again fixes it.
        val fixed = epub.fixedLayout
        val manifest = buildJsonObject {
            put("@context", "https://readium.org/webpub-manifest/context.jsonld")
            putJsonObject("metadata") {
                put("@type", "http://schema.org/Book")
                put("conformsTo", "https://readium.org/webpub-manifest/profiles/epub")
                put("title", about.title ?: "Untitled")
                putIfAny("author", about.author)
                put("language", about.language ?: "en")
                putIfAny("identifier", about.identifier)
                putIfAny("description", about.description)
                putIfAny("published", about.published)
                epub.mediaDurationText?.let(seconds)?.let { put("duration", it) }
                if (fixed) {
                    put("layout", "fixed")
                    // rendition:spread "portrait" is "both" to Readium; it reads metadata.spread for this.
                    mapOf("none" to "none", "landscape" to "landscape", "portrait" to "both", "both" to "both")[epub.spread]
                        ?.let { put("spread", it) }
                    // Right-to-left (manga). Only for fixed layout here: reflowable books keep what they had.
                    epub.pageProgression?.takeIf { it == "rtl" || it == "ltr" }?.let { put("readingProgression", it) }
                }
            }
            putJsonArray("links") {
                addJsonObject { put("rel", "self"); put("href", "manifest.json"); put("type", "application/webpub+json") }
                addJsonObject { put("href", "positions.json"); put("type", "application/vnd.readium.position-list+json") }
            }
            putJsonArray("readingOrder") {
                epub.readingOrder.forEachIndexed { index, item ->
                    addJsonObject {
                        put("href", webPath(item.path))
                        put("type", item.mediaType)
                        // The page's side in a spread, as Readium Kotlin's streamer reads it.
                        val properties = epub.readingOrderProperties.getOrNull(index).orEmpty()
                        val side = listOf("left", "right", "center").firstOrNull { side ->
                            "page-spread-$side" in properties || "rendition:page-spread-$side" in properties
                        }
                        if (fixed && side != null) putJsonObject("properties") { put("page", side) }
                    }
                }
            }
            putJsonArray("resources") {
                // Readium leaves a spine entry marked linear="no" out of the reading order
                // (readium-streamer 3.4.0 ResourceAdapter.kt:41); it stays a resource.
                epub.items.filter { item -> epub.readingOrder.none { it === item } }.forEach { item ->
                    addJsonObject {
                        put("href", webPath(item.path))
                        put("type", item.mediaType)
                        // EPUB 3 marks the cover on the item; EPUB 2 names the item in a meta called "cover".
                        if ("cover-image" in item.properties || (epub.coverId != null && item.id == epub.coverId)) put("rel", "cover")
                    }
                }
            }
            put("toc", tocJson(toc))
        }
        // The last item listing a path gives its type, as the import has always served it.
        val types = buildJsonObject { epub.items.associate { it.path to it.mediaType }.forEach { (path, type) -> put(path, type) } }
        return buildJsonObject {
            put("manifest", manifest)
            put("types", types)
        }
    }

    private fun tocJson(entries: List<TocNode>): JsonArray = buildJsonArray {
        entries.forEach { entry ->
            addJsonObject {
                put("href", entry.href)
                put("title", entry.title)
                entry.children?.let { put("children", tocJson(it)) }
            }
        }
    }

    private fun JsonObjectBuilder.putIfAny(key: String, value: String?) {
        if (value != null) put(key, value)
    }
}

/** The package's metadata the web manifest carries, picked as Readium Kotlin 3.4.0 picks them where named. */
internal class PackageMetadata(
    val title: String?,
    val author: String?,
    val language: String?,
    val identifier: String?,
    val description: String?,
    val published: String?,
) {
    companion object {
        fun parse(opf: String): PackageMetadata {
            val document = markupTree(opf)
            val metadata = document.all("metadata").firstOrNull()
            val all = { name: String -> metadata?.all(name).orEmpty() }
            val first = { name: String -> all(name).firstOrNull()?.text?.trim()?.ifEmpty { null } }
            // A refining meta's value (`<meta refines="#id" property="...">`), the first one.
            val metas = all("meta")
            fun refined(element: MarkupElement, property: String): String? {
                val id = element.attributes["id"] ?: return null
                return metas.firstOrNull { it.attributes["refines"]?.removePrefix("#") == id && it.attributes["property"] == property }
                    ?.text?.trim()?.ifEmpty { null }
            }
            val unique = document.all("package").firstOrNull()?.attributes?.get("unique-identifier")
            val identifiers = all("identifier")
            return PackageMetadata(
                // Readium: the title whose title-type is main, else the first (MetadataAdapter TitleAdapter).
                title = all("title").filter { it.text.isNotBlank() }
                    .let { titles -> titles.firstOrNull { refined(it, "title-type") == "main" } ?: titles.firstOrNull() }
                    ?.text?.trim(),
                // Readium's first author: every dc:creator is one, whatever its role, and a
                // dc:contributor whose role is aut (MetadataAdapter toContributor).
                author = authors(metadata, ::refined).firstOrNull(),
                language = first("language"),
                // The dc:identifier the package names as its unique-identifier, else the first.
                identifier = ((unique?.let { id -> identifiers.firstOrNull { it.attributes["id"] == id } }) ?: identifiers.firstOrNull())
                    ?.text?.trim()?.ifEmpty { null },
                description = first("description"),
                published = published(all("date")),
            )
        }

        private fun authors(metadata: MarkupElement?, refined: (MarkupElement, String) -> String?): List<String> =
            metadata?.allOf(setOf("creator", "contributor")).orEmpty()
                .filter { it.name == "creator" || role(it, refined) == "aut" }
                .mapNotNull { it.text.trim().ifEmpty { null } }

        private fun role(element: MarkupElement, refined: (MarkupElement, String) -> String?): String? =
            element.attributes.entries.firstOrNull { it.key.substringAfter(':') == "role" && ':' in it.key }?.value
                ?: refined(element, "role")

        private fun MarkupElement.allOf(names: Set<String>): List<MarkupElement> = children.filterIsInstance<MarkupElement>().flatMap { child ->
            (if (child.name in names) listOf(child) else emptyList()) + child.allOf(names)
        }

        private val dayOnly = Regex("""\d{4}(-\d{2}(-\d{2})?)?""")

        /**
         * The publication date as the phones store it (Readium Kotlin's Instant, printed by
         * kotlinx-datetime): "1813-01-28T00:00:00Z". EPUB 2 may give several dates; the one marked
         * opf:event="publication" or else one with no event. Null when it is not a date.
         * shortcut: a year or year-month alone is taken as its first day; Readium may drop those.
         * shortcut: a date and time with no offset is taken as UTC (the browser took its own zone).
         */
        @OptIn(ExperimentalTime::class)
        private fun published(dates: List<MarkupElement>): String? {
            val event = { element: MarkupElement -> element.attributes.entries.firstOrNull { it.key.substringAfter(':') == "event" && ':' in it.key }?.value }
            val date = (dates.firstOrNull { event(it) == "publication" } ?: dates.firstOrNull { event(it).isNullOrEmpty() })
                ?.text?.trim()?.ifEmpty { null } ?: return null
            val day = if (dayOnly.matches(date)) date + "-01-01".substring(date.length - 4) + "T00:00:00Z" else date
            val zoned = if (Regex(""".*T[\d:.]+""").matches(day)) day + "Z" else day
            return runCatching { Instant.parse(zoned).toString() }.getOrNull()
        }
    }
}

private const val PATH_KEEP = "-_.!~*'()"

/** A zip path as an address spells it, each segment as JavaScript's encodeURIComponent: canonical() in book-files.mjs. */
internal fun webPath(path: String): String = path.split('/').joinToString("/") { segment ->
    buildString {
        segment.encodeToByteArray().forEach { byte ->
            val char = (byte.toInt() and 0xFF).toChar()
            if (char.isAsciiLetterOrDigit() || char in PATH_KEEP) append(char) else append('%').append(hex(byte))
        }
    }
}

/**
 * A link written in the file [from] as the manifest spells it: the zip path it points at by
 * [webPath], then its fragment as a URL keeps it. An empty link points at [from] itself.
 */
internal fun webLink(from: String, href: String): String {
    val path = if (href.substringBefore('#').isEmpty()) from else resolvePath(from, href)
    val fragment = href.substringAfter('#', "")
    return webPath(path) + if (fragment.isEmpty()) "" else "#" + buildString {
        // The URL fragment percent-encode set: controls, space, " < > ` and all beyond ASCII.
        fragment.encodeToByteArray().forEach { byte ->
            val code = byte.toInt() and 0xFF
            if (code <= 0x20 || code >= 0x7F || code.toChar() in "\"<>`") append('%').append(hex(byte)) else append(code.toChar())
        }
    }
}

private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

private fun hex(byte: Byte): String = (byte.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
