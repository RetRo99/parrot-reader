package com.retro99.catalogue.ui.sources

import com.retro99.server.api.PublicCatalogueSources
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShippedCataloguePresetsTest {
    @Test fun every_public_preset_opens_the_same_source_that_queue_retries_resolve() {
        val presets = parseCataloguePresets(File("src/commonMain/composeResources/files/catalogue-presets.json").readText())
        val public = presets.filterNot { it.needsAccount }
        assertEquals(PublicCatalogueSources.all.map { it.id }.toSet(), public.map { it.publicSourceId }.toSet())
        for (preset in public) {
            val source = assertNotNull(PublicCatalogueSources.find(preset.publicSourceId))
            assertEquals(source.name, preset.name)
            assertEquals(source.baseUrl, preset.address)
            assertEquals(source.searchTemplate, preset.searchTemplate)
            assertEquals(source.listEntriesAreBooks, preset.listEntriesAreBooks)
            assertTrue(preset.matchesAddress(source.baseUrl))
        }
        assertTrue(public.single { it.id == "unglue-it" }.matchesAddress("https://unglue.it/api/opds/epub/"))
    }

    // Parsing checks https, required fields and unique ids; this pins which catalogues ship and which are free.
    @Test fun shippedPresetsParseAndOnlyStandardEbooksNeedsAnAccount() {
        val presets = parseCataloguePresets(File("src/commonMain/composeResources/files/catalogue-presets.json").readText())
        assertEquals(
            listOf("wikisource-en", "project-gutenberg", "unglue-it", "ebooks-libres-et-gratuits", "textos-info", "standard-ebooks"),
            presets.map { it.id },
        )
        assertEquals(listOf("standard-ebooks"), presets.filter { it.needsAccount }.map { it.id })
    }
}
