package com.retro99.reader.ui.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Match app (SYSTEM) takes the app's own theme; the explicit themes ignore it.
class ReaderThemeResolveTest {
    @Test
    fun matchAppFollowsTheAppTheme() {
        assertEquals(ReaderThemeUi.DARK, ReaderThemeUi.SYSTEM.resolved(appDark = true))
        assertEquals(ReaderThemeUi.LIGHT, ReaderThemeUi.SYSTEM.resolved(appDark = false))
    }

    @Test
    fun explicitThemesStayWhateverTheAppIs() {
        for (appDark in listOf(true, false)) {
            for (theme in listOf(ReaderThemeUi.LIGHT, ReaderThemeUi.SEPIA, ReaderThemeUi.DARK)) {
                assertEquals(theme, theme.resolved(appDark))
            }
        }
    }

    @Test
    fun theDarkPageIsDarkOnlyForNightOrMatchAppInANightApp() {
        assertTrue(ReaderThemeUi.SYSTEM.isDarkPage(appDark = true))
        assertFalse(ReaderThemeUi.SYSTEM.isDarkPage(appDark = false))
        assertTrue(ReaderThemeUi.DARK.isDarkPage(appDark = false))
        assertFalse(ReaderThemeUi.LIGHT.isDarkPage(appDark = true))
        assertFalse(ReaderThemeUi.SEPIA.isDarkPage(appDark = true))
    }

    // QA-BUG-2293, 2389: the Match app page is the app's cream or warm brown, so no seam shows against the strip.
    @Test
    fun matchAppPageIsTheEmberBackground() {
        assertEquals(com.retro99.base.ui.compose.EmberDayColors.bg, ReaderThemeUi.SYSTEM.renderedPageColor(appDark = false, web = false))
        assertEquals(com.retro99.base.ui.compose.EmberNightColors.bg, ReaderThemeUi.SYSTEM.renderedPageColor(appDark = true, web = false))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFFFFF), ReaderThemeUi.LIGHT.renderedPageColor(appDark = false, web = false))
    }

    // QA-BUG-2293 follow-up: on e-ink "Match app" stays the white e-ink page, not the cream of Day.
    @Test
    fun matchAppOnEinkIsTheWhiteEinkPageNotCream() {
        assertEquals(androidx.compose.ui.graphics.Color(0xFFFFFFFF), ReaderThemeUi.SYSTEM.renderedPageColor(appDark = false, web = false, eink = true))
        assertEquals(null, ReaderThemeUi.SYSTEM.matchAppPage(appDark = false, eink = true))
        assertEquals(com.retro99.base.ui.compose.EmberDayColors.bg, ReaderThemeUi.SYSTEM.matchAppPage(appDark = false, eink = false))
        assertEquals(null, ReaderThemeUi.SEPIA.matchAppPage(appDark = false, eink = false))
    }
}
