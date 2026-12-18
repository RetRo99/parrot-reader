package com.retro99.saved.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.saved.domain.SavedItemsRepository
import com.retro99.saved.domain.model.SavedFilter
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.readwise.ReadwiseApi
import com.retro99.saved.domain.readwise.ReadwiseHighlight
import com.retro99.saved.domain.readwise.ReadwiseLocal
import com.retro99.saved.domain.readwise.ReadwiseResult
import com.retro99.saved.domain.readwise.ReadwiseService
import com.retro99.saved.domain.readwise.ReadwiseStore
import com.retro99.saved.ui.library.SavedRootControls
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.time.Instant

/** Connected Readwise users keep "send to Readwise" on the Saved root (the strip came back in round 3). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedRootReadwiseTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<ComponentActivity>()

    @After
    fun closeKoin() = stopKoin()

    private fun show(local: ReadwiseLocal) {
        val service = fakeReadwiseService(local)
        startKoin { modules(module { single { service } }) }
        rule.setContent {
            ParrotTheme(EmberMode.Day) {
                SavedRootControls(emptyList(), SavedFilter.All, {}, null, {}, androidx.compose.ui.Modifier)
            }
        }
    }

    @Test
    fun connectedUserSeesTheReadwiseStripOnTheSavedRoot() {
        // An expired token is the connected state that always shows the strip, even with nothing new to send.
        show(ReadwiseLocal(connected = true, expired = true))
        rule.onNodeWithText("Readwise no longer accepts this token", substring = true).assertExists()
    }

    @Test
    fun userWhoNeverConnectedReadwiseSeesNoStrip() {
        show(ReadwiseLocal())
        rule.onNodeWithText("Readwise no longer accepts this token", substring = true).assertDoesNotExist()
    }

    @Test
    fun connectedUserWithNothingNewSeesNoStrip() {
        show(ReadwiseLocal(connected = true))
        rule.onNodeWithText("Readwise no longer accepts this token", substring = true).assertDoesNotExist()
    }
}
