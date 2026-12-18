package com.retro99.books.ui.links

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberMode
import com.retro99.base.ui.testing.captureWindow
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.MediaResourceUiModel
import com.retro99.books.ui.positions.PositionsButton
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * same-book-fixes (report 13): the link confirmation tells the two copies apart and has Cancel;
 * the Positions button keeps its fill when enabled and looks faded when not.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class SameBookScreenshotTest {
    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    @Test
    fun linkConfirmation() = captureWindow("LinkConfirmation", "phone", "w411dp-h891dp-port-xxhdpi", EmberMode.Night) {
        LinkConfirmationSheet(ebook, audiobook, isLinking = false, error = null, onDismiss = {}, onConfirm = {})
    }

    @Test
    fun positionsButtonStates() = captureWindow("PositionsButtonStates", "phone", "w411dp-h400dp-port-xxhdpi", EmberMode.Night) {
        Column(Modifier.fillMaxSize().background(Ember.colors.bg).padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            PositionsButton("Use this position…", onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth())
            PositionsButton("Use this position…", onClick = {}, enabled = true, modifier = Modifier.fillMaxWidth())
        }
    }

    private val ebook = BookUiModel.LibraryBook(
        uuid = "b1", serverId = "parrot", serverType = null, title = "The Story of Pocahontas", description = null,
        coverUrl = null, author = "Charles Dudley Warner", publicationDate = null, addedAt = "2026-10-20",
        lastOpenedAt = null, home = BookHome.ThisDevice,
        mediaResources = listOf(MediaResourceUiModel(mediaType = "ebook", localPath = "/books/b1.epub", remoteAvailability = "None",
            size = null, contentHash = null, contentHashAlgorithm = null, cloudBookFileId = null)),
    )

    private val audiobook = BookUiModel.StorytellerBook(
        uuid = "a1", serverId = "abs-1", serverType = null, title = "The Story of Pocahontas", description = null,
        coverUrl = null, subtitle = null, authors = listOf("Charles Dudley Warner"), series = emptyList(), tags = emptyList(),
        statusName = null, rating = null, publicationDate = null, dateAdded = null, hasEbook = false, hasAudiobook = true,
        hasReadaloud = false, ebookFilepath = null, audiobookFilepath = null, readaloudFilepath = null,
        home = BookHome.Audiobookshelf,
    )
}
