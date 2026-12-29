package com.retro99.server.api

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A display name that holds a part of the address never travels in Parrot Cloud (fix round 1, QA-BUG-3403). */
class SourceDefinitionRevealsAddressTest {
    @Test
    fun aHostLabelOfAnyLengthAsAWholeWordRevealsTheAddress() {
        // Labels of 1 and 2 characters were skipped by the old length filter.
        assertTrue(SourceDefinition.revealsAddress("Pi", "https://pi.example.org"))
        assertTrue(SourceDefinition.revealsAddress("my nc box", "https://nc.example.org"))
        assertTrue(SourceDefinition.revealsAddress("Books IO", "https://shelf.io"))
        assertTrue(SourceDefinition.revealsAddress("Shelf 5", "https://192.168.1.5:8080/abs"))
        assertTrue(SourceDefinition.revealsAddress("A", "https://a.example.org"))
    }

    @Test
    fun aLongerLabelAndAPathWordStillRevealTheAddress() {
        assertTrue(SourceDefinition.revealsAddress("My API server", "https://api.example.org"))
        assertTrue(SourceDefinition.revealsAddress("Mine: example", "https://api.example.org"))
        assertTrue(SourceDefinition.revealsAddress("Library audiobooks", "https://example.org/audiobooks"))
        assertTrue(SourceDefinition.revealsAddress("api.example.org", "https://api.example.org"))
    }

    @Test
    fun anyIpLikePartOfANameIsDroppedWhateverTheAddressIs() {
        assertTrue(SourceDefinition.revealsAddress("Room 10.0.1", "https://example.org"))
        assertTrue(SourceDefinition.revealsAddress("192.168.0.7 home", "https://example.org"))
        assertTrue(SourceDefinition.revealsAddress("Box 10.0", "https://example.org"))
        assertTrue(SourceDefinition.revealsAddress("fe80::1 laptop", "https://example.org"))
        assertTrue(SourceDefinition.revealsAddress("Home 192.168.1.5:8080", "https://example.org"))
    }

    @Test
    fun aPlainNameThatSharesNoWholeWordWithTheAddressTravels() {
        assertFalse(SourceDefinition.revealsAddress("My shelf", "https://api.example.org/abs"))
        assertFalse(SourceDefinition.revealsAddress("Pirate books", "https://pi.example.org"))
        assertFalse(SourceDefinition.revealsAddress("Home", "https://192.168.1.5:8080"))
        assertFalse(SourceDefinition.revealsAddress("", "https://pi.example.org"))
        assertFalse(SourceDefinition.revealsAddress("Library at 9", "https://example.org"))
    }
}
