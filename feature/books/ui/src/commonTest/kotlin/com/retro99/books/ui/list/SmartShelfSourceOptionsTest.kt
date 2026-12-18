package com.retro99.books.ui.list

import com.retro99.base.server.ServerType
import com.retro99.books.domain.SmartField
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookUiModel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartShelfSourceOptionsTest {
    private fun book(home: BookHome) = BookUiModel.StorytellerBook(
        uuid = "1", serverId = "s", serverType = ServerType.Storyteller, title = "t",
        description = null, coverUrl = null, subtitle = null,
        authors = emptyList(), series = emptyList(), tags = emptyList(),
        statusName = null, rating = null, publicationDate = null, dateAdded = null,
        hasEbook = true, hasAudiobook = false, hasReadaloud = false,
        ebookFilepath = null, audiobookFilepath = null, readaloudFilepath = null,
        home = home,
    )

    private fun sources(vararg homes: BookHome) =
        BooksListViewState(books = homes.map { book(it) }).smartOptions(SmartField.Source).map { it.value }

    @Test
    fun `Dropbox is not offered as a source to someone with no Dropbox books`() {
        assertFalse("dropbox" in sources(BookHome.ThisDevice, BookHome.Storyteller))
    }

    @Test
    fun `Dropbox is offered as a source once there are Dropbox books`() {
        assertTrue("dropbox" in sources(BookHome.ThisDevice, BookHome.Dropbox))
    }
}
