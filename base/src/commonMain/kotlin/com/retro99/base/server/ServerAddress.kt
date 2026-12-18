package com.retro99.base.server

import io.ktor.http.Url

/**
 * Turns what the user typed into a full server URL, and back into a short host to display.
 * The one address check for Login and Settings > Servers.
 */
object ServerAddress {
    private const val HTTPS = "https://"
    private const val HTTP = "http://"

    /**
     * Adds `https://` when no scheme was typed, keeps a typed `http://` and strips trailing
     * slashes. Returns an empty string when there is no address yet.
     */
    fun normalize(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.equals(HTTPS, ignoreCase = true) || trimmed.equals(HTTP, ignoreCase = true)) {
            return ""
        }
        val withScheme = if (trimmed.contains("://")) trimmed else HTTPS + trimmed
        return withScheme.trimEnd('/')
    }

    /**
     * The URL of [path] on the server at [baseUrl], keeping any path in the base
     * (`https://host/abs` + `/api/x` is `https://host/abs/api/x`). The one join for server URLs.
     */
    fun serverUrl(baseUrl: String, path: String): String {
        // A query or fragment in the base stays after the joined path, as URLBuilder kept it.
        val cut = baseUrl.indexOfAny(charArrayOf('?', '#')).takeIf { it >= 0 } ?: baseUrl.length
        return baseUrl.substring(0, cut).trimEnd('/') + "/" + path.trimStart('/') + baseUrl.substring(cut)
    }

    /**
     * Same scheme, host and port: scheme and host ignore case, a default port equals none.
     * The one rule for "may this server's token go to that address". False when either is unreadable.
     */
    fun sameOrigin(first: String, second: String): Boolean {
        val a = parse(first) ?: return false
        val b = parse(second) ?: return false
        return a.protocol.name.equals(b.protocol.name, ignoreCase = true) && a.host.equals(b.host, ignoreCase = true) && a.port == b.port
    }

    /** The same server entry: [sameOrigin], and the same path (trailing slashes do not count) and query. */
    fun sameServer(first: String, second: String): Boolean {
        val a = parse(first)
        val b = parse(second)
        if (a == null || b == null) return first.trim().trimEnd('/') == second.trim().trimEnd('/')
        return sameOrigin(first, second) && a.encodedPath.trimEnd('/') == b.encodedPath.trimEnd('/') && a.encodedQuery == b.encodedQuery
    }

    /** The host the transport will connect to (it parses with the same Ktor [Url]), or null when [url] is not readable. Text after a `#` or `?` or before an `@` is never the host. */
    fun host(url: String): String? =
        // Ktor reads "books.example.com" as a path on localhost: only an absolute http(s) address has a host.
        if (url.trim().substringBefore("://", "").lowercase() in setOf("http", "https")) parse(url)?.host?.lowercase()?.takeIf { it.isNotEmpty() } else null

    private fun parse(url: String): Url? = try {
        Url(url.trim())
    } catch (_: Exception) { // Ktor's URLParserException is an IllegalStateException
        null
    }

    /**
     * The `http://` address to try when a host typed without a scheme got no answer over
     * `https://`. Null when the user typed a scheme (theirs is kept) or nothing.
     */
    fun httpFallback(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty() || trimmed.contains("://")) return null
        return (HTTP + trimmed).trimEnd('/')
    }

    /**
     * `books.example.com:8001` for `https://books.example.com:8001/path`. Keeps
     * `http://` so an unencrypted server is never shown like a secure one.
     */
    fun displayHost(url: String): String {
        val authority = authority(url)
        return if (isInsecure(url)) HTTP + authority else authority
    }

    /** True for plain `http://` addresses, which send credentials unencrypted. */
    fun isInsecure(url: String): Boolean = url.trim().startsWith(HTTP, ignoreCase = true)

    /** Host and port, without scheme, path, query or fragment. */
    fun authority(url: String): String {
        return url.trim()
            .substringAfter("://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
    }

    /**
     * Whether an address is shaped like it carries a secret and so must never go to Parrot Cloud: a user name or password (any `@`, even after a `/` in the password), a query
     * or fragment (where a key often rides), or a path segment that looks like a token (`/opds/<token>/`): 16 characters or more
     * holding both letters and digits, or any `=` or `%`. `/audiobookshelf/api`, `/opds/v1.2/catalog` and `/library/books-2024` are not.
     * shortcut: a long plain name with a number in it (`/my-audiobooks-2024`) counts as a token and stays on the phone; an allow-list would need the person to say so.
     */
    fun holdsSecret(url: String): Boolean {
        val rest = url.substringAfter("://", url)
        if ('@' in url || '?' in url || '#' in url) return true
        return rest.substringAfter('/', "").split('/').any(::looksLikeToken)
    }

    private val PLAIN_AUTHORITY = Regex("([A-Za-z0-9.-]+|\\[[0-9A-Fa-f:.]+\\])(:[0-9]+)?")

    /**
     * The address as it may travel to Parrot Cloud, or null when the source must stay on the phone. Only `scheme://host[:port]/path` ever travels: the query and the
     * fragment are cut (nobody can tell which value is a secret), and the source is not synced at all when a secret could sit outside the path: an `@` anywhere after the
     * scheme, an authority that is not a plain host (letters, digits, `-`, `.`, or a bracketed IPv6) with a numeric port, a path segment that [looksLikeToken], or a Nextcloud `dav/files/<name>` path (the sign-in name; [allowAccountPath] lifts that one rule, to recognise a row an older build put on the account).
     * shortcut: a short token in the path (`/opds/abc123`, QA-BUG-1092) still syncs; only a person naming it can say it is one.
     */
    fun syncable(url: String, allowAccountPath: Boolean = false): String? {
        val trimmed = url.trim()
        val scheme = trimmed.substringBefore("://", "")
        val rest = trimmed.substringAfter("://", "")
        if (!scheme.equals("http", true) && !scheme.equals("https", true) || '@' in rest) return null
        val base = rest.substringBefore('?').substringBefore('#')
        val authority = base.substringBefore('/')
        val segments = base.substringAfter('/', "").split('/')
        if (!PLAIN_AUTHORITY.matches(authority) || segments.any(::looksLikeToken) || !allowAccountPath && namesAccount(segments)) return null
        return "$scheme://$base"
    }

    /** Nextcloud and ownCloud WebDAV: `.../dav/files/<user>` puts the sign-in name in the path (QA-BUG-0652); `/dav/files` alone has none. */
    private fun namesAccount(segments: List<String>): Boolean =
        segments.windowed(3).any { (dav, kind, user) -> dav.equals("dav", true) && kind.lowercase() in ACCOUNT_DAV_KINDS && user.isNotEmpty() }

    private val ACCOUNT_DAV_KINDS = setOf("files", "uploads", "trashbin", "versions")

    private fun looksLikeToken(segment: String): Boolean =
        '=' in segment || '%' in segment || segment.length >= 16 && (segment.any { it.isLetter() } && segment.any { it.isDigit() } || segment.all { it in "0123456789abcdefABCDEF" })

    fun isValid(url: String): Boolean {
        val trimmedUrl = url.trim()
        val schemeSeparator = trimmedUrl.indexOf("://")
        if (schemeSeparator <= 0) return false

        val scheme = trimmedUrl.substring(0, schemeSeparator).lowercase()
        if (scheme != "http" && scheme != "https") return false

        val authority = authority(trimmedUrl)
        if (authority.isBlank() || authority.any { it.isWhitespace() }) return false

        val host = when {
            authority.startsWith('[') -> authority.substringAfter('[').substringBefore(']')
            authority.count { char -> char == ':' } == 1 -> authority.substringBefore(':')
            else -> authority
        }

        return host.isNotBlank()
    }
}
