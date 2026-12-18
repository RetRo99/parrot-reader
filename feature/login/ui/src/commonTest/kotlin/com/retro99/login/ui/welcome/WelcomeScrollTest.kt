package com.retro99.login.ui.welcome

import com.retro99.base.ui.compose.welcomeSideBySide
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.WindowWidthClass
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0021: Welcome's actions must stay reachable in every short window turned sideways. */
class WelcomeScrollTest {
    @Test
    fun `phone sideways scrolls`() {
        assertTrue(welcomeScrollsPage(780.dp, 360.dp, WindowWidthClass.Medium, largeText = false))
        assertTrue(welcomeScrollsPage(891.dp, 411.dp, WindowWidthClass.Expanded, largeText = false))
    }

    @Test
    fun `a short sideways window narrower than 600 dp scrolls too`() {
        assertTrue(welcomeScrollsPage(568.dp, 320.dp, WindowWidthClass.Compact, largeText = false))
        assertTrue(welcomeScrollsPage(500.dp, 300.dp, WindowWidthClass.Compact, largeText = false))
    }

    @Test
    fun `phone upright keeps the fixed layout`() {
        assertFalse(welcomeScrollsPage(360.dp, 800.dp, WindowWidthClass.Compact, largeText = false))
        assertFalse(welcomeScrollsPage(320.dp, 568.dp, WindowWidthClass.Compact, largeText = false))
    }

    @Test
    fun `a tall wide window keeps the fixed layout`() {
        assertFalse(welcomeScrollsPage(1280.dp, 800.dp, WindowWidthClass.Expanded, largeText = false))
    }

    @Test
    fun `large text always scrolls`() {
        assertTrue(welcomeScrollsPage(360.dp, 800.dp, WindowWidthClass.Compact, largeText = true))
    }
}

/** QA-BUG-2367: a short window wider than tall puts the hero and the choices side by side. */
class WelcomeSideBySideTest {
    @Test
    fun `a phone sideways goes side by side`() {
        assertTrue(welcomeSideBySide(780.dp, 360.dp, largeText = false))
        assertTrue(welcomeSideBySide(891.dp, 411.dp, largeText = false))
        assertTrue(welcomeSideBySide(740.dp, 320.dp, largeText = false))
    }

    @Test
    fun `an upright phone and a big window keep one column`() {
        assertFalse(welcomeSideBySide(360.dp, 800.dp, largeText = false))
        assertFalse(welcomeSideBySide(1280.dp, 800.dp, largeText = false))
    }

    @Test
    fun `a window too narrow for two columns and large text keep one column`() {
        assertFalse(welcomeSideBySide(500.dp, 300.dp, largeText = false))
        assertFalse(welcomeSideBySide(780.dp, 360.dp, largeText = true))
    }
}
