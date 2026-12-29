package com.retro99.reader.ui.reader.saved

import com.retro99.dictionary.dictionaryWord
import com.retro99.saved.ui.selection.SelectionMenuConfig
import com.retro99.saved.ui.selection.SelectionOpening
import com.retro99.reader.ui.navigator.PageText
import com.retro99.reader.ui.tts.SpeakWordState
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedFilter
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedSyncState

/** Bookmarks, highlights and notes of the open book, and the reader's saved-item UI. */
data class ReaderSavedState(
    /** This book's items (linked copies included), in book order. */
    val items: List<SavedItem> = emptyList(),
    /** Items whose text starts on the current page. */
    val onPageIds: Set<String> = emptySet(),
    /** The reader's text selection, while our toolbar shows. */
    val selection: ReaderTextSelection? = null,
    val menuConfig: SelectionMenuConfig = SelectionMenuConfig(),
    val automaticOpening: SelectionOpening? = null,
    val previewTranslation: SentenceSheetState? = null,
    val selectionTranslationExpanded: Boolean = false,
    val selectionWordUnavailable: Boolean = false,
    /** The selection panel offers "Read from here" (the platform can). */
    val canReadFromHere: Boolean = false,
    val definition: com.retro99.dictionary.DefinitionState? = null,
    /** Look up's sheet is up: waiting for the definition, or saying what the built-in dictionary cannot give (QA-BUG-2420). */
    val lookUp: LookUpSheetState? = null,
    /** "Who is this?" for the selected name, from the text before the reading position. */
    val xray: XRayState? = null,
    val dictionaryEntry: com.retro99.dictionary.DictionaryEntry? = null,
    val dictionarySelection: ReaderTextSelection? = null,
    val dictionarySaved: Boolean = false,
    val dictionarySaveFailed: Boolean = false,
    /** The selection card offers Translate (the platform has one and the person has not turned it off). */
    val translateOffered: Boolean = false,
    /** The first-Translate sheet is up: the text is about to leave the device. */
    val translateNotice: Boolean = false,
    /** The selection card offers "Translate sentence": language mode is on for this book and the platform has an engine. */
    val sentenceOffered: Boolean = false,
    /** The sentence sheet, or null. */
    val sentence: SentenceSheetState? = null,
    /** This book's language mode, the language to translate into, and whether the Listen sheet shows the rows at all. */
    val languageMode: com.retro99.base.ui.translate.LanguageMode = com.retro99.base.ui.translate.LanguageMode.Off,
    val languageTarget: String = "en",
    val languageModeAvailable: Boolean = false,
    /** Read-aloud here can speak translations (bilingual, Listen translated); false on iPhone and web. */
    val readsTranslations: Boolean = false,
    /** It also reads each sentence and then its translation (bilingual); the web reads only Listen translated. */
    val readsBilingual: Boolean = false,
    /** The browser says the pair (book language to target) can be translated, now or after a download; always true off the web. Listen translated shows only then. */
    val listenOffered: Boolean = true,
    /** Why bilingual reading leaves translations out right now (no voice, no model), or null. */
    val bilingualHint: com.retro99.reader.ui.tts.BilingualHint? = null,
    val speakWord: SpeakWordStatus = SpeakWordStatus(),
    val detailId: String? = null,
    /** Text the Quote card sheet is open for, taken from the page selection (not a saved highlight). */
    val quoteCardText: String? = null,
    val noteEditorId: String? = null,
    val selectionNoteDraft: SelectionNoteDraft? = null,
    val bar: SavedBar? = null,
    /** Remembered for the session. */
    val filter: SavedFilter = SavedFilter.All,
    val isEditing: Boolean = false,
    val isExportVisible: Boolean = false,
    val syncState: SavedSyncState = SavedSyncState.Unknown,
    /** The colour "Note" highlights in: the one used last. */
    val lastColor: HighlightColor = HighlightColor.Default,
    /** Something the UI must do once, like copying text. */
    val effect: SavedEffect? = null,
    /** Bookmark ticks on the progress strip: whole-book fractions. */
    val bookmarkTicks: List<Double> = emptyList(),
) {
    /** The bookmark on this page: fills the toolbar icon and shows the ribbon. */
    val pageBookmark: SavedItem?
        get() = items.firstOrNull { item -> item.type == SavedItemType.Bookmark && item.id in onPageIds }

    val showsSaveWordSheet: Boolean
        get() = selection != null && (automaticOpening == SelectionOpening.SaveWord || selectionWordUnavailable)

    internal fun savedWordItem(headword: String): SavedItem? = items.firstOrNull {
        it.type == SavedItemType.Word && it.word?.headword.equals(headword, ignoreCase = true)
    }

    val detail: SavedItem? get() = detailId?.let { id -> items.firstOrNull { item -> item.id == id } }

    val noteEditorItem: SavedItem?
        get() = selectionNoteDraft?.item ?: noteEditorId?.let { id -> items.firstOrNull { item -> item.id == id } }
}

