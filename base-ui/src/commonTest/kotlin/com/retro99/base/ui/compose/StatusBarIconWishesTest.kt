package com.retro99.base.ui.compose

import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-2455: one owner for the status bar's icon style, so the app's theme never overwrites the reader's wish. */
class StatusBarIconWishesTest {
    private val reader = Any()
    private val nextReader = Any()

    @Test
    fun theThemeIsUsedWhileNoReaderWishes() {
        val wishes = StatusBarIconWishes()
        assertEquals(true, wishes.darkIcons(themeLight = true))
        assertEquals(false, wishes.darkIcons(themeLight = false))
    }

    @Test
    fun theReadersWishWinsOverTheThemeWhileItIsSet() {
        val wishes = StatusBarIconWishes()
        wishes.set(reader, dark = true)
        assertEquals(true, wishes.darkIcons(themeLight = false)) // a light page in a Night app
        wishes.set(reader, dark = false)
        assertEquals(false, wishes.darkIcons(themeLight = true)) // a dark page in a Day app
    }

    @Test
    fun theThemeIsUsedAgainAfterTheReaderLeaves() {
        val wishes = StatusBarIconWishes()
        wishes.set(reader, dark = true)
        wishes.clear(reader)
        assertEquals(false, wishes.darkIcons(themeLight = false))
    }

    @Test
    fun theSecondOfTwoOverlappingReadersWins() {
        val wishes = StatusBarIconWishes()
        wishes.set(reader, dark = true)
        wishes.set(nextReader, dark = false)
        assertEquals(false, wishes.darkIcons(themeLight = true))
        wishes.clear(reader) // the first leaves after the second opened: the second still stands
        assertEquals(false, wishes.darkIcons(themeLight = true))
    }

    @Test
    fun anOlderReaderChangingItsRequestKeepsTheNewerReaderInControl() {
        val wishes = StatusBarIconWishes()
        wishes.set(reader, dark = false)
        wishes.set(nextReader, dark = false)
        wishes.set(reader, dark = true)
        assertEquals(false, wishes.darkIcons(themeLight = true))
        wishes.clear(nextReader)
        assertEquals(true, wishes.darkIcons(themeLight = false))
    }

    @Test
    fun leavingBothGivesTheTheme() {
        val wishes = StatusBarIconWishes()
        wishes.set(reader, dark = true)
        wishes.set(nextReader, dark = false)
        wishes.clear(nextReader)
        assertEquals(true, wishes.darkIcons(themeLight = false)) // back to the first's wish
        wishes.clear(reader)
        assertEquals(false, wishes.darkIcons(themeLight = false))
        wishes.clear(reader) // clearing twice is harmless
        assertEquals(true, wishes.darkIcons(themeLight = true))
    }
}
