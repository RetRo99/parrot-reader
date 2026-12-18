package com.retro99.catalogue.ui.starter

import com.retro99.catalogue.ui.navigation.CatalogueRouteReferences
import com.retro99.server.api.CatalogueTarget
import com.retro99.server.api.PublicCatalogueSources
import kotlin.test.*

class StarterBookOpenerTest {
    @Test fun opens_the_selected_bundled_edition_as_a_publication() {
        val references = CatalogueRouteReferences()
        val target = object : CatalogueTarget {}
        val book = StarterBook("Frankenstein", "Mary Shelley", "https://standardebooks.org/ebooks/mary-shelley/frankenstein")
        val destination = assertIs<StarterBookDestination.Catalogue>(starterBookDestination(book, target, references))
        assertEquals(PublicCatalogueSources.BUNDLED_ID, destination.sourceId)
        val place = assertNotNull(references.place(destination.sourceId, assertNotNull(destination.pageRef)))
        assertSame(target, place.target)
        assertTrue(place.fromEntryWithoutFiles)
        assertEquals(StarterBookDestination.GetBooks, starterBookDestination(book, null, references))
    }
}
