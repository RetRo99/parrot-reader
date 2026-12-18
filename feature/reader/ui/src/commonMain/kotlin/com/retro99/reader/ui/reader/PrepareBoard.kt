package com.retro99.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.tts.TtsChapterPreparationState
import com.retro99.reader.ui.tts.TtsChapterPreparationFailure
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_overlay_contents

/**
 * The boards of `design/ember/prepare/screens/` drawn by the production composables, for
 * the Ember fixture profile (`tools/ember-fixtures`).
 *
 * This is the one public entry point the fixture APK uses: the Listening sheet, the
 * chapter-audio row under More listening options, the Contents list and the delete dialog are all
 * `internal`, and widening every one of them so a screenshot tool could reach them would
 * be a worse trade than one named door. Nothing here invents a screen — it builds the same
 * [AudioSheetUi] and [PreparedChapterRowState] the reader builds and hands them to
 * [ReaderAudioSheet] and [ReaderContentsSheet].
 *
 * It is unreferenced by the app itself, and so draws nothing in the shipped product.
 *
 * @param view the board's name without its `prep-` prefix and its theme.
 */
@Composable
fun PrepareBoard(view: String) {
    when (view) {
        "chapters" -> ContentsBoard()
        "chaptersQueue" -> ContentsBoard(withQueue = true)
        "prep-contents" -> ContentsBoard(withOtherVoice = true)
        "queue" -> QueueSheetBoard(empty = false)
        "queueEmpty" -> QueueSheetBoard(empty = true)
        else -> ListeningSheetBoard(view)
    }
}

/** Every board's book, so the captures differ only by the state under test. */
private const val CHAPTER_LABEL = "6. Grass hen with Wilted Greens and Chestnuts"
private const val SENTENCE_NUMBER = 136
private const val SENTENCE_COUNT = 300
/** prep-fromHere: "Ready to sentence 226 of 300". */
private const val READY_TO = 226

@Composable
private fun ListeningSheetBoard(view: String) {
    val state = boardState(view)
    val estimate = PreparedChapterEstimate(minutes = 10, bytes = 7_100_000)
    ReaderAudioSheet(
        ui = AudioSheetUi(
            isNarration = false,
            chapterLabel = CHAPTER_LABEL,
            isPlaying = false,
            isLoading = false,
            positionMs = 0,
            totalMs = null,
            sentencePosition = TtsSentencePosition(SENTENCE_NUMBER, SENTENCE_COUNT),
            speed = 1f,
            rate = 1f,
            pitch = 1f,
            voice = boardVoice(view),
            isVoicePreparing = false,
            preparationProgress = null,
            voiceDownloadFailed = false,
            sleepRemainingMs = null,
            isAudioOnly = false,
            // Follows the theme the fixture was launched in, so the E-ink boards really
            // exercise the E-ink branches (outlined buttons, 2 dp borders, the dotted
            // prepared range) and not just the E-ink palette.
            isEink = Ember.style.isEink,
            preparedChapter = state,
            preparedChapterCloud = if (view == "prep-cloudOther") {
                PreparedChapterCloudInputs(
                    download = PreparedChapterDownloadState.AvailableInCloud,
                    cloudAudio = PreparedChapterCloudAudio(
                        sizeBytes = 4_096,
                        forCurrentSettings = false,
                        voiceLabel = "F1",
                    ),
                )
            } else {
                PreparedChapterCloudInputs()
            },
            playingPreparedVoiceLabel = "F1".takeIf { view == "prep-voiceCard" },
            preparedChapterInputs = PreparedChapterRowInputs(
                estimate = estimate,
                voiceLabel = "Heart",
                voicePackBytes = 82_000_000,
            ),
            preparedChapterRanges = boardPreparedRanges(view),
        ),
        hasNarration = false,
        canSwitchSource = false,
        actions = noActions,
        initialMoreOpen = true,
    )
}

