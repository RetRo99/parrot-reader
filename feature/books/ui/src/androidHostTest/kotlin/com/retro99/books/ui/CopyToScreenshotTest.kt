package com.retro99.books.ui

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.base.ui.IntentDispatcher
import com.retro99.base.ui.testing.Shot
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.model.BookType
import com.retro99.books.ui.detail.BookCopySheets
import com.retro99.books.ui.detail.BookCopyViewState
import com.retro99.books.ui.detail.BookManageSheet
import com.retro99.books.ui.detail.CopyFormatOption
import com.retro99.books.ui.detail.CopyMatch
import com.retro99.books.ui.detail.CopyProgress
import com.retro99.books.ui.detail.CopyStage
import com.retro99.books.ui.detail.CopyStep
import com.retro99.books.ui.detail.CopyServerTarget
import com.retro99.books.ui.detail.CopyTarget
import com.retro99.books.ui.detail.ServerTargetStatus
import com.retro99.books.ui.detail.detailMedia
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

/** "Copy to…" into Parrot Cloud (design/CROSS_SERVER_COPY_DESIGN.md boards Entry to Progress). */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CopyToScreenshotTest(private val shot: Shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(Shot.PhoneNight, Shot.PhoneLandNight, Shot.TabletNight, Shot.DesktopNight)
            .map { arrayOf<Any>(it) }

        private val base = BookCopyViewState(
            title = "Pride and Prejudice",
            sourceKind = "Storyteller",
            target = CopyTarget.Possible(BookType.READALOUD, 4_200_000, audiobookLeftOut = true),
        )
    }

    @Before
    fun provideAnalytics() {
        startKoin { modules(module { single<Analytics> { RecordingAnalytics() } }) }
    }

    @After
    fun closeKoin() = stopKoin()

    private fun sheet(name: String, state: BookCopyViewState) = shot.capture(name) { BookCopySheets(state) {} }

    @Test
    fun entry() = shot.capture("CopyEntry") {
        val state = sampleDetailState()
        BookManageSheet(state, state.detailMedia(), IntentDispatcher {}, onDismiss = {}, showCopyTo = true)
    }

    @Test
    fun target() = sheet("CopyTarget", base.copy(step = CopyStep.Targets))

    @Test
    fun formats() = sheet(
        "CopyFormats",
        base.copy(
            step = CopyStep.Formats,
            formats = listOf(
                CopyFormatOption(BookType.EBOOK, 1_100_000, keepable = true),
                CopyFormatOption(BookType.READALOUD, 4_200_000, keepable = true),
                CopyFormatOption(BookType.AUDIOBOOK, 310_000_000, keepable = false),
            ),
            selectedFormat = BookType.READALOUD,
        ),
    )

    @Test
    fun duplicate() = sheet(
        "CopyDuplicate",
        base.copy(
            step = CopyStep.Duplicate,
            match = CopyMatch("parrot:abc", "Pride and Prejudice", listOf("Jane Austen"), confident = true),
        ),
    )

    @Test
    fun rights() = sheet("CopyRights", base.copy(step = CopyStep.Rights, selectedFormat = BookType.READALOUD))

    @Test
    fun progress() = shot.capture("CopyProgress") {
        copyDetailContent(base.copy(progress = CopyProgress("job-1", CopyStage.Getting)))
    }

    @Test
    fun failed() = shot.capture("CopyFailed") {
        copyDetailContent(
            copy = base.copy(progress = CopyProgress("job-1", CopyStage.Failed, CopyJobFailure.DownloadFailed)),
        )
    }

    private val library = BookCopyViewState(
        title = "Pride and Prejudice",
        sourceKind = "Parrot Cloud",
        targetKind = "Storyteller",
        fromLibrary = true,
        servers = listOf(CopyServerTarget("st-1", "Storyteller", 1_100_000, ServerTargetStatus.Possible)),
    )

    @Test
    fun targetLibrary() = sheet("CopyTargetLibrary", library.copy(step = CopyStep.Targets))

    @Test
    fun targetNoPermission() = sheet(
        "CopyTargetNoPermission",
        library.copy(
            step = CopyStep.Targets,
            servers = listOf(CopyServerTarget("st-1", "Storyteller", 1_100_000, ServerTargetStatus.NoPermission)),
        ),
    )

    @Test
    fun duplicateStoryteller() = sheet(
        "CopyDuplicateStoryteller",
        library.copy(
            step = CopyStep.Duplicate,
            match = CopyMatch("storyteller:st-1:u1", "Pride and Prejudice", listOf("Jane Austen"), confident = false),
        ),
    )

    @Test
    fun sendingStoryteller() = shot.capture("CopySendingStoryteller") {
        copyDetailContent(
            copy = library.copy(
                progress = CopyProgress("job-2", CopyStage.Sending, sentBytes = 450_000, totalBytes = 1_100_000),
            ),
        )
    }

    @Test
    fun resumedStoryteller() = shot.capture("CopyResumedStoryteller") {
        copyDetailContent(
            copy = library.copy(
                progress = CopyProgress("job-2", CopyStage.Sending, sentBytes = 682_000, totalBytes = 1_100_000, resumed = true),
            ),
        )
    }

    @Test
    fun failedStoryteller() = shot.capture("CopyFailedStoryteller") {
        copyDetailContent(
            copy = library.copy(progress = CopyProgress("job-2", CopyStage.Failed, CopyJobFailure.UploadFailed)),
        )
    }
}
