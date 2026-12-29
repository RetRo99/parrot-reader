package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.ChapterPreparationOffer
import com.retro99.base.ui.BaseIntent
import com.retro99.reader.ui.model.PositionSettleUi
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.model.ReaderSettingsUiModel
import com.retro99.reader.ui.tts.ArturOfferAnswer
import com.retro99.reader.ui.tts.NeuralVoicePackage

sealed interface ReaderIntent : BaseIntent {
    data class PromptVisible(val operation: com.retro99.analytics.api.UsageOperation) : ReaderIntent
    data class FeatureVisible(val feature: com.retro99.analytics.api.UsageFeature, val available: Boolean = true) : ReaderIntent
    data object ToggleBookSearch : ReaderIntent

    /** The reader screen started or stopped (app foreground or background). */
    data class ReaderVisibilityChanged(val visible: Boolean) : ReaderIntent

    data class SearchBook(val query: String, val submitOnly: Boolean = false) : ReaderIntent
    data object SubmitBookSearch : ReaderIntent
    data object ClearBookSearchRecents : ReaderIntent
    data object CloseBookSearch : ReaderIntent
    data object PreviousSearchResult : ReaderIntent
    data object NextSearchResult : ReaderIntent
    data object ReturnToSearchOrigin : ReaderIntent
    data object ToggleFindBar : ReaderIntent

    /**
     * Reveals the matches after the spoiler boundary. With [stepNext], continues stepping
     * from the find bar's "Continue into the rest of the book?" prompt.
     */
    data class RevealSearchAhead(val stepNext: Boolean = false) : ReaderIntent

    data object DismissSearchContinuePrompt : ReaderIntent
    data class UpdateSearchDecorations(val accent: Int, val soft: Int, val onAccent: Int, val eink: Boolean) : ReaderIntent

    data class GoToSearchResult(val result: ReaderSearchResult) : ReaderIntent

    data class SeekToChapterProgress(val progression: Double) : ReaderIntent
    /** A time into the Contents chapter's narration that falls in another of its files. */
    data class SeekInNarrationChapter(val chapterMs: Long) : ReaderIntent

    /** Returns to where the reader was before the last chapter or bookmark jump. */
    data object ReturnToJumpOrigin : ReaderIntent
    data object ReturnToReadingPlace : ReaderIntent
    data object StayAtReadingPlace : ReaderIntent
    data object ReadingControlsLearned : ReaderIntent
    data class SeekToBookProgress(val progression: Double) : ReaderIntent

    /** The return dot's Back (R3): to the last place the reader left by a jump. */
    data object ReturnBack : ReaderIntent

    /** The return dot's Forward (R3): undoes a Back. */
    data object ReturnForward : ReaderIntent

    /** A tab of the Book panel (R3): opens the panel on it, or switches to it. */
    data class SelectBookTab(val tab: BookTab) : ReaderIntent

    /** The pill's close: forgets the jump or search origin without moving the reader. */
    data class DismissOrigin(val search: Boolean) : ReaderIntent

    /** Shows the now-playing card for [source]; starts playback only when [autoPlay] is set. */
    data class StartListening(
        val source: ListenSource,
        val autoPlay: Boolean = true,
    ) : ReaderIntent

    /** Switches between narration and device voice on books that have both. */
    data class SwitchListenSource(val source: ListenSource) : ReaderIntent

    data object ToggleListenSheet : ReaderIntent

    data class PreviewListeningStart(val point: ListeningStartPoint) : ReaderIntent

    data class PlayListeningFrom(val point: ListeningStartPoint) : ReaderIntent

    /** Picking a synthesizer from Listening also selects the read-aloud source. */
    data class ChooseListeningVoice(val voiceId: String?) : ReaderIntent

    /** Opens or closes the "Chapter audio" queue sheet. */
    data object ToggleChapterAudioQueue : ReaderIntent

    /** Takes one chapter out of the queue; the active one is stopped first. */
    data class RemoveFromChapterAudioQueue(val jobId: String) : ReaderIntent

    /** The running chapter's Stop: out of the queue, and automatic preparation holds (RA-26). */
    data class StopInChapterAudioQueue(val jobId: String) : ReaderIntent

    /** Empties the queue and stops the one preparing now. Prepared audio is untouched. */
    data object ClearChapterAudioQueue : ReaderIntent

