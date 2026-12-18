package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.model.ReaderThemeUi
import kotlin.test.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi

/** What Readium is given for Match app: the app's own theme, never the publisher's page by default. */
@OptIn(ExperimentalReadiumApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MatchAppThemePreferencesTest {
    private fun theme(theme: ReaderThemeUi, appDark: Boolean): Theme? =
        ReaderSettingsUiModel(theme = theme).toEpubPreferences(appDark = appDark).theme

    @Test
    fun `Match app is night in a night app and day in a day app`() {
        assertEquals(Theme.DARK, theme(ReaderThemeUi.SYSTEM, appDark = true))
        assertEquals(Theme.LIGHT, theme(ReaderThemeUi.SYSTEM, appDark = false))
    }

    @Test
    fun `explicit themes ignore the app theme`() {
        for (appDark in listOf(true, false)) {
            assertEquals(Theme.LIGHT, theme(ReaderThemeUi.LIGHT, appDark))
            assertEquals(Theme.SEPIA, theme(ReaderThemeUi.SEPIA, appDark))
            assertEquals(Theme.DARK, theme(ReaderThemeUi.DARK, appDark))
        }
    }

    @Test
    fun `Match app gives Readium the Ember page colour and explicit themes give none`() {
        fun colour(theme: ReaderThemeUi, appDark: Boolean) =
            ReaderSettingsUiModel(theme = theme).toEpubPreferences(appDark = appDark).backgroundColor
        assertEquals(org.readium.r2.navigator.preferences.Color(0xFFF7F1E8.toInt()), colour(ReaderThemeUi.SYSTEM, appDark = false))
        assertEquals(org.readium.r2.navigator.preferences.Color(0xFF16110D.toInt()), colour(ReaderThemeUi.SYSTEM, appDark = true))
        assertEquals(null, colour(ReaderThemeUi.LIGHT, appDark = false))
    }
}
