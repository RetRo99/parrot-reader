package com.retro99.server.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The fingerprint of an address is an HMAC-SHA256 keyed by the account's salt (fix 6 of server-fingerprint-sync): the same address
 * is one name per account, never one name for everyone, so a list of common addresses cannot be matched against the rows.
 */
class AddressFingerprintSaltTest {
    private val saltA = ByteArray(16) { it.toByte() }
    private val saltB = ByteArray(16) { (255 - it).toByte() }

    /** The same vectors are computed outside Kotlin (python hmac, sha256) so that web, iPhone and Android all print them. */
    @Test
    fun theFingerprintIsTheFirst32HexDigitsOfHmacSha256OverTheCanonicalAddress() {
        assertEquals("7ce1337077d4690edd28401d8acea998", SourceDefinition.fingerprintOf("https://abs.example.org", saltA))
        assertEquals("d985fb60ae291f52d41215edf67a37f0", SourceDefinition.fingerprintOf("https://books.example.org/opds", saltA))
        assertEquals("5368fdd75cbd1a537399dd5ae8718345", SourceDefinition.fingerprintOf("https://abs.example.org", saltB))
    }

    @Test
    fun oneAddressIsTwoDifferentNamesInTwoAccounts() {
        assertNotEquals(
            SourceDefinition.nameOf(ServerType.Audiobookshelf, "https://abs.example.org", emptyList(), saltA),
            SourceDefinition.nameOf(ServerType.Audiobookshelf, "https://abs.example.org", emptyList(), saltB),
        )
    }

    @Test
    fun oneAccountOnTwoPhonesAndTwoSpellingsIsOneName() {
        val phone1 = SourceDefinition.nameOf(ServerType.Opds, "https://Books.Example.org:443/opds/", emptyList(), saltA.copyOf())
        val phone2 = SourceDefinition.nameOf(ServerType.Opds, "books.example.org/opds", emptyList(), saltA.copyOf())
        assertEquals(phone1, phone2)
    }

    @Test
    fun theFingerprintHoldsNoPartOfTheAddressAndIsAFingerprintShape() {
        val fingerprint = SourceDefinition.fingerprintOf("https://abs.example.org", saltA)
        assertEquals(32, fingerprint.length)
        assertTrue(SourceDefinition.isFingerprint(fingerprint))
        assertTrue(SourceDefinition.isFingerprint("0123456789abcdef"), "the 16 digit name a row had on production")
        assertTrue(!SourceDefinition.isFingerprint("0123456789abcde"))
    }

    @Test
    fun aRowIdIsRandomAndLooksLikeAFingerprintWithoutBeingOne() {
        val ids = (0..20).map { RowIds.newId() }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ids.all { SourceDefinition.isFingerprint(it) && it.length == 32 })
        assertTrue(SourceDefinition.rowName(ServerType.Opds, ids[0]) == "src:opds:${ids[0]}")
    }

    @Test
    fun aDropboxNameIsSalted() {
        val name = { salt: ByteArray -> SourceDefinition.nameOf(ServerType.Dropbox, SourceDefinition.DROPBOX_URL, listOf("dbid:1"), salt) }
        assertEquals(name(saltA), name(saltA.copyOf()))
        assertTrue(name(saltA) != name(saltB), "two accounts name one Dropbox account differently")
        assertEquals(32, name(saltA).substringAfterLast(':').length)
    }
}
