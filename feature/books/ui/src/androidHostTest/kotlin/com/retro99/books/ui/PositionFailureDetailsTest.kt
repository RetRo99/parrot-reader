package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import com.retro99.base.result.AppError
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkedCopy
import com.retro99.books.ui.positions.PositionsIntent
import com.retro99.books.ui.positions.PositionsNotice
import com.retro99.books.ui.positions.PositionsScreenContent
import com.retro99.books.ui.positions.PositionsViewState
import com.retro99.reader.domain.usecase.ApplyResult
import com.retro99.reader.domain.write.CopyWriteResult
import org.junit.Assert.assertEquals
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
class PositionFailureDetailsTest {

    @Before
    fun registerActivity() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @Test
    fun lastFailureAndCloseAreReachableInAShortWindow() = runComposeUiTest {
        val failures = (1..40).map {
            val bookId = "book-$it"
            val copy = LinkedCopy(
                key = CopyKey(CopySource.Library, bookId),
                serverId = "library",
                uuid = bookId,
                title = "Fixture book $it",
                home = BookHome.ThisDevice,
                hasEbook = true,
                hasAudiobook = false,
                hasReadaloud = false,
                isDownloaded = true,
            )
            ApplyResult(copy, CopyWriteResult.Failed(AppError.UnknownError(IllegalStateException("Fixture failure $it."))))
        }
        var intent: PositionsIntent? = null
        setContent {
            ParrotTheme {
                PositionsScreenContent(
                    viewState = PositionsViewState(
                        isLoading = false,
                        notice = PositionsNotice(updated = 1, failures = failures),
                        showFailureDetails = true,
                    ),
                    intentDispatcher = IntentDispatcher { intent = it },
                )
            }
        }
        onNodeWithText("Fixture failure 40.", substring = true).performScrollTo().assertIsDisplayed()
        onAllNodesWithText("Close").onLast().assertIsDisplayed().performClick()
        runOnIdle { assertEquals(PositionsIntent.OnFailureDetailsDismissed, intent) }
    }
}
