package com.retro99.parrot.di

import android.content.Context
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.reader.ui.di.ReaderScope
import com.retro99.reader.ui.model.ChapterInfo
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.navigator.AndroidTtsController
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.ReadAloudPlaceStore
import com.retro99.reader.ui.navigator.SentenceDoubleTapEvent
import com.retro99.reader.ui.navigator.SentenceVisibilityResult
import com.retro99.reader.ui.navigator.TtsController
import com.retro99.reader.ui.publication.EpubPublication
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import org.junit.runner.RunWith
import org.koin.dsl.module
import org.readium.r2.shared.publication.LocalizedString
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Metadata
import org.readium.r2.shared.publication.Publication
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Finding 8 of the place-keeping review: Android's read aloud controller resolves from the
 * generated graph with every constructor parameter, the place store included. The compiler
 * plugin never injects a non-nullable parameter that has a default, so none of them has one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TtsControllerWiringTest {

    @Test
    fun `the reader scope builds AndroidTtsController with its place store`() =
        RealAppGraph().use { graph ->
            graph.koin.loadModules(
                listOf(
                    module {
                        single<Context> { RuntimeEnvironment.getApplication() }
                        single<BuildConfig> {
                            object : BuildConfig {
                                override val isDebug = true
                                override val versionName = "test"
                                override val versionCode = 1
                            }
                        }
                    },
                ),
                allowOverride = true,
            )
            assertNotNull(graph.koin.get<ReadAloudPlaceStore>())

            val scope = graph.koin.getOrCreateScope<ReaderScope>("book-1")
            val publication = Publication(Manifest(metadata = Metadata(localizedTitle = LocalizedString("A book"))))
            scope.declare(EpubPublication(publication, serverId = "local", bookUuid = "book-1"), allowOverride = true)
            scope.declare<BookController>(NoBook, allowOverride = true)

            val controller = scope.get<TtsController>()

            assertIs<AndroidTtsController>(controller)
            controller.close()
            scope.close()
        }
}

private object NoBook : BookController {
    override val hasMediaOverlays = false
    override val currentLocator = MutableStateFlow(
        LocatorState(href = "c1.xhtml", type = "application/xhtml+xml", title = null, progression = null, position = null, totalProgression = null, fragments = null),
    )
    override val sentenceDoubleTapEvents = MutableSharedFlow<SentenceDoubleTapEvent>()
    override fun goToNextPage() = Unit
    override fun goToPreviousPage() = Unit
    override fun goToChapter(href: String) = Unit
    override fun goToLocator(locator: LocatorState) = Unit
    override fun setSettings(settings: ReaderSettingsUiModel) = Unit
    override fun goToPosition(position: PositionUiModel) = Unit
    override suspend fun applyHighlightWithPageTurn(locator: LocatorState, sentenceDurationMs: Long) = Unit
    override suspend fun checkSentenceVisibility(elementId: String) = SentenceVisibilityResult.FULLY_VISIBLE
    override suspend fun getChapterPageInfo(): ChapterInfo? = null
    override suspend fun getVisibleSentenceId(): String? = null
    override fun close() = Unit
}
