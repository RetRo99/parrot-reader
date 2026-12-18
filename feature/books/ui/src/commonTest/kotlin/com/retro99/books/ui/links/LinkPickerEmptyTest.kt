package com.retro99.books.ui.links

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkPickerEmptyTest {
    @Test
    fun `no books after loading is the empty state`() {
        assertTrue(linkPickerIsEmpty(LinkPickerViewState(isLoading = false)))
    }

    @Test
    fun `still loading is not the empty state`() {
        assertFalse(linkPickerIsEmpty(LinkPickerViewState(isLoading = true)))
    }
}
