package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.books.domain.pairing.NarratedEdition
import com.retro99.books.domain.pairing.NarrationPairer
import com.retro99.books.domain.pairing.PairBook
import com.retro99.books.domain.pairing.PairPlan
import com.retro99.books.domain.pairing.PairRequest
import com.retro99.books.domain.pairing.PairStage
import com.retro99.books.domain.pairing.PairState
import com.retro99.books.ui.detail.PairSheet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Ember pass (H5): "Stop and delete partial files…" asks first; only the dialog's button cancels the job. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class PairStopConfirmTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    private var cancels = 0
    private val book = BooksScreenshotTest.book

    private val pairer = object : NarrationPairer {
        override val state = MutableStateFlow<PairState>(PairState.Working("p", book.uuid, "audio", PairStage.Speech, 0.3f))
        override val notificationsOff = MutableStateFlow(false)
        override suspend fun plan(ebookId: String, audioId: String): PairPlan = PairPlan.Blocked(PairPlan.Reason.AnotherJobRunning)
        override fun start(request: PairRequest) = Unit
        override fun cancel() { cancels++ }
        override fun dismiss() = Unit
        override fun narratedEditionOf(bookId: String): Flow<NarratedEdition?> = flowOf(null)
        override suspend fun unpair(bookId: String) = Unit
        override suspend fun interrupted(bookId: String): PairRequest? = null
        override suspend fun discardInterrupted(bookId: String) = Unit
        override suspend fun cleanUp() = Unit
    }

    @Before fun show() {
        rule.setContent {
            ParrotTheme(EmberMode.Day) { PairSheet(pairer, book, PairBook("audio", "Audio"), { _, _ -> }, {}) }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Stop and delete partial files…").performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test fun tapAsksFirstAndStopsNothing() {
        rule.onNodeWithText("Stop and delete partial files?").assertIsDisplayed()
        assertEquals(0, cancels)
    }

    @Test fun keepPairingLeavesTheJobRunning() {
        rule.onNodeWithText("Keep pairing").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Stop and delete partial files?").assertDoesNotExist()
        assertEquals(0, cancels)
    }

    @Test fun confirmCancelsTheJob() {
        rule.onNodeWithText("Stop and delete").performClick()
        rule.waitForIdle()
        assertEquals(1, cancels)
    }
}
