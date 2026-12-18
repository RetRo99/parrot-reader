package com.retro99.reader.ui.playback

import com.retro99.books.domain.model.BookType
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A reader closed paused before any service ran must not leave a mini player behind. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClearIdleBookTest {

    @Test
    fun `a book marked at open is cleared when no service runs`() {
        val controller = MediaPlaybackController()
        controller.setCurrentPlayingBook("server", "book", BookType.entries.first())

        controller.clearIdleBook("book")

        assertNull(controller.nowPlayingBook.value)
    }

    @Test
    fun `another book stays now playing`() {
        val controller = MediaPlaybackController()
        controller.setCurrentPlayingBook("server", "other", BookType.entries.first())

        controller.clearIdleBook("book")

        assertEquals("other", controller.nowPlayingBook.value?.bookUuid)
    }
}
