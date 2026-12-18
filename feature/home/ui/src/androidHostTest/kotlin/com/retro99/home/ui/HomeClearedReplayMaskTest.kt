package com.retro99.home.ui

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.AnalyticsEvent
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.compose.ParrotTheme
import com.retro99.base.ui.testing.unmaskedClearedNodes
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookType
import com.retro99.home.ui.home.HomeBook
import com.retro99.home.ui.home.HomeContent
import com.retro99.home.ui.home.HomeScreenContent
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.koin.core.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.mp.KoinPlatformTools
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

/** The Home shelf shows a book's title and author in a card that clears its semantics; nothing it clears may escape the replay mask. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port-xxhdpi")
class HomeClearedReplayMaskTest {
    @get:Rule(order = 0)
    val registerActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun provideAnalytics() {
        val app = KoinApplication.Companion::class.java.getMethod("init").invoke(KoinApplication.Companion) as KoinApplication
        KoinPlatformTools.defaultContext().startKoin(app)
        app.koin.declare<Analytics>(object : Analytics {
            @Deprecated("Free text is dropped", level = DeprecationLevel.ERROR)
            override fun logException(throwable: Throwable, message: String?) = Unit
            override fun logEvent(event: AnalyticsEvent) = Unit
            override fun setUserId(userId: String?) = Unit
        })
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun noClearedNodeOnTheShelfEscapesTheMask() {
        val book = HomeBook("s", "b", BookType.EBOOK, "Secret Title", null, "Secret Author", 0.3, null, BookReadingState.Started, 9)
        compose.setContent {
            ParrotTheme(EmberMode.Day) {
                HomeScreenContent(true, HomeContent(book, emptyList()), null, null, {}, {}, { _, _ -> }, {})
            }
        }
        val escaping = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.unmaskedClearedNodes() }
        assertEquals(emptyList(), escaping)
    }
}
