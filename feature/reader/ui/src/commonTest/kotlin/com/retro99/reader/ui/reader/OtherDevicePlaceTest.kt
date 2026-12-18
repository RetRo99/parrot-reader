package com.retro99.reader.ui.reader

import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.ui.model.opensAtElement
import com.retro99.reader.ui.model.toUiModel
import com.retro99.reader.ui.model.withoutOwnElement
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A place another device wrote opens at its cssSelector's element; this device's own as before. */
class OtherDevicePlaceTest {

    private fun place(sourceDeviceId: String?, cssSelector: String? = "#p12") = PositionDomainModel(
        bookUuid = "book",
        serverId = "server",
        timestamp = 1L,
        createdAt = null,
        updatedAt = null,
        locatorHref = "chapter1.xhtml",
        locatorType = "application/xhtml+xml",
        locatorTitle = null,
        locatorTarget = null,
        audioTimestampMs = null,
        chapterIndex = null,
        progression = 0.4,
        totalChapters = null,
        totalDurationMs = null,
        totalProgression = 0.1,
        position = 12,
        cssSelector = cssSelector,
        sourceDeviceId = sourceDeviceId,
    ).toUiModel()

    @Test
    fun theUiModelKeepsWhichDeviceWroteThePlace() {
        assertEquals("browser", place("browser").sourceDeviceId)
    }

    @Test
    fun aPlaceFromAnotherDeviceOpensAtItsElement() {
        assertTrue(place("browser").opensAtElement(ownDeviceId = "phone"))
    }

    @Test
    fun thisDevicesOwnPlaceOpensAsBefore() {
        assertFalse(place("phone").opensAtElement(ownDeviceId = "phone"))
    }

    @Test
    fun aPlaceWithNoKnownDeviceOpensAsBefore() {
        assertFalse(place(null).opensAtElement(ownDeviceId = "phone"))
    }

    @Test
    fun aPlaceWithNoSelectorOpensAsBefore() {
        assertFalse(place("browser", cssSelector = null).opensAtElement(ownDeviceId = "phone"))
    }

    // QA-BUG-2720: the web reader went to the saved element on open, read on a layout that was not
    // settled yet, and a place on page 2 of a short chapter came back as page 1.
    @Test
    fun thisDevicesOwnPlaceOpensByProgressionAlone() {
        assertEquals(null, place("phone").withoutOwnElement(ownDeviceId = "phone").cssSelector)
        assertEquals(null, place(null).withoutOwnElement(ownDeviceId = "phone").cssSelector)
        assertEquals(0.4, place("phone").withoutOwnElement(ownDeviceId = "phone").progression)
    }

    @Test
    fun aPlaceFromAnotherDeviceKeepsItsElementWhenOpened() {
        assertEquals("#p12", place("browser").withoutOwnElement(ownDeviceId = "phone").cssSelector)
    }
}
