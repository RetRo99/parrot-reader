package com.retro99.books.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.testing.Shot
import com.retro99.books.domain.BookDetailsError
import com.retro99.books.domain.BookDetailsField
import com.retro99.books.domain.BookDetailsFields
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.edit.EditDetailsContent
import com.retro99.books.ui.edit.EditDetailsViewState
import com.retro99.books.ui.edit.LinkedEditsOfferContent
import com.retro99.books.ui.edit.LinkedEditsOfferState
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Edit details (WP6): a server book with an earlier edit, and the form after a failed save. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class EditDetailsScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = Shot.entries.map { arrayOf<Any>(it) }

        private val fields = BookDetailsFields(
            title = "The Story of Pocahontas",
            authors = "Charles Dudley Warner",
            seriesName = "True Stories of Great Americans",
            seriesNumber = "1",
            description = "The life of Pocahontas, told from the early records of the Virginia colony.",
        )

        /** A server book edited before: the note names the server and Reset shows. */
        val serverBook = EditDetailsViewState(
            isLoading = false,
            original = fields.copy(title = "Story of Pocahontas", seriesName = "", seriesNumber = ""),
            initial = fields,
            fields = fields.copy(title = "The Story of Pocahontas (LibriVox)"),
            sourceName = "Audiobookshelf",
            hasEdits = true,
        )

        /** A book from a file after Save with an empty title and a bad number. */
        val withErrors = EditDetailsViewState(
            isLoading = false,
            original = fields,
            initial = fields,
            fields = fields.copy(title = "", seriesNumber = "first"),
            errors = mapOf(
                BookDetailsField.Title to BookDetailsError.AddTitle,
                BookDetailsField.SeriesNumber to BookDetailsError.UseNumber,
            ),
        )
    }

    // CoilImage asks Koin for Analytics.
    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun serverBook() = shot.capture("EditDetails") {
        EditDetailsContent(serverBook, IntentDispatcher {}, onPickCover = {})
    }

    @Test
    fun errors() = shot.capture("EditDetailsErrors") {
        EditDetailsContent(withErrors, IntentDispatcher {}, onPickCover = {})
    }

    /** Straight after Save on a library book linked to an Audiobookshelf copy: both buttons whole. */
    @Test
    fun linkedEditsOffer() = shot.capture("LinkedEditsOffer", page = false) {
        // The book page's side margins, where "Not now" once wrapped a letter a line.
        Box(Modifier.padding(horizontal = 20.dp)) {
            LinkedEditsOfferContent(
                LinkedEditsOfferState(step = LinkedEditsOfferState.Step.Offer, copies = listOf(BookHome.Audiobookshelf)),
            ) {}
        }
    }

    /** After "Also change the same book there": the library copy changed, the Audiobookshelf one has a device edit. */
    @Test
    fun linkedEditsLeftAlone() = shot.capture("LinkedEditsLeftAlone", page = false) {
        LinkedEditsOfferContent(
            LinkedEditsOfferState(
                step = LinkedEditsOfferState.Step.Done,
                savedTo = "Storyteller",
                changed = listOf(BookHome.ThisDevice),
                withDeviceEdits = listOf(BookHome.Audiobookshelf),
            ),
        ) {}
    }
}
