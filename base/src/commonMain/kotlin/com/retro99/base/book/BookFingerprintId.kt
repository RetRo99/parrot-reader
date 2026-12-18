package com.retro99.base.book

import okio.Buffer
import okio.ByteString.Companion.decodeHex

/**
 * The id of a library book that has a file: the same file is the same book on every phone of one
 * owner. RFC 4122 version 5 (SHA-1) so Postgres can compute the same value; the SHA-1 is not a
 * weakness here, the name it hashes is itself a SHA-256. See docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md.
 *
 * ```
 * ns(owner) = uuidV5(PARROT_BOOKS, "account:<cloud user id>")   signed in to Parrot Cloud
 *           = uuidV5(PARROT_BOOKS, "profile:<local profile id>") not signed in
 * book id   = uuidV5(ns(owner), "<algorithm tag>:<hex hash>")
 * ```
 *
 * A per-owner namespace, never a global one: the server keys books by id across all users.
 */
object BookFingerprintId {
    /** The same literal goes into the SQL that checks an id (stage S2). Never change it. */
    const val PARROT_BOOKS = "5a0c3f2e-7b1d-4e8a-9c36-d2f4a1b87e50"

    /** Whether [id] is a fingerprint id (RFC 4122 version 5); a book id made before fingerprints is a random version 4 one. */
    fun isFingerprintId(id: String): Boolean = id.length == 36 && id[14] == '5'

    fun accountNamespace(cloudUserId: String): String = uuidV5(PARROT_BOOKS, "account:$cloudUserId")

    fun profileNamespace(localProfileId: String): String = uuidV5(PARROT_BOOKS, "profile:$localProfileId")

    /** The namespace of whoever owns the library: the signed-in account when there is one. */
    fun ownerNamespace(cloudUserId: String?, localProfileId: String): String =
        if (cloudUserId != null) accountNamespace(cloudUserId) else profileNamespace(localProfileId)

    fun bookIdFor(namespace: String, algorithm: String, hash: String): String = uuidV5(namespace, "$algorithm:$hash")

    /** RFC 4122 section 4.3: SHA-1 of the namespace's 16 bytes then the UTF-8 name, version and variant bits set. */
    fun uuidV5(namespace: String, name: String): String {
        val hex = namespace.replace("-", "")
        require(namespace.length == 36 && hex.length == 32 && hex.all { it in "0123456789abcdefABCDEF" }) {
            "Not a UUID: $namespace"
        }
        val digest = Buffer().write(hex.decodeHex()).writeUtf8(name).sha1().toByteArray()
        digest[6] = ((digest[6].toInt() and 0x0f) or 0x50).toByte()
        digest[8] = ((digest[8].toInt() and 0x3f) or 0x80).toByte()
        val out = digest.copyOf(16).joinToString("") { byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
        return "${out.substring(0, 8)}-${out.substring(8, 12)}-${out.substring(12, 16)}-${out.substring(16, 20)}-${out.substring(20)}"
    }
}
