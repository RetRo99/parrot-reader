package com.retro99.analytics.api

/**
 * Bounded facts about this install that travel with every later event: PostHog super properties
 * and Firebase user properties (the tracking plan's `entities.install.traits`). Every value is a
 * bucket, a boolean or one of a few fixed words, never a count of titles, a server address, a book,
 * a voice or an account.
 */
data class InstallTraits(
    /** Signed in to Parrot Cloud on the active profile (not the account itself). */
    val hasCloudAccount: Boolean,
    /** The server types on the active profile, as [com.retro99.base.server.ServerType] identifiers. */
    val serverTypes: Set<String>,
    /** Books on the active profile; only its bucket leaves the device. */
    val libraryBookCount: Int,
    val hasEbooks: Boolean,
    val hasAudiobooks: Boolean,
    /** Read-aloud (text to speech) turned on in the reader settings. */
    val ttsEnabled: Boolean,
) {
    /** The properties as PostHog and Firebase receive them, keyed by the plan's trait names. */
    fun toProperties(): Map<String, Any> = mapOf(
        HAS_CLOUD_ACCOUNT to hasCloudAccount,
        SOURCE_TYPES to sourceTypesValue(serverTypes),
        LIBRARY_SIZE_BUCKET to librarySizeBucket(libraryBookCount),
        MEDIA_MIX to mediaMix(hasEbooks, hasAudiobooks),
        TTS_ENABLED to ttsEnabled,
    )

    companion object {
        const val HAS_CLOUD_ACCOUNT = "has_cloud_account"
        const val SOURCE_TYPES = "source_types"
        const val LIBRARY_SIZE_BUCKET = "library_size_bucket"
        const val MEDIA_MIX = "media_mix"
        const val TTS_ENABLED = "tts_enabled"

        /** Every trait name this type sends, so a backend can tell its own keys from others. */
        val NAMES = setOf(HAS_CLOUD_ACCOUNT, SOURCE_TYPES, LIBRARY_SIZE_BUCKET, MEDIA_MIX, TTS_ENABLED)

        /** Libraries run to thousands, so wider steps than the event count buckets. */
        fun librarySizeBucket(count: Int): String = when {
            count <= 0 -> "zero"
            count <= 10 -> "one_to_ten"
            count <= 50 -> "eleven_to_fifty"
            count <= 200 -> "fifty_one_to_two_hundred"
            else -> "over_two_hundred"
        }

        /** none, ebooks_only, audiobooks_only or both. */
        fun mediaMix(hasEbooks: Boolean, hasAudiobooks: Boolean): String = when {
            hasEbooks && hasAudiobooks -> "both"
            hasEbooks -> "ebooks_only"
            hasAudiobooks -> "audiobooks_only"
            else -> "none"
        }

        /**
         * Sorted and comma-joined, from a fixed list, for example `audiobookshelf,opds`; `none`
         * without one. The device's own books (`local`) are on every install, so they are left out;
         * an unknown type is dropped rather than sent.
         */
        fun sourceTypesValue(serverTypes: Set<String>): String =
            serverTypes.mapNotNull { knownSourceTypes[it] }.sorted().distinct().joinToString(",").ifEmpty { "none" }

        private val knownSourceTypes = mapOf(
            "storyteller" to "storyteller",
            "audiobookshelf" to "audiobookshelf",
            "opds" to "opds",
            "parrot-cloud" to "parrot_cloud",
        )
    }
}
