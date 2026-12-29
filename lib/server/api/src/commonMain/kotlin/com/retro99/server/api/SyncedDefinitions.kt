package com.retro99.server.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString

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

    /**
     * The rows of this kind the account holds now with a revision (a push of this phone was accepted, or the row came from the account): a
     * setup of this phone that is one of them is no longer new, so a row of another phone for its address no longer attaches to it.
     * Only an accepted push ends "new": a push that failed leaves it. [values] holds what the account has for each name, so an owner can tell
     * its own edit confirmed (the row equals it) from another phone's row that was pulled.
     */
    suspend fun pushAccepted(names: Set<String>, values: Map<String, String> = emptyMap()) = Unit

    /**
     * The server accepted these rows exactly as this phone pushed them (name -> value sent), whether or not it sent a revision back.
     * It is the one word of the account that ends an unconfirmed edit of this phone's own row, and only when every synced value equals
     * what this phone holds now; a later edit differs and keeps its mark. Nothing here may be inferred from local rows or the outbox.
     */
    suspend fun pushConfirmed(values: Map<String, String>) = Unit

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

/**
 * A server or catalogue source as Parrot Cloud holds it. No password, token, header or sign-in name (an old row's `account` is read and ignored),
 * and no address: the row's name is a fingerprint of the address, [url] is empty except for Dropbox (its one fixed public address) and
 * an older build's row that still holds one is read with it ignored (server-fingerprint-sync).
 */
