package com.retro99.home.ui.navigation

import com.retro99.onboarding.domain.SetupSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Each source row on "Your first book" opens the screen that source already has. */
class SetupSourceRouteTest {
    @Test
    fun `every source maps to its existing connect screen`() {
        assertEquals(SetupSourceRoute.Server(AddServerEntry.ConnectStoryteller), setupSourceRoute(SetupSource.Storyteller))
        assertEquals(SetupSourceRoute.Server(AddServerEntry.ConnectAudiobookshelf), setupSourceRoute(SetupSource.Audiobookshelf))
        assertEquals(SetupSourceRoute.Page(HomeDestination.AddCatalogue()), setupSourceRoute(SetupSource.Opds))
        assertEquals(SetupSourceRoute.Page(HomeDestination.Dropbox()), setupSourceRoute(SetupSource.Dropbox))
    }

    @Test
    fun `a source setup does not list has no route`() {
        assertNull(setupSourceRoute(SetupSource.ParrotCloud))
        assertNull(setupSourceRoute(SetupSource.Kosync))
    }
}
