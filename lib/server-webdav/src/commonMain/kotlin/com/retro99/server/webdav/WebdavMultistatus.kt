package com.retro99.server.webdav

import com.retro99.opds.api.model.OpdsBudgets
import nl.adaptivity.xmlutil.EventType
import nl.adaptivity.xmlutil.xmlStreaming

/** One `response` of a PROPFIND answer: a file or a folder, as the server wrote it. */
internal data class WebdavEntry(
    /** As the server sent it: an absolute path or an absolute URL, still percent-encoded. */
    val href: String,
    val isCollection: Boolean,
    val displayName: String?,
    val size: Long?,
    val contentType: String?,
    val modified: String?,
)

internal sealed interface WebdavParse {
    data class Parsed(val entries: List<WebdavEntry>) : WebdavParse

    /** Well-formed XML that is not a WebDAV multistatus (an HTML page, an error document). */
    data object NotMultistatus : WebdavParse

    /** Not XML, cut off, or nested deeper than any real listing. */
    data object Malformed : WebdavParse

    /** The answer carried a DOCTYPE: nothing in it is read, so no entity can be expanded. */
    data object DoctypeRejected : WebdavParse

    data object TooManyEntries : WebdavParse
}

/**
 * Reads a WebDAV `207 Multi-Status` body with a bounded walker: a DOCTYPE ends the read before
 * any entity text is produced (the same rule as the OPDS parser), nesting is capped, and a folder
 * of more than [OpdsBudgets.MAX_WEBDAV_ENTRIES_PER_RESPONSE] entries that [keep] accepts is refused instead of held. Names are
 * matched by local name, so `D:`, `d:` and an unprefixed `DAV:` default namespace all read the same.
 * Properties count only from a `propstat` whose status is 2xx (or that has none).
 */
internal fun parseMultistatus(body: String, keep: (WebdavEntry) -> Boolean = { true }): WebdavParse {
    val entries = mutableListOf<WebdavEntry>()
    val reader = try {
        xmlStreaming.newReader(body, false)
    } catch (error: Exception) {
        return if (error.message.orEmpty().contains("doctype", ignoreCase = true)) WebdavParse.DoctypeRejected else WebdavParse.Malformed
    }
    try {
        val path = ArrayList<String>()
        var sawRoot = false
        var text = StringBuilder()
        var href: String? = null
        var responseStatusOk = true
        var collection = false
        var displayName: String? = null
        var size: Long? = null
        var contentType: String? = null
        var modified: String? = null
        // One propstat's properties are kept only when its status says they are real.
        var pDisplayName: String? = null
        var pSize: Long? = null
        var pType: String? = null
        var pModified: String? = null
        var pCollection = false
        var pStatusOk = true
        while (reader.hasNext()) {
            when (reader.next()) {
                EventType.DOCDECL -> return WebdavParse.DoctypeRejected
                EventType.START_ELEMENT -> {
                    val name = reader.localName.lowercase()
                    if (!sawRoot) {
                        if (name != "multistatus") return WebdavParse.NotMultistatus
                        sawRoot = true
                    }
                    path += name
                    if (path.size > OpdsBudgets.MAX_NESTING_DEPTH) return WebdavParse.Malformed
                    text = StringBuilder()
                    when {
                        name == "response" && path.size == 2 -> {
                            href = null; responseStatusOk = true; collection = false
                            displayName = null; size = null; contentType = null; modified = null
                        }
                        name == "propstat" -> {
                            pDisplayName = null; pSize = null; pType = null; pModified = null; pCollection = false; pStatusOk = true
                        }
                        name == "collection" && "resourcetype" in path -> pCollection = true
                    }
                }
                EventType.TEXT, EventType.CDSECT, EventType.ENTITY_REF -> text.append(reader.text)
                EventType.END_ELEMENT -> {
                    val name = path.lastOrNull() ?: return WebdavParse.Malformed
                    val value = text.toString().trim()
                    val parent = path.getOrNull(path.size - 2)
                    when (name) {
                        "href" -> if (parent == "response" && path.size == 3) href = value
                        "displayname" -> if (parent == "prop") pDisplayName = value.takeIf { it.isNotEmpty() }
                        "getcontentlength" -> if (parent == "prop") pSize = value.toLongOrNull()?.takeIf { it >= 0 }
                        "getcontenttype" -> if (parent == "prop") pType = value.takeIf { it.isNotEmpty() }
                        "getlastmodified" -> if (parent == "prop") pModified = value.takeIf { it.isNotEmpty() }
                        "status" -> {
                            val ok = statusIsSuccess(value)
                            if (parent == "propstat") pStatusOk = ok else if (parent == "response") responseStatusOk = ok
                        }
                        "propstat" -> if (pStatusOk) {
                            displayName = displayName ?: pDisplayName
                            size = size ?: pSize
                            contentType = contentType ?: pType
                            modified = modified ?: pModified
                            collection = collection || pCollection
                        }
                        "response" -> if (path.size == 2) {
                            val h = href
                            val entry = if (h != null && h.isNotEmpty() && responseStatusOk) WebdavEntry(h, collection, displayName, size, contentType, modified) else null
                            if (entry != null && keep(entry)) {
                                if (entries.size >= OpdsBudgets.MAX_WEBDAV_ENTRIES_PER_RESPONSE) return WebdavParse.TooManyEntries
                                entries += entry
                            }
                        }
                    }
                    path.removeAt(path.lastIndex)
                    text = StringBuilder()
                }
                else -> {}
            }
        }
        return if (sawRoot) WebdavParse.Parsed(entries) else WebdavParse.Malformed
    } catch (error: Exception) {
        return if (error.message.orEmpty().let { it.contains("doctype", true) || it.contains("document type", true) }) {
            WebdavParse.DoctypeRejected
        } else {
            WebdavParse.Malformed
        }
    }
}

/** "HTTP/1.1 200 OK" and its kin: any 2xx. */
private fun statusIsSuccess(line: String): Boolean {
    val code = line.split(' ').getOrNull(1)?.toIntOrNull() ?: return false
    return code in 200..299
}