/** One state per board, with the board's own numbers. */
private fun boardState(view: String): PreparedChapterRowState = when (view) {
    "idle" -> PreparedChapterRowState.NotPrepared()
    "slow" -> PreparedChapterRowState.NotPrepared(isSlow = true)
    "preparing" -> PreparedChapterRowState.Preparing(
        done = SENTENCE_NUMBER,
        total = SENTENCE_COUNT,
        remainingMs = 6 * 60_000L,
    )
    "queued" -> PreparedChapterRowState.Queued(
        ahead = 1,
        aheadChapterNumber = 4,
        aheadBookTitle = "The Winter Kitchen",
        aheadRemainingMs = 4 * 60_000L,
    )
    "queueFull" -> PreparedChapterRowState.QueueFull
    "addToQueue" -> PreparedChapterRowState.NotPrepared(canAddToQueue = true)
    "fromHere" -> PreparedChapterRowState.PreparingFromHere(
        startSentenceIndex = SENTENCE_NUMBER,
        readyToIndex = READY_TO,
        done = READY_TO - SENTENCE_NUMBER,
        total = SENTENCE_COUNT,
        remainingMs = 7 * 60_000L,
    )
    "cancelling" -> PreparedChapterRowState.Cancelling(done = SENTENCE_NUMBER, total = SENTENCE_COUNT)
    "ready", "delete" -> PreparedChapterRowState.Ready(bytes = 7_100_000)
    "partial" -> PreparedChapterRowState.Partly(done = 120, total = SENTENCE_COUNT)
    "other", "prep-otherVoice", "prep-voiceCard" -> PreparedChapterRowState.ReadyAnotherVoice(
        savedVoiceLabel = if (view == "other") "Heart" else "F1",
        deviceWord = "this phone",
        readLive = false,
        bytes = 7_100_000,
    )
    "prep-readLive" -> PreparedChapterRowState.ReadyAnotherVoice(
        savedVoiceLabel = "F1",
        deviceWord = "this phone",
        readLive = true,
        bytes = 7_100_000,
    )
    "prep-partlyAnother" -> PreparedChapterRowState.PartlyAnotherVoice(
        done = 120,
        total = SENTENCE_COUNT,
        savedVoiceLabel = "F1",
        canContinue = true,
    )
    "prep-partlyAnother-current" -> PreparedChapterRowState.PartlyAnotherVoice(
        done = 120,
        total = SENTENCE_COUNT,
        savedVoiceLabel = "F1",
        canContinue = false,
    )
    "busy" -> PreparedChapterRowState.PreparingAnotherChapter(
        chapterNumber = 4,
        done = 42,
        total = 100,
        remainingMs = 4 * 60_000L,
    )
    "failed" -> PreparedChapterRowState.Failed(
        reason = TtsChapterPreparationFailure.NOT_ENOUGH_SPACE,
        done = 82,
        shortfallBytes = 40_000_000,
    )
    "failedOther" -> PreparedChapterRowState.Failed(
        reason = TtsChapterPreparationFailure.SENTENCE_FAILED,
        done = 82,
    )
    "unusable" -> PreparedChapterRowState.VoiceUnusable(needsTerms = false)
    "terms" -> PreparedChapterRowState.VoiceUnusable(needsTerms = true)
    "notifications" -> PreparedChapterRowState.NotificationsBlocked
    else -> PreparedChapterRowState.NotPrepared()
}

/** The prepared range on the chapter bar, per board (design decision 5). */
private fun boardPreparedRanges(view: String): List<PreparedRange> = when (view) {
    "ready", "delete", "prep-otherVoice", "prep-readLive", "prep-voiceCard" ->
        listOf(PreparedRange(0f, 1f))
    "preparing", "cancelling" -> listOf(PreparedRange(0f, SENTENCE_NUMBER.toFloat() / SENTENCE_COUNT))
    "partial" -> listOf(PreparedRange(0f, 120f / SENTENCE_COUNT))
    // prep-fromHere: the fill starts at the sentence being read and reaches 226 of 300.
    "fromHere" -> listOf(PreparedRange(SENTENCE_NUMBER.toFloat() / SENTENCE_COUNT, READY_TO.toFloat() / SENTENCE_COUNT))
    else -> emptyList()
}

/** `prep-unusable` draws the voice as not downloaded; every other board has it installed. */
private fun boardVoice(view: String) = TtsVoice(
    id = "kokoro:heart",
    name = "Heart",
    locale = "en",
    isNeural = true,
    isDownloaded = view != "unusable",
    downloadSizeBytes = 82_000_000,
)

