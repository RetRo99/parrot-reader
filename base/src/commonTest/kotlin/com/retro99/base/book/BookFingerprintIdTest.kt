package com.retro99.base.book

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

/**
 * Reference values come from Python's `uuid.uuid5`, computed apart from this code, so a Kotlin
 * and a Postgres implementation can both be held to the same answers.
 */
class BookFingerprintIdTest {

    @Test
    fun `the RFC 4122 vector for a name in the DNS namespace holds`() {
        assertEquals(
            "2ed6657d-e927-568b-95e1-2665a8aea6a2",
            BookFingerprintId.uuidV5("6ba7b810-9dad-11d1-80b4-00c04fd430c8", "www.example.com"),
        )
    }

    @Test
    fun `a name with non ASCII letters is hashed as UTF 8`() {
        assertEquals(
            "79d4db4c-73a9-5cec-bd37-4fc862e2120d",
            BookFingerprintId.uuidV5("6ba7b811-9dad-11d1-80b4-00c04fd430c8", "café"),
        )
    }

    @Test
    fun `the namespace of a signed in account matches the fixture`() {
        assertEquals("231677b4-68e7-5c8a-8517-5ce5e4acf94c", BookFingerprintId.accountNamespace(ACCOUNT))
    }

    @Test
    fun `the namespace of a local profile matches the fixture`() {
        assertEquals("9be4ec19-eab0-5d28-8636-3801698b0b28", BookFingerprintId.profileNamespace("default"))
    }

    @Test
    fun `a book id in an account namespace matches the fixture`() {
        assertEquals(
            "9c64388b-f47a-5295-9919-deed7d290caa",
            BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace(ACCOUNT), "sha-256-v1", HASH),
        )
    }

    @Test
    fun `a book id in a profile namespace matches the fixture`() {
        assertEquals(
            "85f5cf87-067c-5b24-99a6-b40e1c730cd2",
            BookFingerprintId.bookIdFor(BookFingerprintId.profileNamespace("default"), "sha-256-v1", HASH),
        )
    }

    @Test
    fun `an audiobook hash under its own tag gets its own id`() {
        assertEquals(
            "e5bdba76-d77e-5190-8369-5ccd190163ab",
            BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace(ACCOUNT), "tracks-sha-256-v1", HASH),
        )
    }

    /** The values supabase/tests/fingerprint_ids_test.sql holds the SQL rule (parrot_book_id) to: both sides must agree. */
    @Test
    fun `the fixtures the server test pins are the client's ids`() {
        val other = BookFingerprintId.accountNamespace("99999999-2222-4333-8444-555555555555")
        assertEquals("5e78691d-2d85-5415-a3a5-4f027b386e9e", BookFingerprintId.bookIdFor(other, "sha-256-v1", HASH))
        assertEquals(
            "3402b056-a50e-5875-963e-57646e86ece2",
            BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace(ACCOUNT), "sha-256-v1", "aa".repeat(32)),
        )
    }

    @Test
    fun `the same file gives the same id every time`() {
        val namespace = BookFingerprintId.accountNamespace(ACCOUNT)
        assertEquals(
            BookFingerprintId.bookIdFor(namespace, "sha-256-v1", HASH),
            BookFingerprintId.bookIdFor(namespace, "sha-256-v1", HASH),
        )
    }

    @Test
    fun `the same file under another owner gets another id`() {
        assertNotEquals(
            BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace(ACCOUNT), "sha-256-v1", HASH),
            BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace("99999999-2222-4333-8444-555555555555"), "sha-256-v1", HASH),
        )
        assertNotEquals(
            BookFingerprintId.bookIdFor(BookFingerprintId.accountNamespace("default"), "sha-256-v1", HASH),
            BookFingerprintId.bookIdFor(BookFingerprintId.profileNamespace("default"), "sha-256-v1", HASH),
        )
    }

    @Test
    fun `an id is a lowercase version 5 UUID`() {
        val id = BookFingerprintId.bookIdFor(BookFingerprintId.profileNamespace("p"), "sha-256-v1", HASH)
        assertEquals(36, id.length)
        assertEquals('5', id[14])
        assertEquals(id.lowercase(), id)
        assertEquals(true, id[19] in "89ab")
    }

    @Test
    fun `a namespace that is no UUID is refused`() {
        assertFailsWith<IllegalArgumentException> { BookFingerprintId.uuidV5("not-a-uuid", "x") }
    }

    private companion object {
        const val ACCOUNT = "11111111-2222-4333-8444-555555555555"
        const val HASH = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    }
}
