package com.retro99.analytics.implementation

import com.retro99.analytics.api.InstallTraits
import kotlin.test.Test
import kotlin.test.assertEquals

class InstallTraitsTest {

    @Test
    fun librarySizeUsesThePlanBuckets() {
        val buckets = listOf(0, 1, 10, 11, 50, 51, 200, 201, 5000).map(InstallTraits::librarySizeBucket)
        assertEquals(
            listOf(
                "zero", "one_to_ten", "one_to_ten", "eleven_to_fifty", "eleven_to_fifty",
                "fifty_one_to_two_hundred", "fifty_one_to_two_hundred", "over_two_hundred", "over_two_hundred",
            ),
            buckets,
        )
    }

    @Test
    fun mediaMixNamesWhatTheLibraryHolds() {
        assertEquals("none", InstallTraits.mediaMix(hasEbooks = false, hasAudiobooks = false))
        assertEquals("ebooks_only", InstallTraits.mediaMix(hasEbooks = true, hasAudiobooks = false))
        assertEquals("audiobooks_only", InstallTraits.mediaMix(hasEbooks = false, hasAudiobooks = true))
        assertEquals("both", InstallTraits.mediaMix(hasEbooks = true, hasAudiobooks = true))
    }

    @Test
    fun sourceTypesAreSortedKnownWordsWithoutTheDevice() {
        assertEquals("none", InstallTraits.sourceTypesValue(setOf("local")))
        assertEquals(
            "audiobookshelf,parrot_cloud,storyteller",
            InstallTraits.sourceTypesValue(setOf("storyteller", "local", "parrot-cloud", "audiobookshelf", "something-new")),
        )
    }

    @Test
    fun propertiesCarryOnlyBoundedValues() {
        val traits = InstallTraits(
            hasCloudAccount = true,
            serverTypes = setOf("opds"),
            libraryBookCount = 3,
            hasEbooks = true,
            hasAudiobooks = false,
            ttsEnabled = false,
        )
        assertEquals(
            mapOf(
                "has_cloud_account" to true,
                "source_types" to "opds",
                "library_size_bucket" to "one_to_ten",
                "media_mix" to "ebooks_only",
                "tts_enabled" to false,
            ),
            traits.toProperties(),
        )
        assertEquals(InstallTraits.NAMES, traits.toProperties().keys)
    }
}
