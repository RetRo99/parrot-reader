package com.retro99.home.ui.navigation

import com.retro99.server.api.PublicCatalogueSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CatalogueAddressesTest {
    private fun at(path: String) = catalogueDestinationAt(path.split('/').filter { it.isNotEmpty() })

    @Test
    fun everyPublicCataloguePresetCanOpenItsBrowseAddress() {
        val wikisource = PublicCatalogueSources.idFor("wikisource-en")
        assertEquals("public-catalogue-wikisource-en", wikisource)
        assertTrue(PublicCatalogueSources.all.any { it.id == wikisource })
        for (source in PublicCatalogueSources.all) {
            val browse = HomeDestination.CatalogueBrowse(source.id)
            assertEquals("/catalogues/${source.id}", browse.catalogueAddress())
            assertEquals(browse, at("/catalogues/${source.id}"))
        }
    }

    @Test
    fun aCataloguesFirstPageAndItsSettingsHaveAddressesThatComeBack() {
        listOf(HomeDestination.CatalogueBrowse("gutenberg-1_A"), HomeDestination.CatalogueSettings("gutenberg-1_A")).forEach { page ->
            assertEquals(page, at(page.catalogueAddress()!!))
        }
        assertEquals("/catalogues/home", HomeDestination.CatalogueBrowse("home").catalogueAddress())
        assertEquals("/catalogues/home/settings", HomeDestination.CatalogueSettings("home").catalogueAddress())
    }

    @Test
    fun aFreeBooksPresetHasItsOwnAddressAndDownloadsStaysDownloads() {
        assertEquals("/free-books/gutenberg", HomeDestination.FreeBooksPreset("gutenberg").catalogueAddress())
        assertEquals(HomeDestination.FreeBooksPreset("gutenberg"), at("/free-books/gutenberg"))
        assertNull(at("/free-books/downloads"))
        assertNull(at("/free-books"))
    }

    @Test
    fun aDeeperPageAndABookHaveNoAddressBecauseTheirReferenceDiesWithTheProcess() {
        assertNull(HomeDestination.CatalogueBrowse("home", "r12").catalogueAddress())
        assertNull(HomeDestination.CataloguePublication("home", "r13").catalogueAddress())
    }

    @Test
    fun anAddressNoPageHasOpensNothing() {
        listOf("/catalogues", "/catalogues/a/b", "/catalogues/a/settings/x", "/catalogues/bad%20id", "/catalogues/" + "a".repeat(65), "/library").forEach {
            assertNull(at(it), it)
        }
    }

    @Test
    fun theSiteHeaderStaysOnAddBooksAndTheConnectFlowButNotOnTheReader() {
        assertTrue(HomeDestination.AddBooks.keepsSiteHeader)
        assertTrue(HomeDestination.ConnectSource.keepsSiteHeader)
        assertTrue(HomeDestination.AddCatalogue(webdav = true).keepsSiteHeader)
        assertFalse(HomeDestination.BooksList.keepsSiteHeader)
        assertFalse(HomeDestination.EditDetails("s", "b").keepsSiteHeader)
    }

    @Test
    fun theConnectFlowKeepsItsOpenersAddressSoBrowserBackTakesTheAppsStep() {
        assertTrue(HomeDestination.ConnectSource.staysAtOpenersAddress)
        assertTrue(HomeDestination.AddCatalogue().staysAtOpenersAddress)
        assertFalse(HomeDestination.AddBooks.staysAtOpenersAddress)
        assertFalse(HomeDestination.CatalogueSources.staysAtOpenersAddress)
    }
}
