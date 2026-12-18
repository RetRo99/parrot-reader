package com.retro99.home.ui.appsettings

import com.retro99.books.domain.model.BookType
import com.retro99.analytics.api.AppSettingsAnalyticsEvent.SettingToggle
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppSettingsViewStateTest {
    @Test
    fun aFailedSaveRetainsItsTargetAndLeavesOtherTogglesAlone() {
        val initial = AppSettingsViewState(openLastBookOnLaunch = true)

        val failure = initial.withToggleOutcome(SettingToggle.OpenLastBookOnLaunch, false, succeeded = false)
            .withToggleOutcome(SettingToggle.ShowContinueReading, true, succeeded = false)

        assertEquals(false, failure.failedToggles[SettingToggle.OpenLastBookOnLaunch])
        assertTrue(failure.openLastBookOnLaunch)
        val retried = failure.withToggleOutcome(SettingToggle.OpenLastBookOnLaunch, false, succeeded = true)
        assertEquals(mapOf(SettingToggle.ShowContinueReading to true), retried.failedToggles)
    }

    @Test
    fun currentBookVisibilityReflectsPresentEmptyAndClearedValues() {
        val initial = AppSettingsViewState()
        assertFalse(initial.hasCurrentlyReadingBook)

        val withBook = initial.withCurrentlyReading(
            CurrentlyReadingDomainModel(
                serverId = "local",
                bookUuid = "fixture",
                bookType = BookType.EBOOK,
                bookTitle = "Fixture",
                coverUrl = null,
                totalProgression = 0.25,
            ),
        )
        assertTrue(withBook.hasCurrentlyReadingBook)

        val afterClear = withBook.withCurrentlyReading(null)
        assertFalse(afterClear.hasCurrentlyReadingBook)
    }
}
