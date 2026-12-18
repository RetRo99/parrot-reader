package com.retro99.catalogue.ui.browse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0640: the browse sign-in question names the risk of a .local or .lan name. */
class CatalogueSignInStateTest {
    @Test
    fun `a local name address asks the plain http question with the local name wording`() {
        listOf("http://nas.local/opds", "http://Books.Home.LAN:8080/dav/").forEach { assertTrue(CatalogueSignInState.askPlainHttp(it).localName, it) }
    }

    @Test
    fun `other addresses keep the generic wording`() {
        listOf("http://192.168.1.20/opds", "http://localhost:8080/", null).forEach {
            assertEquals(CatalogueSignInState(askPlainHttp = true), CatalogueSignInState.askPlainHttp(it), it.toString())
        }
        assertFalse(CatalogueSignInState.askPlainHttp("http://books.example/").localName)
    }
}