    /** The Contents card's "Prepare next 3": queue these chapters, in this order. */
    data class PrepareNextChapters(val hrefs: List<String>) : ReaderIntent

    data class ExportChapterAudio(val href: String, val title: String) : ReaderIntent
    data object CloseChapterAudioExport : ReaderIntent
    data object SaveChapterAudioExport : ReaderIntent

    data object StopListening : ReaderIntent

    /** "Back to the voice": the page goes to the sentence read aloud and follows it again. */
    data object BackToVoice : ReaderIntent

    /** The page's viewport changed height while listening: the page is cut again, and the sentence may land on the next page. */
    data object ViewportResized : ReaderIntent
    data object SavedPageViewportChanged : ReaderIntent

    data class UpdateSettings(
        val settings: ReaderSettingsUiModel,
    ) : ReaderIntent

    data object ToggleSettings : ReaderIntent

    data object Close : ReaderIntent
    data object CloseToLibrary : ReaderIntent

    /**
     * Retry loading the publication after an error.
     */
    data object Retry : ReaderIntent

    /**
     * Navigate to app settings screen.
     */
    data object OnSettingsClicked : ReaderIntent

    /**
     * Navigate to the next page.
     */
    data object GoToNextPage : ReaderIntent

    /**
     * Navigate to the previous page.
     */
    data object GoToPreviousPage : ReaderIntent

    /**
     * User chose to use the local position when a conflict was detected.
     */
    data object UseLocalPosition : ReaderIntent

    /**
     * User chose to use the remote position when a conflict was detected.
     */
    data object UseRemotePosition : ReaderIntent

    /**
     * The quiet settle bar reached its six seconds (or e-ink page turn is pending)
     * without an answer; nothing is written and no message is owed (spec §2).
     */
    data class DismissSettleBar(val shown: PositionSettleUi) : ReaderIntent
    data class ChooseSettlePosition(val shown: PositionSettleUi) : ReaderIntent

    /** "Continue" in the linked resume prompt: jump to the other copy's place. */
    data object ContinueLinkedResume : ReaderIntent

    /** "Stay here" in the linked resume prompt. */
    data object StayLinkedResume : ReaderIntent

    /** "Compare all" in the linked resume prompt: open the positions panel. */
    data object CompareLinkedPositions : ReaderIntent

    // Table of Contents intents

    /**
     * Toggle the Contents sheet on the Chapters tab (closes it when already open).
     */
    data object ToggleToc : ReaderIntent

    /** Contents sits beside the page instead of over it (wide web windows): jumps leave it open. */
    data class SetContentsDocked(val docked: Boolean) : ReaderIntent

    /** The web's panels dock beside the page (pinned) or float over it; remembered. */
    data class SetPanelPinned(val pinned: Boolean) : ReaderIntent

    /** Expands or collapses a TOC group in the Contents sheet. */
    data class ToggleContentsGroup(val flatIndex: Int) : ReaderIntent

    /** The reader picked a tab of the open Contents sheet. */
    data class SelectContentsTab(val tab: ContentsTab) : ReaderIntent

    /**
     * Navigate to a specific chapter from the TOC.
     *
     * @param href The href of the chapter to navigate to
     * @param currentPosition The current position before navigation (for the jump origin)
     */
    data class GoToChapter(
        val href: String,
        val currentPosition: PositionUiModel?,
    ) : ReaderIntent

    data object GoToNextChapter : ReaderIntent

    data object GoToPreviousChapter : ReaderIntent

    data class GoToChapterAndPlay(val href: String, val currentPosition: PositionUiModel?) : ReaderIntent

    data object GoToNextChapterAndPlay : ReaderIntent

    data object GoToPreviousChapterAndPlay : ReaderIntent

    // Media control intents for ReadAloud books

    /**
     * Toggle audio playback (play/pause).
     */
    data object TogglePlayback : ReaderIntent

    /** The notice's action after Play turned the page back: go back to where the reader was and read from there (QA-BUG-0724). */
    data object ReadFromWhereYouWere : ReaderIntent

    /** The notice's snackbar went (timed out or closed): the notice is old now. */
    data object DismissPlayBackNotice : ReaderIntent

    /** The "couldn't go back" message went. */
    data object DismissPlayBackFailed : ReaderIntent

