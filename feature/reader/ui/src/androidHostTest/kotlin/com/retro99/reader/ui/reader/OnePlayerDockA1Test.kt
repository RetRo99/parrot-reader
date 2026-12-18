package com.retro99.reader.ui.reader

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookType
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnePlayerDockA1Test {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private fun parity(kind: BookType) {
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                Column {
                    ListenDock(ListenDockUi(ListenLine(ListenState.PLAYING, "Chapter", "Playing"),
                        true, false, null, "Pause"), false, {}, {}, {})
                    ListenPlayerRow(kind = kind, title = "Book", state = "Playing", isPlaying = true,
                        onPlay = {}, onOpen = {})
                }
            }
        }
        assertEquals(2, rule.onAllNodes(SemanticsMatcher("one open purpose per player") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == "Show listening controls" ||
                it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Show listening controls") == true
        }).fetchSemanticsNodes().size)
        val buttons = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes()
        val labels = buttons.map { it.config.getOrNull(SemanticsProperties.ContentDescription)?.singleOrNull() }
        assertEquals(listOf("Pause", "Show listening controls", "Pause", "Show listening controls"), labels)
    }
    @Test fun readAloudMiniMatchesDock() = parity(BookType.EBOOK)
    @Test fun narrationMiniMatchesDock() = parity(BookType.READALOUD)
    @Test fun audiobookMiniMatchesDock() = parity(BookType.AUDIOBOOK)
}
