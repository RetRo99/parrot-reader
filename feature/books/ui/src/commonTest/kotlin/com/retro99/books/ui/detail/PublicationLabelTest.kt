package com.retro99.books.ui.detail

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import resources.translations.books_detail_publication_date
import resources.translations.books_detail_publication_edition

class PublicationLabelTest {
    @Test
    fun `the date of a book file on this device is the date of that edition`() {
        assertEquals(StringRes.books_detail_publication_edition, publicationDateLabel(LOCAL_SERVER_ID))
    }

    @Test
    fun `the date a server gives stays Published`() {
        assertEquals(StringRes.books_detail_publication_date, publicationDateLabel("some-server"))
    }
}
