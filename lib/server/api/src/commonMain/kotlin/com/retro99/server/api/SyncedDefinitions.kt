package com.retro99.server.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Small, secret-free definitions that travel in Parrot Cloud as one row each (sync-sources run, audit items 15, 17, 22, 24, 25),
 * so a new phone shows every source already set up. A row is named by [owns]; its value is a text this phone can [apply].
 * Passwords, tokens, API keys and custom headers are never part of a definition (owner decision for 1.0).
 */
interface SyncedDefinitions {
    /** Whether the portable row [name] is one of this kind's. */
    fun owns(name: String): Boolean

    /** The rows this phone holds now for the active profile: portable name -> value text. */
    suspend fun current(): Map<String, String>

    /** Portable values and any names this owner cannot safely answer for, read together. */
    suspend fun snapshot(): SyncedDefinitionSnapshot = SyncedDefinitionSnapshot(current())

    /** Withheld identities for sync preflight. Must be readable inside the profile's database session. */
    suspend fun withheldNamesForPush(): Set<String> = emptySet()

    /** Takes a pulled row into this phone; a null [value] is the row removed. The caller checked [accepts]. */
    suspend fun apply(name: String, value: String?)

    /**
     * [apply], but only while this phone still holds [held] for the row (null: nothing), which is what the caller decided on.
     * False: it changed here meanwhile and nothing was written. An owner whose value is typed (a key) checks and writes in one step.
     * shortcut: this default applies unchecked; every owner that holds editable state overrides it (servers, favorites, Ask).
     */
    suspend fun applyIfHeld(name: String, value: String?, held: String?): Boolean {
        apply(name, value)
        return true
    }

    /** Whether the pulled row [name] is a value this build can take. */
    fun accepts(name: String, value: String): Boolean

    /**
     * Whether this phone holds the row [name] now, after an [apply]: a row it left alone (a local-only value, an id that is no book here)
     * is not held, so it is never answered with a removal of the account's row.
     */
    suspend fun holds(name: String): Boolean = name in current()

    /** Whether a pulled row this phone could not take yet (its book is not here) is applied again when the library changes. */
    val waitsForBook: Boolean get() = false
}

data class SyncedDefinitionSnapshot(
    val values: Map<String, String>,
    val withheld: Set<String> = emptySet(),
)

/** What one server type adds to its definition (Dropbox: the chosen folder) and does when a pulled definition arrives. */
interface SourceExtras {
    val type: ServerType

    /** The extra, secret-free part of [server]'s definition; null for none. */
    suspend fun read(server: ServerConfig): JsonObject?

    /** A pulled definition was added or updated on this phone as [server], [signedIn] false when no secret is stored here. */
    suspend fun adopted(server: ServerConfig, extras: JsonObject?, signedIn: Boolean)

    /** The owner verified [held] for an existing source. Check separately stored extras before running [saveServer]. */
    suspend fun adoptedIfHeld(
        server: ServerConfig,
        extras: JsonObject?,
        signedIn: Boolean,
        held: JsonObject?,
        saveServer: suspend () -> Boolean,
    ): Boolean {
        if (!saveServer()) return false
        adopted(server, extras, signedIn)
        return true
    }
}

