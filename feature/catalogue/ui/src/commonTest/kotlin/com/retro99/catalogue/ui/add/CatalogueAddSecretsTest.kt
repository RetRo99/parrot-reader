package com.retro99.catalogue.ui.add

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CatalogueAddSecretsTest {
    @Test fun the_add_form_state_prints_no_password() {
        val text = CatalogueAddViewState(address = "https://books.example", needsAccount = true, username = "rok", password = "opds-form-secret").toString()
        assertFalse(text.contains("opds-form-secret"), text)
        assertTrue(text.contains("rok"), text)
        assertTrue(text.contains("https://books.example"), text)
    }

    @Test fun the_state_still_compares_and_copies_by_value() {
        val state = CatalogueAddViewState(password = "a")
        assertEquals(state, state.copy())
        assertFalse(state == state.copy(password = "b"))
    }
}