    data class SelectTtsVoice(val voiceId: String?) : ReaderIntent

    data class DownloadNeuralVoicePackage(
        val voicePackage: NeuralVoicePackage,
    ) : ReaderIntent

    /** Download the latest manifest version of an already-installed neural voice pack. */
    data class UpdateNeuralVoicePackage(
        val voicePackage: NeuralVoicePackage,
    ) : ReaderIntent

    data class DeleteNeuralVoicePackage(
        val voicePackage: NeuralVoicePackage,
    ) : ReaderIntent

    data class RetryTtsVoicePreparation(
        val voicePackage: NeuralVoicePackage,
    ) : ReaderIntent

    data object AcceptSupertonicTermsAndDownload : ReaderIntent

    data class PreviewTtsVoice(val voiceId: String?, val text: String) : ReaderIntent

    data object StopTtsPreview : ReaderIntent

    data object OpenVoiceSettings : ReaderIntent

    /** The speech server was set up, changed or removed: read the voice list again. */
    data object RefreshTtsVoices : ReaderIntent

    data class AnswerChapterPreparationOffer(val offer: ChapterPreparationOffer, val prepare: Boolean) : ReaderIntent

    data class RetryOfferedChapterPreparation(val offer: ChapterPreparationOffer) : ReaderIntent

    data object CloseVoiceSettings : ReaderIntent

    /** "Download now" on the mobile data question: the waiting pack download starts (QA-BUG-0195). */
    data object ConfirmMobileDataDownload : ReaderIntent

    /** "Download on Wi-Fi only" (the default): the waiting pack download does not start. */
    data object DeclineMobileDataDownload : ReaderIntent

    /** The answer to the one-time artur offer: a button, or a scrim tap or back press (which keeps the offer). */
    data class AnswerArturOffer(val answer: ArturOfferAnswer) : ReaderIntent

    /** Cancels an in-flight voice package download. */
    data object CancelTtsVoicePreparation : ReaderIntent

    /** Prepares the audio of the chapter on screen, so it plays with no waiting. */
    data object PrepareChapter : ReaderIntent

    data object ContinueChapterPreparation : ReaderIntent

    data object ReadPreparedChapterLive : ReaderIntent

    data object UsePreparedChapterAudio : ReaderIntent

    data object PrepareRestWithSavedVoice : ReaderIntent

    /** RA-35: this book's preparation moves to the voice selected now. */
    data object PrepareInChosenVoice : ReaderIntent

    data object CancelChapterPreparation : ReaderIntent

    data object DeletePreparedChapter : ReaderIntent

    /** Deletes only this phone's copy of the chapter's audio; Parrot Cloud keeps its own. */
    data object DeletePreparedChapterFromThisPhone : ReaderIntent

    /** Fetch a chapter another device prepared. Only ever from a press. */
    data object DownloadPreparedChapter : ReaderIntent

    /** Run 5, place B: the card's Download (every chapter Dropbox holds in the chosen voice). */
    data object DownloadDropboxAudio : ReaderIntent

    /** Run 5, place A: Turn on (or Allow Parrot to save to Dropbox). */
    data object TurnOnDropboxSharing : ReaderIntent

    /** Run 5, place A: Not now. */
    data object DismissDropboxOffer : ReaderIntent

    /** "Previously...": read [text] aloud in the chosen voice. */
    data class PreviouslyListen(val text: String) : ReaderIntent
    data object PreviouslyStop : ReaderIntent
    data object PreviouslyClose : ReaderIntent

    /** Something done in the "Ask this book" sheet, or its menu entry. */
    data class Ask(val action: com.retro99.reader.ui.ask.AskAction) : ReaderIntent

    /** To the cloud account screen, where the allowance and its breakdown are. */
    data object ManageCloudStorage : ReaderIntent

    /** "Turn on" on a prepared chapter's backup line: the upload consent. */
    data object TurnOnCloudUploads : ReaderIntent

    /** Accepts the Supertonic terms, then downloads and selects the given voice. */
    data class AcceptSupertonicTermsAndSelect(val voiceId: String) : ReaderIntent

    data class SetTtsRate(val rate: Float) : ReaderIntent

    data class SetTtsPitch(val pitch: Float) : ReaderIntent

