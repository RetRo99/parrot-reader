package com.retro99.catalogue.ui.settings

import com.retro99.translations.StringRes
import resources.translations.catalogue_preset_needs_connector
import resources.translations.catalogue_status_public
import kotlin.test.Test
import kotlin.test.assertEquals

class CatalogueSettingsStatusTest {
    @Test
    fun settings_do_not_say_ready_while_this_browser_has_no_parrot_connector() {
        assertEquals(StringRes.catalogue_preset_needs_connector.key, publicStatusText(needsConnector = true).key)
    }

    @Test
    fun settings_say_ready_in_the_apps_and_with_the_connector() {
        assertEquals(StringRes.catalogue_status_public.key, publicStatusText(needsConnector = false).key)
    }
}
