package com.retro99.reader.domain.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Design decision 8, from the bug in the investigation report: "deleting a book from the
 * device must delete its prepared folder". It did not, so a removed book could leave
 * hundreds of megabytes of audio behind until the 1 GiB cap evicted it or the user pressed
 * Delete all.
 *
 * A book leaves this device two ways, and they are not the same question. Deleting the
 * book is unconditional. *Removing one download* of a book that has several formats leaves
 * the book readable, and its audio still useful — so the folder goes only when nothing
 * readable is left.
 */
class PreparedAudioBookRemovalTest {

    @Test fun `deleting the book always takes its audio`() {
        assertTrue(preparedAudioGoesWithDeletedBook())
    }

    // --- removing one download --------------------------------------------------------

    @Test fun `removing the last file on the device takes the audio`() {
        assertTrue(preparedAudioGoesWithRemovedDownload(remainingMediaTypes = emptyList()))
    }

    @Test fun `removing one of two formats keeps the audio`() {
        // The book is still readable, and the audio was made from its text.
        assertFalse(preparedAudioGoesWithRemovedDownload(remainingMediaTypes = listOf("application/epub+zip")))
    }

    @Test fun `several formats left keep the audio`() {
        assertFalse(
            preparedAudioGoesWithRemovedDownload(
                remainingMediaTypes = listOf("application/epub+zip", "application/pdf"),
            ),
        )
    }

    @Test fun `prepared audio is not itself a reason to keep prepared audio`() {
        // A guard against counting the feature's own media type as a readable book file.
        assertTrue(preparedAudioGoesWithRemovedDownload(remainingMediaTypes = listOf(PREPARED_AUDIO_MEDIA_TYPE)))
    }

    @Test fun `a blank media type does not count as a file left behind`() {
        assertTrue(preparedAudioGoesWithRemovedDownload(remainingMediaTypes = listOf("", "   ")))
    }

    @Test fun `the media type is compared without case - as the transfer engine compares it`() {
        assertFalse(
            preparedAudioGoesWithRemovedDownload(remainingMediaTypes = listOf("APPLICATION/EPUB+ZIP")),
        )
        assertTrue(
            preparedAudioGoesWithRemovedDownload(
                remainingMediaTypes = listOf(PREPARED_AUDIO_MEDIA_TYPE.uppercase()),
            ),
        )
    }

    @Test fun `the media type this feature uses is the one the server contract names`() {
        // docs/tts-prepared-cloud.md, "The server contract, in one place".
        assertEquals("tts_prepared_audio", PREPARED_AUDIO_MEDIA_TYPE)
    }
}
