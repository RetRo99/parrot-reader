package com.retro99.catalogue.ui.downloads

import kotlin.test.Test
import kotlin.test.assertEquals

private fun installFakeScreenReader() { js("globalThis.spoken = []; globalThis.parrotScreenReader = { announce: (t) => globalThis.spoken.push(t) }") }

private fun spokenCount(): Int = js("globalThis.spoken.length")

private fun spokenAt(i: Int): String = js("globalThis.spoken[i]")

class CatalogueAnnouncementWebTest {
    @Test
    fun `a download announcement reaches the page's live region`() {
        installFakeScreenReader()
        webCatalogueAnnouncer("Moby Dick is in your library")
        assertEquals(1, spokenCount())
        assertEquals("Moby Dick is in your library", spokenAt(0))
    }
}