/** The `prep-queue` board, and its empty state. No "While charging" section: phase C. */
@Composable
private fun QueueSheetBoard(empty: Boolean) {
    val entries = if (empty) {
        emptyList()
    } else {
        listOf(
            ChapterAudioQueueEntry(
                jobId = "now",
                chapterHref = "c4.xhtml",
                chapterTitle = "4. Stocks and Sauces",
                bookTitle = "The Winter Kitchen",
                startSentenceIndex = 0,
                isRunning = true,
            ),
            ChapterAudioQueueEntry(
                jobId = "next-1",
                chapterHref = "c6.xhtml",
                chapterTitle = CHAPTER_LABEL,
                bookTitle = "The Winter Kitchen",
                startSentenceIndex = SENTENCE_NUMBER - 1,
                isRunning = false,
            ),
            ChapterAudioQueueEntry(
                jobId = "next-2",
                chapterHref = "c7.xhtml",
                chapterTitle = "7. The Long Table",
                bookTitle = "The Winter Kitchen",
                startSentenceIndex = 0,
                isRunning = false,
            ),
            ChapterAudioQueueEntry(
                jobId = "next-3",
                chapterHref = "c12.xhtml",
                chapterTitle = "12. The Return",
                bookTitle = "The Lantern Ferry",
                startSentenceIndex = 0,
                isRunning = false,
            ),
        )
    }
    ChapterAudioQueueSheet(
        ui = chapterAudioQueueUi(
            entries = entries,
            running = if (empty) null else ChapterAudioQueueProgress(126, 300, 4 * 60_000L),
            bookStorageEnabled = true,
        ),
        isEink = Ember.style.isEink,
        actions = ChapterAudioQueueActions(onDismiss = {}),
    )
}

@Composable
private fun ContentsBoard(withQueue: Boolean = false, withOtherVoice: Boolean = false) {
    val titles = listOf(
        "A Kitchen in Winter",
        "Bread and Salt",
        "The Smoke Room",
        "Stocks and Sauces",
        "Small Birds",
        "Grass hen with Wilted Greens and Chestnuts",
        "The Long Table",
        "Sweet Things",
        "Leftovers",
    )
    val toc = titles.mapIndexed { index, title ->
        TocItemUiModel(title = "${index + 1}. $title", href = "c${index + 1}.xhtml", level = 0)
    }
    // Chapters 1 and 2 are ready; chapter 4 is being prepared; chapter 6 is being read.
    val statuses = contentsChapterStatuses(
        hrefs = toc.map { item -> item.href },
        readyHrefs = setOf("c1.xhtml", "c2.xhtml") + if (withOtherVoice) setOf("c3.xhtml") else emptySet(),
        preparation = TtsChapterPreparationState.Running(
            chapterHref = "c4.xhtml",
            done = 42,
            total = 100,
        ),
        anotherVoiceHrefs = if (withOtherVoice) setOf("c3.xhtml") else emptySet(),
        // prep-chaptersQueue: chapters 7, 8 and 9 waiting their turn.
        queuedHrefs = if (withQueue) listOf("c7.xhtml", "c8.xhtml", "c9.xhtml") else emptyList(),
    )
    Column(Modifier.fillMaxSize().background(Ember.colors.bg).statusBarsPadding().padding(top = 24.dp)) {
        Text(
            stringResource(StringRes.reader_overlay_contents),
            style = Ember.type.screenTitle,
            color = Ember.colors.ink,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        // prep-chaptersQueue's card: the three chapters after the one being read that
        // are neither ready nor already queued — 10, 11 and 12 on this board.
        if (withQueue) {
            ContentsPrepareAheadCard(
                hrefs = listOf("c10.xhtml", "c11.xhtml", "c12.xhtml"),
                isEink = Ember.style.isEink,
                onPrepare = {},
            )
        }
        if (contentsShowsAudioLegend(statuses)) ContentsAudioLegend(Ember.style.isEink)
        ContentsChaptersTab(
            toc = toc,
            expandedGroups = emptySet(),
            currentFlatIndex = 5,
            chapterInfo = null,
            chapterReadingTimeInfo = null,
            resourceProgression = null,
            isEink = Ember.style.isEink,
            onToggleGroup = {},
            onNavigateToHref = {},
            modifier = Modifier.weight(1f).fillMaxWidth(),
            audioStatuses = statuses,
        )
    }
}

/** Nothing on a board is pressed, so every action is a no-op. */
private val noActions = AudioSheetActions(
    onDismiss = {},
    onStop = {},
    onPlayPause = {},
    onSeek = {},
    onSkipBack = {},
    onSkipForward = {},
    onPreviousChapter = {},
    onNextChapter = {},
    onSpeed = {},
    onRate = {},
    onPitch = {},
    onChangeVoice = {},
    onSelectSource = {},
    onAudioOnly = {},
    onStartSleepTimer = {},
    onCancelSleepTimer = {},
    onSleepAtChapterEnd = {},
    onPrepareChapter = {},
    onCancelChapterPreparation = {},
    onDeletePreparedChapter = {},
)
