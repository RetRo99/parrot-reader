package com.retro99.catalogue.ui.sources

import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectSourceMarkerTest {
    @Test
    fun theMarkerIsTheUppercaseInitial() = assertEquals("W", connectSourceMarker("WebDAV"))

    @Test
    fun aTitleThatIsNotLoadedYetHasNoMarkerAndDoesNotCrash() = assertEquals("", connectSourceMarker(""))
}
