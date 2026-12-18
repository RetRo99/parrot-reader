package com.retro99.catalogue.ui.sources

import com.retro99.translations.StringRes
import resources.translations.catalogue_preset_needs_connector
import resources.translations.catalogue_status_public
import kotlin.test.Test
import kotlin.test.assertEquals

class CatalogueConnectorTest {
    @Test
    fun an_added_catalogue_is_not_ready_while_this_browser_has_no_parrot_connector() {
        assertEquals(StringRes.catalogue_preset_needs_connector.key, catalogueReadyText(needsConnector = true).key)
    }

    @Test
    fun with_the_connector_or_in_the_apps_an_added_catalogue_is_ready() {
        assertEquals(StringRes.catalogue_status_public.key, catalogueReadyText(needsConnector = false).key)
    }

    @Test
    fun only_account_exceptions_need_a_catalogue_row_label() {
        assertEquals(null, presetRowDetail(needsConnector = false, needsAccount = false, accountLabel = "No account needed"))
        assertEquals("Patron account needed", presetRowDetail(needsConnector = false, needsAccount = true, accountLabel = "Patron account needed"))
        assertEquals(null, presetRowDetail(needsConnector = true, needsAccount = true, accountLabel = "Patron account needed"))
    }

}
