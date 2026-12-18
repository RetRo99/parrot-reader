package com.retro99.parrot

import com.github.michaelbull.result.get
import com.retro99.base.ui.compose.ThemeMode
import com.retro99.base.ui.platform.isEinkDisplay
import com.retro99.home.ui.deeplink.DeepLinkHandler
import com.retro99.parrot.widget.ContinueReadingSnapshot
import com.retro99.parrot.widget.continueReadingSnapshot
import com.retro99.parrot.widget.isContinueReadingLink
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.usecase.ObserveCurrentlyReadingUseCase
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.statistics.domain.usecase.GetReadingStreakUseCase
import kotlin.experimental.ExperimentalNativeApi
import kotlin.time.Clock
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.retro99.reader.ui.playback.coverPngBytes
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import org.koin.mp.KoinPlatform
import platform.Foundation.NSData
import platform.Foundation.dataWithBytes
import platform.Foundation.NSUserDefaults

/**
 * Feeds the iPhone "Continue reading" widget (iosApp/ParrotWidget) from the same use cases as
 * Android's ContinueReadingWidget, and opens the reader for the widget's tap.
 *
 * The snapshot follows every saved reading position of the continue-reading book (the use case
 * takes its progress from there) and the app going to the background.
 */
object ContinueReadingWidgetBridge {
    private val scope = MainScope()
    private var onSnapshot: ((ContinueReadingSnapshot) -> Unit)? = null

    /** Sends the snapshot now and whenever the continue-reading book or the app's theme changes. Once per process. */
    fun start(onSnapshot: (ContinueReadingSnapshot) -> Unit) {
        if (this.onSnapshot != null) return
        this.onSnapshot = onSnapshot
        ensureKoin()
        scope.launch { bookAndTheme().collect { (book, theme) -> send(book, theme) } }
        runSelfTestIfRequested()
    }

    /** Sends the snapshot again, for the streak and anything the flow did not see (app to background). */
    fun refresh() {
        if (onSnapshot == null) return
        scope.launch { bookAndTheme().first().let { (book, theme) -> send(book, theme) } }
    }

    private fun bookAndTheme(): Flow<Pair<CurrentlyReadingDomainModel?, ThemeMode?>> = combine(
        KoinPlatform.getKoin().get<ObserveCurrentlyReadingUseCase>()(),
        KoinPlatform.getKoin().get<Preferences>().observeStringOrNull(PreferencesKey.ThemeMode),
    ) { book, theme -> book to ThemeMode.fromKey(theme) }

    /**
     * A server cover for the widget, through the app's image loader, which already sends the
     * library server's sign-in (the same path as the lock screen's artwork). Only the picture
     * leaves here; the sign-in stays in the app. Null when it cannot be had.
     */
    @OptIn(ExperimentalForeignApi::class)
    fun loadCover(url: String, bookUuid: String?, onLoaded: (NSData?) -> Unit) {
        ensureKoin()
        scope.launch {
            val bytes = runCatching { coverPngBytes(url, cacheKey = bookUuid) }.getOrNull()
            onLoaded(bytes?.usePinned { NSData.dataWithBytes(it.addressOf(0), bytes.size.toULong()) })
        }
    }

    /** Opens the reader for a `parrot://reader` link; false for any other URL. */
    fun handleDeepLink(uri: String): Boolean {
        if (!isContinueReadingLink(uri)) return false
        ensureKoin()
        // Waits for the app's navigation, which a cold start from the widget has not built yet.
        scope.launch { KoinPlatform.getKoin().get<DeepLinkHandler>().handleDeepLinkWhenObserved(uri) }
        return true
    }

    private suspend fun send(book: CurrentlyReadingDomainModel?, themeMode: ThemeMode?) {
        val streak = KoinPlatform.getKoin().get<GetReadingStreakUseCase>()().get()?.currentStreak ?: 0
        onSnapshot?.invoke(continueReadingSnapshot(book, streak, themeMode, isEinkDisplay()))
    }

    /**
     * Debug builds only. `-ParrotWidgetTheme day` stores the app's theme setting (system, night,
     * day or eink) as Settings would. `-ParrotWidgetProgress 0.42`: once a continue-reading book is
     * saved (open one with `-ParrotOpenBook`), saves a reading position at that progress, as the reader's next save would.
     */
    @OptIn(ExperimentalNativeApi::class)
    private fun runSelfTestIfRequested() {
        if (!kotlin.native.Platform.isDebugBinary) return
        NSUserDefaults.standardUserDefaults.stringForKey("ParrotWidgetTheme")?.let { key ->
            ThemeMode.fromKey(key)?.let { KoinPlatform.getKoin().get<Preferences>().putString(PreferencesKey.ThemeMode, it.key) }
            println("WidgetSelfTest: theme $key")
        }
        val progress = NSUserDefaults.standardUserDefaults.stringForKey("ParrotWidgetProgress")?.toDoubleOrNull() ?: return
        scope.launch {
            val settings = KoinPlatform.getKoin().get<ReaderSettingsRepository>()
            val positions = KoinPlatform.getKoin().get<ServerPositionLocalSource>()
            val book = withTimeoutOrNull(SELF_TEST_WAIT_MS) {
                while (settings.getCurrentlyReading() == null) delay(1_000)
                settings.getCurrentlyReading()
            }
            if (book == null) return@launch println("WidgetSelfTest: no continue-reading book saved")
            val saved = positions.getPosition(book.bookUuid).get()
            val position = saved ?: ServerPosition(
                bookUuid = book.bookUuid, serverId = book.serverId, timestamp = null, createdAt = null,
                updatedAt = null, locatorHref = null, locatorType = null, locatorTitle = null,
                locatorTarget = null, audioTimestampMs = null, chapterIndex = null, progression = null,
                totalChapters = null, totalDurationMs = null, totalProgression = null, position = null,
            )
            positions.savePosition(
                position.copy(totalProgression = progress, timestamp = Clock.System.now().toEpochMilliseconds()),
            )
            println("WidgetSelfTest: moved ${book.bookTitle} from ${position.totalProgression} to $progress")
        }
    }

    private const val SELF_TEST_WAIT_MS = 5 * 60 * 1_000L
}