@Serializable
data class SourceDefinition(
    val type: String,
    val name: String,
    val url: String = "",
    val enabled: Boolean = true,
    val searchTemplate: String? = null,
    val listEntriesAreBooks: Boolean = false,
    val instanceIds: List<String> = emptyList(),
    val extras: JsonObject? = null,
    /** A catalogue account's user name, never its password. */
    val accountName: String? = null,
    /** True when the account was removed on the phone that pushed this row: an old build never sends it, so a row without a name only means "no news". */
    val accountNameRemoved: Boolean = false,
    /** The fingerprint of this source's address now (the row's name is a stable id, not the address): how a phone with the same address finds the row. */
    val fp: String? = null,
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
            instanceIds.size <= 8 && instanceIds.all { SyncedText.fits(it, 200) } && (fp == null || isFingerprint(fp)) &&
            (extras == null || extras.toString().length <= 4096 && SyncedText.plain(extras))

    companion object {
        const val PREFIX = "src:"

        /** How many hex digits of the keyed hash stand for an address (16 bytes). */
        const val FINGERPRINT_DIGITS = 32

        /** A row id as the name of a row ends: 32 digits, or the 16 an earlier build wrote. */
        private val FINGERPRINT = Regex("[0-9a-f]{$FINGERPRINT_DIGITS}|[0-9a-f]{16}")

        /** Whether [text] is a row id or fingerprint as [fingerprintOf] and [RowIds] write them (or the 16 digits of an old row). */
        fun isFingerprint(text: String): Boolean = FINGERPRINT.matches(text)

        /** The one address a Dropbox source ever uses; a pulled row's address is never taken for it. */
        const val DROPBOX_URL = "https://content.dropboxapi.com"
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /** The sign-in name as it may travel (a plain user name; never an e-mail address, which is personal data, nor a token-shaped name), or null. */
        fun syncableAccountName(name: String?): String? = name?.takeIf { it.isNotBlank() && SyncedText.fits(it, 200) && '@' !in it && !tokenShaped(it) }

        /** Long, no spaces, and a letters-and-digits mix, a hex run, base64 padding or JWT dots: shaped like a key, not like a name. */
        private fun tokenShaped(name: String): Boolean =
            name.length >= 20 && name.none { it.isWhitespace() } && (
                name.any { it.isLetter() } && name.any { it.isDigit() } || name.all { it in "0123456789abcdefABCDEF" } ||
                    name.endsWith("=") || name.count { it == '.' } >= 2
                )

        fun decode(text: String): SourceDefinition? =
            runCatching { JSON.decodeFromString(serializer(), text) }.getOrNull()
                ?.takeIf { ServerType.fromIdentifier(it.type) != null }

        /** The row name of the row id [id] (a source keeps its id when its address changes). */
        fun rowName(type: ServerType, id: String): String = "$PREFIX${type.identifier}:$id"

        /**
         * The portable row name a setup has when it never got its own row id: one server is one name on every phone (the address, or the
         * Dropbox account), never a phone's own id. An old row on an account is named this way and keeps that name for good.
         */
        fun nameOf(type: ServerType, baseUrl: String, instanceIds: List<String>, salt: ByteArray): String {
            val fingerprint = if (type == ServerType.Dropbox) fingerprintOfText(instanceIds.firstOrNull() ?: baseUrl, salt) else fingerprintOf(baseUrl, salt)
            return "$PREFIX${type.identifier}:$fingerprint"
        }

        /**
         * The 32 hex digits that stand for an address in a row name (a source, the Ask service, the speech endpoint) so the address itself
         * never leaves the phone: HMAC-SHA256 of the [canonicalUrl] keyed with the account's secret [salt] (one salt per account, the
         * same on every phone), cut to 16 bytes. Two spellings of one address are one fingerprint; the same address in two accounts is
         * two, and a list of common addresses cannot be matched against the code without the salt.
         */
        fun fingerprintOf(baseUrl: String, salt: ByteArray): String = fingerprintOfText(canonicalUrl(baseUrl), salt)

        /**
         * A fingerprint [fp] a row named (its address moved on another phone), kept with a tag of the [salt] it was made under: the local
         * `movedTo` of a setup. [movedFp] gives it back only under that salt, so another account never pushes the old account's value.
         */
        fun markMoved(fp: String, salt: ByteArray): String = "${saltTag(salt)}:$fp"

        /**
         * The fingerprint kept by [markMoved] when it was made under [salt]; null for none, for another account's salt, and for a mark with no
         * tag at all (QA-BUG-3438): nothing says which account's salt made a bare fingerprint, so it is never followed and never tagged. The
         * next pull of its row writes the mark again, tagged (the row says what it is named by).
         */
        fun movedFp(mark: String?, salt: ByteArray): String? =
            mark?.takeIf { ':' in it && it.startsWith(saltTag(salt) + ":") }?.substringAfter(':')

        private fun saltTag(salt: ByteArray) = fingerprintOfText("moved", salt).take(8)

        /** The same HMAC over [text] as it is (a Dropbox account id is no address, so it is not made canonical). */
        fun fingerprintOfText(text: String, salt: ByteArray): String =
            text.encodeUtf8().hmacSha256(salt.toByteString()).hex().take(FINGERPRINT_DIGITS)

        /**
         * Whether the display [name] holds the host, the whole address, any label of the host as a whole word (of any length: `pi` in
         * `pi.example.org`), another word of the address (a path segment, the port, 3 characters or more), or any IP-like part (digits
         * joined by dots or colons, whatever the address is), which would tell the account what the address is. Such a name does not
         * travel. The scheme is not counted.
         */
        fun revealsAddress(name: String, baseUrl: String): Boolean {
            val typed = name.trim().lowercase()
            if (typed.isEmpty()) return false
            if (IP_LIKE.containsMatchIn(typed)) return true
            val address = canonicalUrl(baseUrl).substringAfter("://").lowercase() // the path keeps its case in canonicalUrl; the name is compared in lower case (QA-BUG-3455)
            val host = address.substringBefore('/')
            if (host.isNotEmpty() && host in typed || address in typed) return true
            val nameWords = typed.split(NOT_WORD).filter { it.isNotEmpty() }.toSet()
            val hostLabels = host.split(NOT_WORD).filter { it.isNotEmpty() }
            return hostLabels.any { it in nameWords } || address.split(NOT_WORD).any { it.length >= 3 && it in nameWords }
        }

        /** Digits joined by dots or colons (`10.0.1`, `192.168.1.5:8080`), or a colon-separated IPv6 run (`fe80::1`). */
        private val IP_LIKE = Regex("\\d+(?:[.:]\\d+)+|[0-9a-f]{0,4}(?::[0-9a-f]{0,4}){2,}")

        private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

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
    }
}

/**
 * The id of a synced row, made once when a setup is created on a phone and never changed after (not by a move to another address).
 * A row already on an account keeps its present name as its id. Random, so two phones that make a setup each never share one by chance.
 */
object RowIds {
    fun newId(): String = Random.nextBytes(16).toByteString().hex()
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

/** The two rules a setup that left its row (QA-BUG-3402) follows to sync again, the same for Ask and speech (QA-BUG-3456, QA-BUG-3457). */
object DetachedSetup {
    /** A pulled row that is live and is for this setup's own address is joined: the setup takes it and syncs again. A removed row, or one for another address, is not. */
    fun joins(rowIsLive: Boolean, rowFp: String?, ownFp: String) = rowIsLive && rowFp == ownFp

    /** Saving starts a new row when the address changed, or when the row was removed (not moved): a moved row's old address is not pushed back. */
    fun savesNewRow(addressChanged: Boolean, leftByRemoval: Boolean) = addressChanged || leftByRemoval

    /**
     * Two live rows for one address, whoever made them: every phone keeps the one with the smaller id. The phone holding the larger one moves to
     * the smaller and removes its own, so two phones that each hold the other's row end on the same one (QA-BUG-3500).
     */
    fun yieldsTo(ownId: String, otherId: String) = otherId < ownId
}
