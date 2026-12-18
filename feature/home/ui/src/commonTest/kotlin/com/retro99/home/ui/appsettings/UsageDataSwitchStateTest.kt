package com.retro99.home.ui.appsettings

import com.retro99.analytics.api.UsageDataSharing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The view model observes [switchState]; no value means the view state keeps `usageDataSharing` null, so no switch. */
class UsageDataSwitchStateTest {
    private class Sharing(override val isAvailable: Boolean) : UsageDataSharing {
        override val enabled: StateFlow<Boolean> = MutableStateFlow(true)
        override fun setEnabled(enabled: Boolean) = Unit
    }

    @Test
    fun anUnavailableSharingGivesNoValueSoTheSwitchStaysHidden() = runTest {
        assertEquals(emptyList(), Sharing(isAvailable = false).switchState().toList())
        assertNull(AppSettingsViewState().usageDataSharing)
    }

    @Test
    fun anAvailableSharingGivesTheSwitchValue() = runTest {
        assertEquals(true, Sharing(isAvailable = true).switchState().first())
    }
}
