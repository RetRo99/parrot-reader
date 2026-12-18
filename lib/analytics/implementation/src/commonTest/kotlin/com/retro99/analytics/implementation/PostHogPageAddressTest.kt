package com.retro99.analytics.implementation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PostHogPageAddressTest {

    @Test
    fun pageAddressesKeepOnlyTheirOrigin() {
        val address = "https://parrot.example/servers/srv-42/books/0b9c3f1e-uuid/series/My%20Series?q=dune#reader"
        listOf("\$current_url", "\$initial_current_url", "\$session_entry_url", "\$referrer", "\$initial_referrer")
            .forEach { assertEquals("https://parrot.example", postHogSafePageValue(it, address), it) }
    }

    @Test
    fun anOriginKeepsItsPortButNotItsUser() {
        assertEquals("http://localhost:8080", postHogSafePageValue("\$current_url", "http://localhost:8080/library"))
        assertEquals("https://host.example", postHogSafePageValue("\$referrer", "https://me:secret@host.example/x"))
        assertEquals("https://host.example", postHogSafePageValue("\$referrer", "https://host.example?server=1"))
        assertEquals("https://host.example", postHogSafePageValue("\$referrer", "https://host.example"))
    }

    @Test
    fun pathsAreDropped() {
        listOf("\$pathname", "\$initial_pathname", "\$session_entry_pathname", "\$prev_pageview_pathname")
            .forEach { assertNull(postHogSafePageValue(it, "/books/0b9c3f1e-uuid"), it) }
    }

    @Test
    fun otherValuesPassUnchanged() {
        assertEquals("\$direct", postHogSafePageValue("\$referrer", "\$direct"))
        assertEquals("parrot.example", postHogSafePageValue("\$host", "parrot.example"))
        assertEquals("web", postHogSafePageValue("platform", "web"))
        assertEquals("Handled failure (IOException)", postHogSafePageValue("diagnostic_context", "Handled failure (IOException)"))
    }

    @Test
    fun aTrailingDotOnTheHostIsDroppedSoOneSiteHasOneOrigin() {
        assertEquals("https://parrotapp.dev", postHogSafePageValue("\$current_url", "https://parrotapp.dev./library?x=1"))
        assertEquals("https://parrotapp.dev", postHogSafePageValue("\$referrer", "https://parrotapp.dev."))
        assertEquals("http://localhost:8080", postHogSafePageValue("\$current_url", "http://localhost.:8080/a"))
        assertEquals("https://host.example", postHogSafePageValue("\$referrer", "https://me:secret@host.example./x"))
        assertEquals("parrotapp.dev", postHogSafePageValue("\$host", "parrotapp.dev."))
    }
}
