package com.retro99.books.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.base.ui.compose.GuideEvents
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.books.ui.list.LibraryVisitEffect
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** lib-add waits for the second visit, so one visit to the Library must count once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryVisitTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val events = mutableListOf<String>()
    private val guide = object : GuideEvents {
        override fun event(name: String) { events += name }
        override fun voiceReady(ready: Boolean) {}
        override fun willTeach(id: String) = false
        @Composable override fun HintSlot(id: String) {}
    }

    @Test
    fun oneVisitToTheLibraryCountsOnce() {
        compose.setContent { CompositionLocalProvider(LocalGuideEvents provides guide) { LibraryVisitEffect() } }
        compose.waitForIdle()
        assertEquals(listOf("enter:library"), events)
    }
}
