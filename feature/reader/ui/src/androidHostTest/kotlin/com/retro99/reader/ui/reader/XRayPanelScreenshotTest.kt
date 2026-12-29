package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.reader.domain.xray.XRayCard
import com.retro99.reader.domain.xray.XRayPlace
import com.retro99.reader.domain.xray.XRayQuote
import com.retro99.reader.ui.navigator.PageRect
import com.retro99.reader.ui.navigator.PageSize
import com.retro99.reader.ui.navigator.PageText
import com.retro99.reader.ui.reader.saved.ReaderTextSelection
import com.retro99.reader.ui.reader.saved.SavedAction
import com.retro99.reader.ui.reader.saved.SelectionToolbar
import com.retro99.reader.ui.reader.saved.XRayState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The redesigned X-Ray panel (QA-BUG-3360) in the selection card's More: Day, Night and E-ink, plus its actions. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xxhdpi")
class XRayPanelScreenshotTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private val selection = ReaderTextSelection(
        "c1.xhtml", "application/xhtml+xml",
        PageText(quote = "Raynor", rect = PageRect(100.0, 150.0, 160.0, 170.0), viewport = PageSize(360.0, 740.0)),
    )
    private val actions = mutableListOf<SavedAction>()

    private fun place(href: String) = XRayPlace(href, 0.1, 10)
    private val quotes = listOf(
        XRayQuote("Raynor waited until the sentries had passed before unfolding the map he carried inside his coat.", 10, 90, place("p.xhtml")),
        XRayQuote("Ask Raynor,” she said, setting the sealed dispatch beside the lamp where he could find it.", 200, 280, place("c1.xhtml")),
        XRayQuote("By morning, Raynor had copied the names onto a clean sheet and left it beneath the empty cup.", 400, 480, place("c1.xhtml")),
    )

    private fun state(count: Int = 3, quotes: List<XRayQuote> = this.quotes, partial: Boolean = false, name: String = "Raynor") = XRayState(
        XRayCard(name, count, place("p.xhtml"), quotes, neighbours = emptyList(), partial = partial),
        firstTitle = "Prologue: The King of Corpses",
        quoteTitles = quotes.map { if (it.place.href == "p.xhtml") "Prologue: The King of Corpses" else "Chapter 1: The Southern Front" },
    )

    private fun show(mode: EmberMode, xray: XRayState) {
        rule.setContent {
            ParrotTheme(mode) {
                Box(Modifier.size(360.dp, 740.dp)) {
                    SelectionToolbar(
                        selection = selection, xray = xray, pageTopDp = 0f, bottomObstructionDp = 0f, topObstructionDp = 0f,
                        isDarkPage = false, onSaved = { actions += it }, modifier = Modifier.size(360.dp, 740.dp),
                    )
                }
            }
        }
        rule.onNodeWithText("More").performClick()
        rule.waitForIdle()
    }

    private fun shot(name: String, mode: EmberMode) =
        captureScreenRoboImage("src/androidHostTest/screenshots/XRayPanel${name}_phone_${mode.name.lowercase()}.png")

    @Test fun day() { show(EmberMode.Day, state()); shot("", EmberMode.Day) }
    @Test fun night() { show(EmberMode.Night, state()); shot("", EmberMode.Night) }
    @Test fun eink() { show(EmberMode.Eink, state()); shot("", EmberMode.Eink) }

    @Test fun kickerNameCountAndFirstRowShow() {
        show(EmberMode.Day, state())
        rule.onNodeWithText("X-RAY").assertExists()
        rule.onNodeWithText("Raynor", substring = false).assertExists()
        rule.onNodeWithText("3 mentions so far · only what you've read").assertExists()
        rule.onNodeWithText("First appears").assertHasClickAction()
        rule.onNodeWithContentDescription("First appears in Prologue: The King of Corpses. Go there.").assertHasClickAction()
    }

    @Test fun firstAppearsJumps() {
        show(EmberMode.Day, state())
        rule.onNodeWithText("First appears").performClick()
        assertEquals(listOf<SavedAction>(SavedAction.XRayJumpToFirst), actions)
    }

    @Test fun showAllExpandsAndShowFewerCollapses() {
        show(EmberMode.Day, state())
        rule.onNodeWithText("Show all 3 mentions").performClick()
        rule.onNodeWithText("Show fewer").assertExists()
        rule.onNodeWithText("“By morning, Raynor had copied the names onto a clean sheet and left it beneath the empty cup.”").assertExists()
        shot("Expanded", EmberMode.Day)
        rule.onNodeWithText("Show fewer").performClick()
        rule.onNodeWithText("Show all 3 mentions").assertExists()
    }

    @Test fun oneMentionTermHasNoShowAll() {
        show(EmberMode.Eink, state(count = 1, quotes = quotes.take(1), name = "English"))
        rule.onNodeWithText("1 mention so far · only what you've read").assertExists()
        rule.onAllNodesWithText("Show all", substring = true).assertCountEquals(0)
        shot("OneMention", EmberMode.Eink)
    }

    @Test fun aLongBookNamesQuotesNotMentions() {
        show(EmberMode.Day, state(count = 40))
        rule.onNodeWithText("Show all 3 quotes").assertExists()
    }
}