/** A selection note stays out of Saved until its editor commits it. */
data class SelectionNoteDraft(val selection: ReaderTextSelection, val item: SavedItem, val text: String = item.note.orEmpty())

/** The card and the title of the chapter the name first appeared in (the contents' title, not the file's). */
data class XRayState(
    val card: com.retro99.reader.domain.xray.XRayCard,
    val firstTitle: String?,
    /** The chapter title of each of [card]'s quotes, in the same order. */
    val quoteTitles: List<String?> = emptyList(),
)

/** A selection on the page: its text and where it is, for placing the toolbar. */
data class ReaderTextSelection(
    val href: String,
    val mediaType: String?,
    val text: PageText,
) {
    val isSingleWord: Boolean get() = !text.tooLong && dictionaryWord(text.quote)?.contains(' ') == false

    internal fun sameRange(other: ReaderTextSelection?): Boolean =
        other != null && href == other.href && text.quote == other.text.quote && text.before == other.text.before &&
            text.after == other.text.after && text.progression == other.text.progression
}

/** The speaker button beside a dictionary word, for the strip and the entry sheet. */
data class SpeakWordStatus(
    val visible: Boolean = false,
    val state: SpeakWordState = SpeakWordState.Idle,
    /** Serial of the visible "Couldn't play this word." line, or null. */
    val failureSerial: Long? = null,
)

/** The bar above the progress strip. */
sealed interface SavedBar {
    val serial: Long

    /** "Bookmarked · Add note · Undo". */
    data class BookmarkAdded(val itemId: String, override val serial: Long) : SavedBar

    /** "Bookmark removed · Undo" or "Highlight removed · Undo". */
    data class Removed(val items: List<SavedItem>, override val serial: Long) : SavedBar

    /** A highlight merged others into it; Undo puts them back. */
    data class Highlighted(
        val itemId: String,
        val before: SavedItem?,
        val absorbed: List<SavedItem>,
        override val serial: Long,
    ) : SavedBar

    data class WordSaved(
        val word: String, val itemId: String, val alreadySaved: Boolean, override val serial: Long,
    ) : SavedBar

    /** Highlights longer than Parrot Cloud allows are refused. */
    data class TooLong(override val serial: Long) : SavedBar

    /** A hand-over to another app was cut short, or nothing could take it. */
    data class Handoff(val notice: HandoffNotice, override val serial: Long) : SavedBar
}

enum class HandoffNotice { Trimmed, NoApp, NoDefinition, Failed, Blocked, Empty }

sealed interface SavedEffect {
    val serial: Long

    data class Copy(val text: String, override val serial: Long) : SavedEffect
}

/** Everything the reader can do with saved items. */
sealed interface SavedAction {
    data object ToggleBookmark : SavedAction

    /** From the listening panel: always adds a bookmark at the sentence being read. */
    data object BookmarkSentence : SavedAction
    data object BarUndo : SavedAction
    data object BarAddNote : SavedAction
    data object BarDismiss : SavedAction

    data class Highlight(val color: HighlightColor) : SavedAction
    data object ShowSelectionMenu : SavedAction
    data class SetSelectionMenuEditing(val editing: Boolean, val openingBeforeEdit: SelectionOpening? = null) : SavedAction
    data object SaveSelectionWord : SavedAction
    data object CloseSelectionWord : SavedAction
    data object PreviewTranslationDetails : SavedAction
    data class ChangeSelectionNote(val text: String) : SavedAction
    data object DiscardSelectionNote : SavedAction
    data object NoteSelection : SavedAction
    data object CopySelection : SavedAction
    data object SearchSelection : SavedAction
    data object ReadFromHere : SavedAction

