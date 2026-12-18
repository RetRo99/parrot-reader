package com.retro99.server.storyteller

import com.retro99.cloud.implementation.transfer.TusAccessTokenProvider
import com.retro99.cloud.implementation.transfer.TusRequestType
import com.retro99.cloud.implementation.transfer.TusUploadMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StorytellerTusUploadPoliciesTest {
    @Test
    fun metadataUsesStorytellerUploadVocabularyAndMediaType() {
        val metadata = StorytellerTusMetadataEncoder().encode(
            TusUploadMetadata(
                targetPath = "ignored-by-storyteller",
                bookUuid = "book-123",
                fileName = "the-book.epub",
                mediaType = "ebook",
                sizeBytes = 42,
                contentHash = "sha256-value",
                totalFiles = 3,
            ),
        )

        assertEquals(
            linkedMapOf(
                "bookUuid" to "book-123",
                "filename" to "the-book.epub",
                "filetype" to "application/epub+zip",
            ),
            metadata,
        )
    }

    /** Storyteller reads `totalAudioFiles` (upload route.ts:105); `totalFiles` was ignored. */
    @Test
    fun audioSendsStorytellersTotalAudioFilesKey() {
        val metadata = StorytellerTusMetadataEncoder().encode(
            TusUploadMetadata(
                targetPath = "",
                bookUuid = "book-123",
                fileName = "the-book - 01.m4b",
                mediaType = "audiobook",
                sizeBytes = 42,
                contentHash = "",
                totalFiles = 3,
            ),
        )

        assertEquals("3", metadata["totalAudioFiles"])
        assertEquals("audio/mp4", metadata["filetype"])
        assertFalse("totalFiles" in metadata)
    }

    @Test
    fun storytellerRequiresBearerForHeadAndDoesNotAddApikey() {
        val policy = StorytellerTusRequestHeaderPolicy(TusAccessTokenProvider { "storyteller-token" })

        val headers = policy.headersFor(TusRequestType.Head)

        assertEquals("Bearer storyteller-token", headers["Authorization"])
        assertFalse("apikey" in headers)
    }
}
