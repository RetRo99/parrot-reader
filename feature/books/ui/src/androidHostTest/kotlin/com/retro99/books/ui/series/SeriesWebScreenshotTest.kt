package com.retro99.books.ui.series

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.Frame
import com.retro99.books.ui.BooksScreenshotTest
import com.retro99.books.ui.series.detail.SeriesDetailRow
import com.retro99.books.ui.series.detail.SeriesDetailScreenContent
import com.retro99.books.ui.series.detail.SeriesDetailViewState
import com.retro99.books.ui.series.model.SeriesListUiModel
import org.junit.After
import org.junit.Before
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
import org.robolectric.annotation.GraphicsMode

/**
 * Web Browse direction B (design/WEB_BROWSE_DESIGN.md), Night, forced on the host with
 * [LocalWebSite] as Robolectric is not the web. New images only; SeriesList_*.png stay today's.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h800dp-land-mdpi")
class SeriesWebScreenshotTest {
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
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun capture(name: String, search: String? = null, content: @Composable () -> Unit) {
        compose.activity.actionBar?.hide()
        compose.setContent { Frame(EmberMode.Night) { CompositionLocalProvider(LocalWebSite provides true, content = content) } }
        if (search != null) compose.onNodeWithText("Search series").performTextInput(search)
        compose.waitForIdle()
        captureScreenRoboImage("src/androidHostTest/screenshots/$name.png")
    }

    @Composable
    private fun browse(state: SeriesListViewState = many) = SeriesListScreenContent(state, IntentDispatcher {})

    @Test
    fun many1280() = capture("SeriesWeb_many_web1280_night") { browse() }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land-mdpi")
    fun many1440() = capture("SeriesWeb_many_web1440_night") { browse() }

    @Test
    fun search1280() = capture("SeriesWeb_search_web1280_night", search = "the") { browse() }

    @Test
    fun searchNone1280() = capture("SeriesWeb_searchNone_web1280_night", search = "Pern") { browse() }

    @Test
    fun noServer1280() = capture("SeriesWeb_noServer_web1280_night") {
        browse(SeriesListViewState(series = emptyList(), isLoading = false, hasConnectedServer = false))
    }

    @Test
    fun seriesPage1280() = capture("SeriesWeb_seriesPage_web1280_night") {
        SeriesDetailScreenContent(seriesPage, IntentDispatcher {})
    }

    companion object {
        private val names = listOf(
            "The Lord of the Rings" to "J. R. R. Tolkien", "Discworld" to "Terry Pratchett", "The Expanse" to "James S. A. Corey",
            "Dune" to "Frank Herbert", "Foundation" to "Isaac Asimov", "Earthsea" to "Ursula K. Le Guin",
            "The Stormlight Archive" to "Brandon Sanderson", "Mistborn" to "Brandon Sanderson", "The Wheel of Time" to "Robert Jordan",
            "Hitchhiker’s Guide" to "Douglas Adams", "Bobiverse" to "Dennis E. Taylor", "Culture" to "Iain M. Banks",
            "Hyperion Cantos" to "Dan Simmons", "Old Man’s War" to "John Scalzi", "Wayfarers" to "Becky Chambers",
            "Murderbot Diaries" to "Martha Wells", "Red Rising" to "Pierce Brown", "The Broken Earth" to "N. K. Jemisin",
            "Vorkosigan Saga" to "Lois McMaster Bujold", "Imperial Radch" to "Ann Leckie", "Temeraire" to "Naomi Novik",
            "Kingkiller Chronicle" to "Patrick Rothfuss", "Gentleman Bastard" to "Scott Lynch", "Wool" to "Hugh Howey",
        )

        val many = SeriesListViewState(
            series = names.mapIndexed { i, (name, author) ->
                SeriesListUiModel(uuid = "s$i", name = name, featured = null, coverUrl = null, bookCount = 3 + i % 5,
                    finishedCount = if (i % 4 == 0) 1 else 0, author = author, progress = listOf(0.0, 0.4, 0.15, 0.7)[i % 4])
            },
            isLoading = false,
            hasConnectedServer = true,
        )

        private fun row(n: Int, title: String, position: Double?, progress: Double?) = SeriesDetailRow(
            key = "b$n", book = BooksScreenshotTest.book.copy(uuid = "b$n", title = title, author = "J. R. R. Tolkien"),
            position = position, progress = progress,
        )

        val seriesPage = SeriesDetailViewState(
            seriesUuid = "lotr",
            seriesName = "The Lord of the Rings",
            isLoading = false,
            rows = listOf(
                row(4, "The Hobbit", 0.0, 1.0),
                row(1, "The Fellowship of the Ring", 1.0, 1.0),
                row(2, "The Two Towers", 2.0, 0.45),
                row(3, "The Return of the King", 3.0, null),
                row(5, "Unfinished Tales", 4.0, null),
                row(6, "The Silmarillion", null, null),
            ),
            finishedCount = 2,
            inProgressCount = 1,
            progress = 0.41,
        )
    }
}