    /** "Allow notifications" on that row, when a refusal is what stops preparing. */
    data object AllowPreparationNotifications : ReaderIntent

    data class SetTtsEnabled(val enabled: Boolean) : ReaderIntent

    /**
     * Toggle between the EPUB text view and the audiobook-style audio-only UI.
     */
    data object ToggleAudioOnlyMode : ReaderIntent

    /** The Listen sheet's Cast switch. */
    data object ToggleCast : ReaderIntent

    /** "Try again" after Cast could not read the book. */
    data object RetryCast : ReaderIntent
    data object ShowCastVoices : ReaderIntent
    data object HideCastVoices : ReaderIntent

    /** A voice for a character; a null [voiceId] gives the choice back to Cast. */
    data class PickCastVoice(val characterId: Long, val voiceId: String?) : ReaderIntent

    /** "This is..." in the selection card: [before] and [quote] are the selected text and the text just ahead of it. */
    data class OpenCastThisIs(val href: String, val before: String, val quote: String) : ReaderIntent
    data object DismissCastThisIs : ReaderIntent

    /** The answer on the "This is..." sheet: a known person, a new one by [newName], or nobody (both null). */
    data class ChooseCastSpeaker(val characterId: Long?, val newName: String? = null) : ReaderIntent

    /**
     * Seek to a specific audio position.
     *
     * @param audioTimestampMs The audio position in milliseconds
     */
    data class SeekTo(val audioTimestampMs: Long) : ReaderIntent

    /**
     * Set the playback speed.
     *
     * @param speed The playback speed (e.g., 0.5, 1.0, 1.5, 2.0)
     */
    data class SetPlaybackSpeed(val speed: Float) : ReaderIntent

    /**
     * Start or replace the active sleep timer.
     *
     * @param durationMs The duration in milliseconds before playback pauses.
     */
    data class StartSleepTimer(val durationMs: Long) : ReaderIntent

    /** Start the timer with the reader's own minutes, and remember them. */
    data class StartCustomSleepTimer(val minutes: Int) : ReaderIntent

    /** More time on the running timer. */
    data object ExtendSleepTimer : ReaderIntent

    /**
     * Cancel the active sleep timer.
     */
    data object CancelSleepTimer : ReaderIntent

    /** "End of ch.": pause after the chapter's last sentence (RA-39). */
    data object SleepAtChapterEnd : ReaderIntent

    /**
     * Dismiss the sleep timer ending soon prompt without changing the timer.
     */
    data object DismissSleepTimerWarning : ReaderIntent

    /**
     * Skip forward by a specified amount.
     *
     * @param milliseconds The amount to skip forward in milliseconds
     */
    data class SkipForward(val milliseconds: Long = com.retro99.reader.ui.audiobook.PlaybackSkip.MS) : ReaderIntent

    /**
     * Skip backward by a specified amount.
     *
     * @param milliseconds The amount to skip backward in milliseconds
     */
    data class SkipBackward(val milliseconds: Long = com.retro99.reader.ui.audiobook.PlaybackSkip.MS) : ReaderIntent

    /**
     * Set the highlight color for ReadAloud text highlighting.
     *
     * @param colorArgb The highlight color as ARGB Int value
     */
    data class SetHighlightColor(val colorArgb: Int) : ReaderIntent

    /**
     * Dismiss the "no audio available" snackbar message.
     */
    data object DismissNoAudioMessage : ReaderIntent

    data object DismissTtsVoiceFellBack : ReaderIntent

    data object RetryTtsPlayback : ReaderIntent

    data object DismissTtsPlaybackFailed : ReaderIntent

    data object DismissTtsVoiceMissing : ReaderIntent

    data object RetryPositionSave : ReaderIntent

    // Bookmarks, highlights and notes

    /** Toggle the Contents sheet on the Saved tab (closes it when already open). */
    data object ToggleBookmarks : ReaderIntent

    data class Saved(val action: com.retro99.reader.ui.reader.saved.SavedAction) : ReaderIntent

    /** The pronunciation sheet: fixing how a word is said, and the book's list of fixes. */
    data class Pronunciation(val action: PronunciationAction) : ReaderIntent

    data class Comic(val action: com.retro99.reader.ui.reader.comic.ComicAction) : ReaderIntent
}

enum class ListenSource { NARRATION, DEVICE_VOICE }