    /** Cast's "This is...": says who speaks the selected line. */
    data object ThisIs : SavedAction
    /** Opens the pronunciation sheet for the selected word; the reader's ViewModel handles it. */
    data object FixPronunciation : SavedAction

    /** "Ask this book" about the selected words. */
    data object AskSelection : SavedAction
    data object ShareSelection : SavedAction
    /** "Quote card" on the selection toolbar: opens the card sheet for the selected text. */
    data object QuoteCardSelection : SavedAction
    data object CloseQuoteCard : SavedAction
    /** "Look up": Parrot's sheet (waiting, the entry, or the reason there is none); another dictionary app only when settings choose one. */
    data object LookUpSelection : SavedAction
    /** "Look up in..." on that sheet: hands the word to the app, system dictionary or web dictionary chosen in settings. */
    data object LookUpOutside : SavedAction
    data object CloseLookUp : SavedAction
    data object TranslateSelection : SavedAction
    /** "Translate sentence": the sentence around the selection, translated on the device, in a sheet. */
    data object TranslateSentence : SavedAction
    data object SentenceDownload : SavedAction
    data object SentenceClose : SavedAction
    data object SentencePlayOriginal : SavedAction
    data object SentencePlayTranslation : SavedAction
    /** The Listen sheet's rows: language mode on or off for this book, and the language to translate into. */
    data class SetLanguageMode(val on: Boolean) : SavedAction
    data class SetLanguageTarget(val tag: String) : SavedAction
    /** "Read the translation after each sentence" in the Listen sheet (needs language mode on). */
    data class SetBilingual(val on: Boolean) : SavedAction
    /** "Listen to the translation only" in the Listen sheet: read-aloud speaks just the translation. */
    data class SetListenTranslated(val on: Boolean) : SavedAction
    /** "Download" under the no-model hint of the Listen sheet: opens the sentence sheet's download for the book's language pair. */
    data object OfferTranslationDownload : SavedAction
    /** The first-Translate sheet: go on, or go on and turn Translate off for good... */
    data object TranslateNoticeContinue : SavedAction
    data object TranslateNoticeTurnOff : SavedAction
    data object TranslateNoticeCancel : SavedAction
    data object DismissSelection : SavedAction
    data object OpenDictionary : SavedAction
    /** Jumps to where the selected name first appeared. */
    data object XRayJumpToFirst : SavedAction
    data object CloseDictionary : SavedAction
    data object DownloadDictionary : SavedAction
    data object CopyDefinition : SavedAction
    data object HighlightDictionaryWord : SavedAction
    data object SaveWord : SavedAction

    /** Speaks the selected word; while it speaks or prepares, a tap cancels. */
    data object SpeakWord : SavedAction

    data class OpenDetail(val id: String) : SavedAction
    data object CloseDetail : SavedAction
    data class SetColor(val id: String, val color: HighlightColor) : SavedAction
    data class EditNote(val id: String) : SavedAction
    data class SaveNote(val id: String, val text: String) : SavedAction
    data object CloseNoteEditor : SavedAction
    data class Remove(val id: String) : SavedAction
    data class Copy(val id: String) : SavedAction
    data class Share(val id: String) : SavedAction

    data class SetFilter(val filter: SavedFilter) : SavedAction
    data object ToggleEditing : SavedAction
    data class GoTo(val id: String) : SavedAction
    data object OpenExport : SavedAction
    data object CloseExport : SavedAction
    /** [save]: the system save dialog (a download on web); otherwise the share sheet. */
    data class Export(val file: com.retro99.saved.ui.HighlightExportFile, val save: Boolean) : SavedAction

    data class EffectHandled(val serial: Long) : SavedAction

    /** Colours and page layout the marks need, from the theme of the page itself. */
    data class UpdateDecorationStyle(val style: SavedMarkStyle) : SavedAction
}

/** The Look up sheet: the word, and whether its definition is still coming. */
data class LookUpSheetState(val word: String, val loading: Boolean)
