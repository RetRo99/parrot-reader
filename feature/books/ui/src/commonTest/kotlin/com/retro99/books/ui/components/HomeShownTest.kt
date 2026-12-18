package com.retro99.books.ui.components

import com.retro99.books.domain.model.BookHome
import kotlin.test.Test
import kotlin.test.assertEquals

/** With book storage off, no book is shown as living in Parrot Cloud (QA-BUG-0116). */
class HomeShownTest {
    @Test fun `parrot cloud shows as this device while book storage is off`() {
        assertEquals(BookHome.ThisDevice, homeShown(BookHome.ParrotCloud, bookStorageEnabled = false))
    }

    @Test fun `parrot cloud stays parrot cloud while book storage is on`() {
        assertEquals(BookHome.ParrotCloud, homeShown(BookHome.ParrotCloud, bookStorageEnabled = true))
    }

    @Test fun `other homes are never changed`() {
        BookHome.entries.filter { it != BookHome.ParrotCloud }.forEach { home ->
            assertEquals(home, homeShown(home, bookStorageEnabled = false))
            assertEquals(home, homeShown(home, bookStorageEnabled = true))
        }
    }

    // QA-BUG-0235: a book with no file on the phone was labelled "This device".
    @Test fun `the meta line never names this device as a source`() {
        assertEquals(emptyList(), metaLineSources(listOf(BookHome.ParrotCloud), bookStorageEnabled = false))
        assertEquals(emptyList(), metaLineSources(listOf(BookHome.ThisDevice), bookStorageEnabled = true))
        assertEquals(listOf(BookHome.Storyteller), metaLineSources(listOf(BookHome.ThisDevice, BookHome.Storyteller), bookStorageEnabled = false))
        assertEquals(listOf(BookHome.ParrotCloud), metaLineSources(listOf(BookHome.ParrotCloud), bookStorageEnabled = true))
    }
}
