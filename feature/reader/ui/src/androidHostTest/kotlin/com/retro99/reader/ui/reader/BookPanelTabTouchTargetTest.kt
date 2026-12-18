package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** R3 round 3, item 1: every tab of the Book panel and of the Contents sheet is at least 48 dp tall to touch. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp")
class BookPanelTabTouchTargetTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun assertTabsAtLeast48(expected: Int) {
        val tabs = rule.onAllNodes(SemanticsMatcher("is a tab") { SemanticsProperties.Role in it.config && it.config[SemanticsProperties.Role] == Role.Tab }).fetchSemanticsNodes()
        assertEquals("tabs on screen", expected, tabs.size)
        val min = with(rule.density) { 48.dp.toPx() }
        tabs.forEach { assertTrue("a tab is ${it.boundsInRoot.height}px tall, under 48 dp ($min px)", it.boundsInRoot.height >= min - 0.5f) }
    }

    @Test fun bookPanelTabsAreTouchTargets() {
        rule.setContent { ParrotTheme(EmberMode.Night) { BookPanelTabs(BookTab.CONTENTS, marksCount = 3, onSelect = {}) } }
        assertTabsAtLeast48(2)
    }

    @Test fun tappingChaptersAndSavedSelectsThoseTabs() {
        val picked = mutableListOf<BookTab>()
        rule.setContent { ParrotTheme(EmberMode.Night) { BookPanelTabs(BookTab.CONTENTS, marksCount = 3, onSelect = { picked += it }) } }
        rule.onNodeWithText("Saved · 3").performClick()
        rule.onNodeWithText("Chapters").performClick()
        assertEquals(listOf(BookTab.MARKS, BookTab.CONTENTS), picked)
    }

    @Test fun theBookSearchKeepsChaptersLit() {
        rule.setContent { ParrotTheme(EmberMode.Night) { BookPanelTabs(BookTab.SEARCH, marksCount = 3, onSelect = {}) } }
        rule.onNodeWithText("Chapters").assertIsSelected()
        rule.onNodeWithText("Saved · 3").assertIsNotSelected()
    }

    @Test fun contentsSheetTabsAreTouchTargets() {
        rule.setContent { ParrotTheme(EmberMode.Night) { ContentsTabs(chaptersLabel = "Chapters", selectedTab = ContentsTab.CHAPTERS, savedCount = 2, onSelect = {}) } }
        assertTabsAtLeast48(2)
    }
}
