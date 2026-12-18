package com.retro99.base.ui.compose

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.retro99.translations.StringRes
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
import resources.translations.book_detail_retry
import resources.translations.copy_cant_reach
import resources.translations.copy_failed_title
import resources.translations.copy_progress_sending
import resources.translations.copy_progress_title
import resources.translations.general_cancel

/** What TalkBack reads from a status line: the words once, buttons as their own items, 48dp targets (app rule 5). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StatusLineSemanticsTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun spec(kind: StatusKind, bar: StatusBar = StatusBar.None, withButtons: Boolean = true) = StatusLineSpec(
        kind = kind,
        icon = Icons.Outlined.ContentCopy,
        headline = StatusText(if (kind == StatusKind.Problem) StringRes.copy_failed_title else StringRes.copy_progress_title, listOf("Parrot Cloud")),
        detail = listOf(StatusText(StringRes.copy_cant_reach, listOf("Storyteller"))),
        bar = bar,
        fix = if (withButtons) StatusButton(StatusText(StringRes.book_detail_retry), "retry") else null,
        second = if (withButtons) StatusButton(StatusText(StringRes.general_cancel), "cancel") else null,
    )

    private fun show(spec: StatusLineSpec<String>, onAction: (String) -> Unit = {}, dense: Boolean = false) =
        compose.setContent {
            ParrotTheme(EmberMode.Night) {
                CompositionLocalProvider(LocalEmberDense provides dense) { StatusLine(spec, onAction) }
            }
        }

    @Test
    fun theWordsAreOneItemNotThree() {
        show(spec(StatusKind.Problem))
        // Headline and detail merge into one node, so TalkBack reads the status once.
        compose.onNode(hasText("Copy to Parrot Cloud failed") and hasText("Can’t reach Storyteller right now.")).assertExists()
    }

    @Test
    fun aProblemIsAPoliteLiveRegionAndARunningJobIsNot() {
        show(spec(StatusKind.Problem))
        compose.onNode(hasText("Copy to Parrot Cloud failed"))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun aRunningJobDoesNotReadEveryTick() {
        show(spec(StatusKind.Working, StatusBar.Fraction(0.4f)))
        compose.onNode(hasText("Copying to Parrot Cloud")).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun theBarIsLeftOutOfTheReading() {
        show(spec(StatusKind.Working, StatusBar.Fraction(0.4f)))
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    @Test
    fun eachButtonIsItsOwnButtonOfAtLeast48dp() {
        assertButtonTargets(dense = false)
    }

    @Test
    fun denseButtonsAreAlsoAtLeast48dp() {
        assertButtonTargets(dense = true)
    }

    private fun assertButtonTargets(dense: Boolean) {
        val actions = mutableListOf<String>()
        show(spec(StatusKind.Problem), actions::add, dense)
        for (name in listOf("Try again", "Cancel")) {
            val button = compose.onNode(hasText(name))
            button.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            val height = button.getBoundsInRoot().let { it.bottom - it.top }
            assertTrue("$name is $height tall", height >= 48.dp)
            button.performClick()
        }
        assertEquals(listOf("retry", "cancel"), actions)
    }

    @Test
    fun aLineWithoutButtonsHasNone() {
        show(spec(StatusKind.Working, withButtons = false))
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assertCountEquals(0)
    }
}