/** A server or catalogue source as Parrot Cloud holds it. No password, token, header or sign-in name (an old row's `account` is read and ignored). */
@Serializable
data class SourceDefinition(
    val type: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val searchTemplate: String? = null,
    val listEntriesAreBooks: Boolean = false,
    val instanceIds: List<String> = emptyList(),
    val extras: JsonObject? = null,
    /** A catalogue account's user name, never its password. */
    val accountName: String? = null,
    /** True when the account was removed on the phone that pushed this row: an old build never sends it, so a row without a name only means "no news". */
    val accountNameRemoved: Boolean = false,
) {
    fun initialConfig(server: ServerConfig): ServerConfig = server.copy(
        enabled = enabled,
        listEntriesAreBooks = listEntriesAreBooks,
        accountName = if (server.type == ServerType.Opds) syncableAccountName(accountName) else null,
    )

    fun encode(): String = JSON.encodeToString(serializer(), this)

    /**
     * Whether every field of a pulled definition is a sane size and holds no control character. The row came from another phone or
     * from whoever controls the account, so nothing in it is trusted to be small or plain.
     * (A local address is per network and never in a definition; an old row that has one is read with it ignored.)
     */
    fun withinBounds(): Boolean =
        SyncedText.fits(type, 32) && SyncedText.fits(name, 200) && SyncedText.fits(url, 2048) &&
            (searchTemplate == null || SyncedText.fits(searchTemplate, 2048)) &&
            instanceIds.size <= 8 && instanceIds.all { SyncedText.fits(it, 200) } &&
            (extras == null || extras.toString().length <= 4096 && SyncedText.plain(extras))

    companion object {
        const val PREFIX = "src:"

        /** The one address a Dropbox source ever uses; a pulled row's address is never taken for it. */
        const val DROPBOX_URL = "https://content.dropboxapi.com"
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** The sign-in name as it may travel (an email address does, a token-shaped name never), or null. */
        fun syncableAccountName(name: String?): String? = name?.takeIf { it.isNotBlank() && SyncedText.fits(it, 200) && (isEmail(it) || '@' !in it && !tokenShaped(it)) }

        private val EMAIL = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
        private fun isEmail(name: String) = EMAIL.matches(name)

        /** Long, no spaces, and a letters-and-digits mix, a hex run, base64 padding or JWT dots: shaped like a key, not like a name. */
        private fun tokenShaped(name: String): Boolean =
            name.length >= 20 && name.none { it.isWhitespace() } && (
                name.any { it.isLetter() } && name.any { it.isDigit() } || name.all { it in "0123456789abcdefABCDEF" } ||
                    name.endsWith("=") || name.count { it == '.' } >= 2
                )

        fun decode(text: String): SourceDefinition? =
            runCatching { JSON.decodeFromString(serializer(), text) }.getOrNull()
                ?.takeIf { ServerType.fromIdentifier(it.type) != null && it.url.isNotBlank() }

        /** The portable row name: one server is one name on every phone (the address, or the Dropbox account), never a phone's own id. */
        fun nameOf(type: ServerType, baseUrl: String, instanceIds: List<String>): String {
            val identity = if (type == ServerType.Dropbox) instanceIds.firstOrNull() ?: baseUrl else canonicalUrl(baseUrl)
            return "$PREFIX${type.identifier}:${fnv(identity)}"
        }

        /**
         * The one spelling of a server's address, which names its row and is the address in it: scheme and host in lower case, no
         * written default port, the path as it is (`/Books` and `/books` are two servers) without trailing slashes; http and https
         * differ. Two phones that typed one server differently must send the same value, or each pushes its own over the other's
         * on every pass. Canonical of canonical is itself.
         */
        fun canonicalUrl(baseUrl: String): String {
            val typed = baseUrl.trim()
            val full = if ("://" in typed) typed else "https://$typed"
            val rest = full.substringAfter("://")
            val scheme = full.substringBefore("://").lowercase()
            val authority = rest.substringBefore('/')
            // An explicit default port is no port: https://host and https://host:443 are one server (as ServerAddress.sameServer has it).
            val defaultPort = when (scheme) { "https" -> ":443"; "http" -> ":80"; else -> null }
            val host = authority.lowercase().let { if (defaultPort != null) it.removeSuffix(defaultPort) else it }
            return "$scheme://$host" + rest.substring(authority.length).trimEnd('/')
        }

        /** Whether [url] is written with an `http://` or `https://` scheme (case aside): the only addresses a source may have in sync. */
        fun isWebAddress(url: String): Boolean = url.trim().substringBefore("://", "").let { it.equals("http", true) || it.equals("https", true) }

        private fun fnv(text: String): String {
            var hash = 0xcbf29ce484222325uL
            text.encodeToByteArray().forEach { hash = (hash xor (it.toULong() and 0xffuL)) * 0x100000001b3uL }
            return hash.toString(16).padStart(16, '0')
        }
    }
}

/** Checks on text that arrives in a pulled definition. */
object SyncedText {
    /** At most [max] characters and no control character. */
    fun fits(text: String, max: Int): Boolean = text.length <= max && text.none { it.isISOControl() }

    /** Every key and value of [element] is free of control characters. */
    fun plain(element: JsonElement): Boolean = when (element) {
        is JsonObject -> element.all { (key, value) -> fits(key, 200) && plain(value) }
        is JsonArray -> element.all(::plain)
        is JsonPrimitive -> element.content.none { it.isISOControl() }
    }
}
