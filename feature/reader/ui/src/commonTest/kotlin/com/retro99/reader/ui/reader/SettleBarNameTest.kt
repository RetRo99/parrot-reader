package com.retro99.reader.ui.reader

import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.ui.model.PositionSettleUi
import kotlin.test.Test
import kotlin.test.assertEquals

/** The bar names the other place the way the dialog does (spec section 4, part 2d fix 2). */
class SettleBarNameTest {
    private fun place(deviceName: String?) = PositionDomainModel(
        bookUuid = "book", serverId = "server", timestamp = null, createdAt = null, updatedAt = null,
        locatorHref = "c.xhtml", locatorType = null, locatorTitle = null, locatorTarget = null,
        audioTimestampMs = null, chapterIndex = null, progression = 0.5, totalChapters = null,
        totalDurationMs = null, totalProgression = 0.5, position = 5, deviceName = deviceName,
    )

    private fun bar(remoteDevice: String?) = PositionSettleUi(
        candidates = ReadingProgressResult.Conflict(place(null), place(remoteDevice)),
        remoteName = "Parrot Cloud", thisDeviceName = "This phone", movedToOther = false,
    )

    @Test fun `another device's name replaces the source name`() {
        assertEquals("Pixel 8", bar("Pixel 8").otherName())
    }

    @Test fun `no device name falls back to the source name`() {
        assertEquals("Parrot Cloud", bar(null).otherName())
        assertEquals("Parrot Cloud", bar("  ").otherName())
    }
}
