package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.ui.links.BulkLinkFailure
import com.retro99.books.ui.links.LinkReviewScreenContent
import com.retro99.books.ui.links.LinkReviewViewState
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h300dp")
class LinkReviewDialogTest {

    @Before
    fun registerActivity() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @Test
    fun longFailureListScrollsAndTheDismissActionStaysVisible() = runComposeUiTest {
        setContent {
            ParrotTheme {
                LinkReviewScreenContent(
                    LinkReviewViewState(
                        isLoading = false,
                        linkedCount = 0,
                        bulkFailures = (1..40).map { BulkLinkFailure("Fixture books in pair $it", "Other fixture", null) },
                    ),
                    IntentDispatcher { },
                )
            }
        }
        val failureList = onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyDescendant(hasText("Fixture books in pair 40", substring = true)),
        )
        val verticalRange = failureList.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("The long failure list must scroll beyond the visible area", verticalRange.maxValue() > 0f)
        onNodeWithText("OK").assertIsDisplayed()
    }
}
