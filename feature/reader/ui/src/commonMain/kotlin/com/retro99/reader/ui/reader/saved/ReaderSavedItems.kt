package com.retro99.reader.ui.reader.saved

import co.touchlab.kermit.Logger
import com.retro99.base.text.indexOfChapterHref
import com.retro99.books.domain.model.links.LinkedCopy
import com.retro99.base.text.sameChapterHref
import com.retro99.base.ui.sharing.FileSharer
import com.retro99.base.isEnglish
import com.retro99.dictionary.*
import com.retro99.saved.domain.model.SavedWord
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import com.retro99.reader.domain.usecase.ResolveSavedBookUseCase
import com.retro99.reader.domain.usecase.SavedBookIdentity
import com.retro99.reader.ui.model.isFixedPage
import com.retro99.reader.ui.model.PositionUiModel
import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.PageAnchor
import com.retro99.reader.ui.navigator.PageMark
import com.retro99.reader.ui.navigator.PageText
import com.retro99.reader.ui.navigator.SavedPageScript
import com.retro99.reader.ui.navigator.TtsController
import com.retro99.reader.ui.tts.SpeakWordState
import com.retro99.reader.ui.tts.isSpeakableWordForm
import com.retro99.reader.ui.reader.ReaderSearchResult
import com.retro99.reader.ui.reader.comic.ComicBookController
import com.retro99.saved.domain.HighlightMerger
import com.retro99.saved.domain.PendingSavedJump
import com.retro99.saved.ui.savedPagePercentages
import com.retro99.saved.ui.pageMeasurementKey
import com.retro99.saved.ui.HighlightExportFile
import com.retro99.saved.ui.exportHighlights
import com.retro99.saved.ui.selection.SelectionMenuConfig
import com.retro99.saved.ui.selection.SelectionMenuPreview
import com.retro99.saved.ui.selection.SelectionMenuSettings
import com.retro99.saved.ui.selection.SelectionOpening
import com.retro99.saved.ui.lookupEntry
import com.retro99.saved.domain.model.HighlightColor
import com.retro99.saved.domain.model.SavedAudioPosition
import com.retro99.saved.domain.model.SavedBookRef
import com.retro99.saved.domain.model.SavedItem
import com.retro99.saved.domain.model.SavedItemLimits
import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedLocation
import com.retro99.saved.domain.model.TextAnchor
import com.retro99.saved.domain.usecase.DeleteSavedItemUseCase
import com.retro99.saved.domain.usecase.ObserveBookSavedItemsUseCase
import com.retro99.saved.domain.usecase.ObserveSavedSyncStateUseCase
import com.retro99.saved.domain.usecase.RestoreSavedItemUseCase
import com.retro99.saved.domain.usecase.SaveSavedItemsUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** What the reader knows that saved items need, read fresh each time. */
internal data class ReaderSavedContext(
    val position: PositionUiModel?,
    val bookTitle: String,
    val bookAuthor: String?,
    val isListening: Boolean,
    val bookLanguage: String? = null,
    val isClosing: Boolean = false,
    /** The table-of-contents title at a place in a resource (several chapters can share one file). */
    val chapterTitleFor: (href: String, progression: Double?) -> String?,
)

/** The sentence being read aloud, for a bookmark made while listening. */
internal data class ListeningSentence(
    val href: String,
    val mediaType: String?,
    /** Read-aloud sentence element, when the book has one. */
    val elementId: String?,
    /** The sentence's text, for device-voice reading. */
    val text: String?,
    /** Narration time; device voices have none. */
    val audioMs: Long?,
)

/**
 * Bookmarks, highlights and notes inside the reader. The ViewModel owns this and
 * forwards [SavedAction]s; state lives in [ReaderSavedState] inside the reader's state.
 * Page work goes through [SavedPageScript], so Android and iOS behave the same.
 */
@OptIn(ExperimentalUuidApi::class)
internal class ReaderSavedItems(
    private val scope: CoroutineScope,
    private val bookController: () -> BookController,
    private val state: () -> ReaderSavedState,
    private val update: ((ReaderSavedState) -> ReaderSavedState) -> Unit,
    private val context: () -> ReaderSavedContext,
    private val listeningSentence: suspend () -> ListeningSentence?,
    /** Jumps to a place, keeping audio going and offering "Back to where I was". */
    private val navigate: (ReaderSearchResult) -> Unit,
    /** Opens in-book search for a query. */
    private val openSearch: (String) -> Unit,
    private val observeBookItems: ObserveBookSavedItemsUseCase,
    private val saveItems: SaveSavedItemsUseCase,
    private val deleteItem: DeleteSavedItemUseCase,
    private val restoreItem: RestoreSavedItemUseCase,
    private val observeSyncState: ObserveSavedSyncStateUseCase,
    private val resolveBook: ResolveSavedBookUseCase,
    private val fileSharer: FileSharer,
    private val pendingJump: PendingSavedJump,
    private val onError: (Throwable, String) -> Unit,
    private val dictionary: DictionaryService,
    private val xray: com.retro99.reader.domain.xray.BookXRay,
    /** The open EPUB's file; null when it is not one this can read. */
    private val bookFilePath: () -> String?,
    private val handoff: TextHandoffActions,
    /** Null for a comic: pages are pictures, with no words to speak. */
    private val tts: () -> TtsController?,
    /** Starts read-aloud at a sentence element, as a double-tapped sentence does. */
    readFrom: (sentenceId: String, chapterHref: String) -> Unit,
    /** "This is...": Cast is asked who says the selected line. */
    private val onThisIs: (chapterHref: String, before: String, quote: String) -> Unit = { _, _, _ -> },
    /** The page bookmark was added (true) or removed (false) and stored; never on the attempt. */
    private val onBookmarkToggled: (added: Boolean) -> Unit = {},
    private val translator: com.retro99.base.ui.translate.SentenceTranslator = com.retro99.base.ui.translate.NoSentenceTranslator,
    private val languageSettings: com.retro99.saved.ui.dictionary.LanguageModeSettings? = null,
    /** The app's language tag, the target until the person picks one. */
    private val appLanguage: () -> String = { "en" },
    /** An item as this copy opens it: a Dropbox item's chapter reference becomes this copy's file (QA-BUG-0561). */
    private val resolveItem: suspend (SavedItem) -> SavedItem = { it },
    private val menuSettings: SelectionMenuSettings? = null,
    private val observeLanguageCopies: (String, String) -> Flow<List<LinkedCopy>> = { _, _ -> emptyFlow() },
) {
    private val sentences = SentenceSheetController(translator, scope, { language -> tts()?.canSpeakSentence(language) == true }, { sheet -> update { it.copy(sentence = sheet) } },
        { tts()?.isMeteredConnection() == true }, com.retro99.base.network.MobileDataAnswers.Session)
    private val selectionTranslations = SentenceSheetController(
        translator, scope, { tts()?.canSpeakSentence(it) == true },
        { translation -> update { saved -> saved.copy(previewTranslation = translation,
            sentence = if (saved.selectionTranslationExpanded) translation else saved.sentence) } },
        { tts()?.isMeteredConnection() == true }, com.retro99.base.network.MobileDataAnswers.Session,
    )
    private var translationRequest: ReaderTextSelection? = null
    private var translationTargetJob: Job? = null
    private var pendingSelection: ReaderTextSelection? = null
    private var selectionJob: Job? = null
    private var selectionRead = 0L
    private var resultGeneration = 0L
    private var noteSaveJob: Job? = null
    private var editingMenu = false
    private var retainOnNativeLoss = false
    private var lookupJob: Job? = null
    private val noteDrafts = mutableMapOf<Pair<String, PageAnchor>, SelectionNoteDraft>()
    private val wordWrites = kotlinx.coroutines.sync.Mutex()
    private val itemsReady = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val readFromHere = ReadFromHere(bookController, readFrom)
    private var packPromptOffered = false
    private var wordSaveJob: Job? = null
    private var xrayJob: Job? = null
    private var speakFailureJob: Job? = null
    private var speakWarmUpJob: Job? = null
    private var identity: SavedBookIdentity? = null
    private var observedLanguageIds: List<String>? = null
    private var serverId = ""
    private var bookUuid = ""
    private var decorationStyle: SavedMarkStyle? = null
    private var pageJob: Job? = null
    private var selectionPollJob: Job? = null
    private var barJob: Job? = null
    private var serial = 0L
    private var barPageKey: String? = null
    private var chapterStarts: List<Double>? = null
    private val resolvingSnippets = mutableSetOf<String>()
    private val markSelectors = MarkSelectors()
    private val markMeasuring = MarkMeasuring(scope, markSelectors)

    fun start(serverId: String, bookUuid: String) {
        scope.launch {
            dictionary.acquire()
            try { awaitCancellation() } finally { withContext(NonCancellable) { dictionary.release() } }
        }
        scope.launch {
            dictionary.state.collectLatest {
                val selected = state().selection ?: return@collectLatest
                val definition = resolveDefinition(selected.text.quote, refresh = true, local = needsLocalDefinition())
                update { saved -> if (selected.sameRange(saved.selection)) saved.copy(definition = definition) else saved }
                refreshSpeakWord()
            }
        }
        menuSettings?.let { settings ->
            update { it.copy(menuConfig = settings.current) }
            scope.launch { settings.observe().collect { applyMenuConfig(it) } }
        }
        this.serverId = serverId
        update { it.copy(canReadFromHere = readFromHere.offered) }
        this.bookUuid = bookUuid
        scope.launch {
            val book = identity()
            var jumpId = pendingJump.take(bookUuid)
            observeBookItems(book.keys, book.uuids).collect { stored ->
                val items = stored.map { item -> resolveItem(item) }
                update { saved ->
                    saved.copy(
                        items = items,
                        dictionarySaved = saved.dictionaryEntry?.let { entry ->
                            saved.dictionarySelection?.let { selection ->
                                items.any { it.isWordAt(entry.headword, selection.href, selection.text.toTextAnchor()) }
                            } ?: true
                        } ?: false,
                        bookmarkTicks = items.filter { item -> item.type == SavedItemType.Bookmark }
                            .mapNotNull { item -> item.location.totalProgression },
                    )
                }
                itemsReady.complete(Unit)
                refreshDecorations()
                refreshPage()
                // Opened from Notes & highlights: go to the item once it has loaded.
                jumpId?.let { id -> items.firstOrNull { item -> item.id == id } }?.let { item ->
                    jumpId = null
                    goTo(item)
                }
            }
        }
        scope.launch { observeSyncState().collect { sync -> update { it.copy(syncState = sync) } } }
        languageSettings?.let { settings ->
            update { it.copy(languageModeAvailable = translator.available, readsTranslations = false, readsBilingual = false) }
            scope.launch {
                val reads = awaitReadsTranslations { tts()?.readsTranslations }
                update { it.copy(readsTranslations = reads, readsBilingual = reads && tts()?.readsBilingual == true) }
            }
            scope.launch {
                val book = identity()
                val selfId = book.selfUuid
                observeLanguageCopies(serverId, bookUuid).map { copies ->
                    languageModeIds(book.copy(
                        keys = setOf(book.selfKey) + copies.map { it.key.value },
                        uuids = setOf(selfId) + copies.map { it.uuid },
                    ))
                }.onStart { emit(languageModeIds(book)) }.distinctUntilChanged().collectLatest { ids ->
                    observedLanguageIds = ids
                    combine(settings.observeMode(selfId, ids), settings.observeTarget(selfId, ids)) { mode, _ -> mode }.collectLatest { mode ->
                        val pair = settings.target(appLanguage(), selfId, ids)
                        val changedTarget = state().languageTarget != pair
                        update {
                            it.copy(
                                languageMode = mode,
                                languageTarget = pair,
                                sentenceOffered = translator.available && mode != com.retro99.base.ui.translate.LanguageMode.Off,
                            )
                        }
                        if (changedTarget && translationRequest != null) {
                            translationRequest = null
                            selectionTranslations.close()
                            openSelectionTranslation(state().selectionTranslationExpanded)
                        }
                        coroutineScope {
                            val offered = async {
                                listenPairOffered(awaitKnown { com.retro99.base.bookLanguageCode(context().bookLanguage) }, pair, translator)
                                    .also { ok -> update { it.copy(listenOffered = ok) } }
                            }
                            // Only a saved Listen mode waits for the answer; the others start at once.
                            val followed = if (mode == com.retro99.base.ui.translate.LanguageMode.Listen) followedMode(mode, offered.await()) else mode
                            followLanguageMode(
                                followed, translator, { settings.target(appLanguage(), selfId, ids) }, { context().bookLanguage },
                                { tts()?.let { controller -> BilingualSetter { t, from, to, only -> controller.setBilingual(t, from, to, only) } } },
                                { hint -> update { it.copy(bilingualHint = hint) } },
                            )
                        }
                    }
                }
            }
            scope.launch { awaitKnown { tts() }?.bilingualHints?.collect { hint -> update { it.copy(bilingualHint = hint) } } }
        }
        scope.launch {
            bookController().selectionChanges.collectLatest { present ->
                if (present) readSelection() else {
                    ++selectionRead
                    receiveSelection(null)
                }
            }
        }
        scope.launch { bookController().savedDecorationTaps.collect { id -> openDetail(id) } }
        scope.launch { bookController().pageReloads.collect { refreshDecorations() } }
        scope.launch {
            tts()?.wordState?.collect { wordState ->
                update { saved -> saved.copy(speakWord = saved.speakWord.copy(state = wordState)) }
            }
        }
        scope.launch {
            tts()?.wordFailures?.collect { showSpeakFailure() }
        }
    }

    fun handle(action: SavedAction) {
        when (action) {
            SavedAction.ToggleBookmark -> toggleBookmark()
            SavedAction.BookmarkSentence -> addBookmark()
            SavedAction.BarUndo -> undoBar()
            SavedAction.BarAddNote -> (state().bar as? SavedBar.BookmarkAdded)?.let { bar ->
                update { it.copy(bar = null, noteEditorId = bar.itemId) }
            }
            SavedAction.BarDismiss -> update { it.copy(bar = null) }

            is SavedAction.Highlight -> scope.launch { highlightSelection(action.color) }
            SavedAction.ShowSelectionMenu -> showSelectionMenu()
            is SavedAction.SetSelectionMenuEditing -> {
                editingMenu = action.editing
                if (editingMenu) {
                    ++resultGeneration
                    selectionJob?.cancel()
                    pendingSelection = null
                    retainOnNativeLoss = state().selection != null
                } else {
                    selectionJob = scope.launch {
                        applyMenuConfig(menuSettings?.current ?: state().menuConfig, action.openingBeforeEdit)
                    }
                }
            }
            SavedAction.SaveSelectionWord -> state().selection?.takeIf { it.isSingleWord }?.let { selected ->
                scope.launch { saveSelectionWord(selected) }
            }
            SavedAction.CloseSelectionWord -> finishSelectionAction()
            SavedAction.PreviewTranslationDetails -> openSelectionTranslation(expanded = true)
            is SavedAction.ChangeSelectionNote -> state().selectionNoteDraft?.let { draft ->
                val updated = draft.copy(text = action.text.take(SavedItemLimits.MAX_NOTE_CHARS))
                val key = draft.selection.noteKey()
                if (updated.text == updated.item.note.orEmpty()) noteDrafts.remove(key) else noteDrafts[key] = updated
                update { it.copy(selectionNoteDraft = updated) }
            }
            SavedAction.DiscardSelectionNote -> {
                state().selectionNoteDraft?.let { noteDrafts.remove(it.selection.noteKey()) }
                finishSelectionAction()
            }
            SavedAction.NoteSelection -> scope.launch { openSelectionNote() }
            SavedAction.CopySelection -> withSelection { text -> copy(text.quote.oneLine()) }
            SavedAction.ShareSelection -> withSelection { text -> share(text.quote.oneLine()) }
            SavedAction.QuoteCardSelection -> withSelection { text -> text.quote.oneLine().takeIf { it.isNotBlank() }?.let { quote -> update { it.copy(quoteCardText = quote) } } }
            SavedAction.CloseQuoteCard -> update { it.copy(quoteCardText = null) }
            SavedAction.LookUpSelection -> lookUp()
            SavedAction.LookUpOutside -> state().selection?.let { selection ->
                update { it.copy(lookUp = null) }
                finishHandoff(handoff.lookUp(selection.text.quote, context().bookLanguage))
            }
            SavedAction.CloseLookUp -> finishSelectionAction()
            SavedAction.TranslateSelection -> state().selection?.let { selection ->
                val saved = state()
                if (saved.selectionTranslationExpanded && saved.automaticOpening == null) showSelectionMenu()
                finishHandoff(handoff.translate(selection.text.quote))
            }
            SavedAction.TranslateSentence -> state().selection?.let { selection ->
                val text = selection.text
                scope.launch {
                    val target = bookTarget()
                    val current = state().selection ?: return@launch
                    // The toolbar can clear or change the selected text while the book target loads.
                    if (current.href != selection.href || current.text.toPageAnchor() != text.toPageAnchor()) return@launch
                    val sentence = com.retro99.base.ui.translate.sentenceAround(text.before, text.quote, text.after)
                    sentences.open(sentence, context().bookLanguage, target)
                }
            }
            SavedAction.SentenceDownload -> if (state().selectionTranslationExpanded) selectionTranslations.download() else sentences.download()
            SavedAction.OfferTranslationDownload -> scope.launch {
                // Any sentence opens the sheet's own download question; the one being read shows what the translation will be.
                val sample = tts()?.currentSentence?.first()?.text?.takeIf { it.isNotBlank() } ?: "Hello."
                sentences.open(sample, context().bookLanguage, bookTarget())
            }
            SavedAction.SentenceClose -> {
                tts()?.stopWord()
                if (state().selectionTranslationExpanded) finishSelectionAction() else sentences.close()
                // The files may be here now: the "not on this device" line must not outlive the sheet.
                update { if (it.bilingualHint == com.retro99.reader.ui.tts.BilingualHint.NoModel) it.copy(bilingualHint = null) else it }
            }
            SavedAction.SentencePlayOriginal -> state().sentence?.let { s -> s.from?.let { tts()?.speakSentence(s.original, it) } }
            SavedAction.SentencePlayTranslation -> state().sentence?.let { s -> (s.phase as? SentencePhase.Ready)?.let { tts()?.speakSentence(it.translation, s.to) } }
            is SavedAction.SetLanguageMode -> setLanguageMode(if (action.on) com.retro99.base.ui.translate.LanguageMode.Sheet else com.retro99.base.ui.translate.LanguageMode.Off)
            is SavedAction.SetLanguageTarget -> scope.launch { identity().let { languageSettings?.setTarget(action.tag, it.selfUuid, currentLanguageIds(it)) } }
            is SavedAction.SetListenTranslated -> setLanguageMode(if (action.on) com.retro99.base.ui.translate.LanguageMode.Listen else com.retro99.base.ui.translate.LanguageMode.Sheet)
            is SavedAction.SetBilingual -> setLanguageMode(if (action.on) com.retro99.base.ui.translate.LanguageMode.Bilingual else com.retro99.base.ui.translate.LanguageMode.Sheet)
            SavedAction.TranslateNoticeContinue -> {
                handoff.acceptNotice()
                update { it.copy(translateNotice = false) }
                state().selection?.let { selection -> finishHandoff(handoff.translate(selection.text.quote)) }
            }
            SavedAction.TranslateNoticeTurnOff -> {
                handoff.turnOffTranslate()
                update { it.copy(translateNotice = false, translateOffered = false) }
            }
            SavedAction.TranslateNoticeCancel -> update { it.copy(translateNotice = false) }
            SavedAction.SearchSelection -> withSelection { text -> openSearch(text.quote.oneLine().take(SEARCH_MAX_CHARS)) }
            SavedAction.FixPronunciation -> Unit // the ViewModel opens the sheet
            SavedAction.AskSelection -> Unit // the ViewModel opens the sheet
            SavedAction.ReadFromHere -> state().selection?.let { selection ->
                scope.launch { readFromHere.press(selection.href, selection.text.toPageAnchor(), ::clearSelection) }
            }
            SavedAction.ThisIs -> state().selection?.let { selection ->
                onThisIs(selection.href, selection.text.before, selection.text.quote)
                clearSelection()
            }
            SavedAction.DismissSelection -> clearSelection()
            SavedAction.XRayJumpToFirst -> jumpToXRayFirst()
            SavedAction.DownloadDictionary -> dictionary.download()
            SavedAction.OpenDictionary -> (state().definition as? DefinitionState.Found)?.let { found ->
                update { it.copy(lookUp = null, dictionaryEntry = found.entry, dictionarySelection = it.selection,
                    dictionarySaved = it.selection?.let { selection ->
                        it.items.any { item -> item.isWordAt(found.entry.headword, selection.href, selection.text.toTextAnchor()) }
                    } ?: false, dictionarySaveFailed = false) }
                refreshSpeakWord()
            }
            SavedAction.CloseDictionary -> if (state().dictionarySelection != null) finishSelectionAction()
                else update { it.copy(dictionaryEntry = null, dictionarySelection = null) }
            SavedAction.CopyDefinition -> state().dictionaryEntry?.let { copy(it.copyText) }
            SavedAction.HighlightDictionaryWord -> scope.launch {
                val selected = state().dictionarySelection ?: return@launch
                update { it.copy(selection = selected, dictionaryEntry = null, dictionarySelection = null) }
                highlightSelection(state().lastColor)
            }
            SavedAction.SaveWord -> if (wordSaveJob?.isActive != true) { wordSaveJob = scope.launch { saveWord() } }
            SavedAction.SpeakWord -> speakWord()

            is SavedAction.OpenDetail -> openDetail(action.id)
            SavedAction.CloseDetail -> update { it.copy(detailId = null) }
            is SavedAction.SetColor -> edit(action.id) { item -> item.copy(color = action.color) }
                .also { update { it.copy(lastColor = action.color) } }
            is SavedAction.EditNote -> update { it.copy(detailId = null, noteEditorId = action.id) }
            is SavedAction.SaveNote -> {
                val note = action.text.trim().take(SavedItemLimits.MAX_NOTE_CHARS).takeIf { it.isNotEmpty() }
                val draft = state().selectionNoteDraft
                if (draft != null) {
                    if (draft.item.id != action.id) return
                    if (noteSaveJob?.isActive == true || (note == null && draft.item.note.isNullOrBlank())) return
                    noteSaveJob = scope.launch {
                        val existing = item(draft.item.id)
                        val saved = if (existing != null) {
                            try {
                                saveItems(existing.copy(note = note))
                                true
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (error: Throwable) { onError(error, "ReaderSavedItems: failed to save note"); false }
                        } else if (note != null) {
                            saveSelectionHighlight(draft.selection, draft.item.color ?: HighlightColor.Default, note)
                        } else false
                        if (saved) {
                            noteDrafts.remove(draft.selection.noteKey())
                            // Saving makes the highlight, as a colour press does: the menu does not come back over the text (QA-BUG-3214).
                            if (state().selectionNoteDraft?.item?.id == draft.item.id) {
                                update { it.copy(dictionaryEntry = null, dictionarySelection = null) }
                                clearSelection()
                            }
                        }
                    }
                } else {
                    edit(action.id) { item -> item.copy(note = note) }
                    update { it.copy(noteEditorId = null) }
                }
            }
            SavedAction.CloseNoteEditor -> if (state().selectionNoteDraft != null) finishSelectionAction()
                else update { it.copy(noteEditorId = null) }
            is SavedAction.Remove -> remove(action.id)
            is SavedAction.Copy -> item(action.id)?.let { item -> copy(item.shareText()) }
            is SavedAction.Share -> item(action.id)?.let { item -> share(item.shareText()) }

            is SavedAction.SetFilter -> update { it.copy(filter = action.filter) }
            SavedAction.ToggleEditing -> update { it.copy(isEditing = !it.isEditing) }
            is SavedAction.GoTo -> item(action.id)?.let(::goTo)
            SavedAction.OpenExport -> update { it.copy(isExportVisible = true) }
            SavedAction.CloseExport -> update { it.copy(isExportVisible = false) }
            is SavedAction.Export -> export(action.file, action.save)

            is SavedAction.EffectHandled -> update { saved ->
                if (saved.effect?.serial == action.serial) saved.copy(effect = null) else saved
            }
            is SavedAction.UpdateDecorationStyle -> if (action.style != decorationStyle) {
                decorationStyle = action.style
                refreshDecorations()
                scope.launch { applySelectionStyle() }
            }
        }
    }

    private var lastReportedPage: PositionUiModel? = null

    /** Called on every page change: the ribbon, migrated bookmarks and the e-ink bar. */
    fun onPageChanged(position: PositionUiModel) {
        val key = position.pageKey()
        val bar = state().bar
        if (bar != null && decorationStyle?.eink == true && barPageKey != null && barPageKey != key) {
            // E-ink keeps the bar still until the next page turn.
            update { it.copy(bar = null) }
            barPageKey = null
        }
        val selected = state().selection
        // The same page reported again (a web reader area that moves by a pixel re-reports it; QA-BUG-3140) is not a page turn:
        // forgetting the selection then removed a mouse selection at mouse-up, before its toolbar could show.
        val samePage = position.isSamePageAs(lastReportedPage)
        Logger.d(tag = "SelectionKeep") { "page reported $key position=${position.position} same=$samePage selected=${selected != null} pending=${pendingSelection != null} editing=$editingMenu" }
        lastReportedPage = position
        // The editor covers the page, so relayout can move the page start under a retained selection.
        if (!samePage && (pendingSelection != null || selected != null && (!editingMenu || !sameChapterHref(selected.href, position.href)))) {
            forgetSelection()
        }
        // E-ink keeps the failure line still until the next discrete event; a page turn is one.
        if (state().speakWord.failureSerial != null) {
            update { it.copy(speakWord = it.speakWord.copy(failureSerial = null)) }
        }
        pageJob?.cancel()
        pageJob = scope.launch {
            delay(PAGE_SETTLE_MS)
            applySelectionStyle()
            refreshPage()
        }
    }

    fun onLayoutChanged() {
        val href = context().position?.href ?: return
        if (state().items.none { it.type == SavedItemType.Word && sameChapterHref(it.location.href, href) }) return
        pageJob?.cancel()
        pageJob = scope.launch {
            delay(PAGE_SETTLE_MS)
            refreshPage()
        }
    }

    // ==================== Bookmarks ====================

    private fun toggleBookmark() {
        val existing = state().pageBookmark
        if (existing != null) {
            remove(existing.id, onRemoved = { onBookmarkToggled(false) })
            return
        }
        addBookmark()
    }

    private fun addBookmark() {
        scope.launch {
            try {
                val bookmark = newBookmark() ?: return@launch
                saveItems(bookmark)
                onBookmarkToggled(true)
                update { it.copy(onPageIds = it.onPageIds + bookmark.id) }
                showBar(SavedBar.BookmarkAdded(bookmark.id, nextSerial()))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                onError(error, "ReaderSavedItems: failed to save bookmark")
            }
        }
    }

    private suspend fun newBookmark(): SavedItem? {
        val ctx = context()
        val position = ctx.position ?: return null
        if (ctx.isListening) {
            listeningSentence()?.let { listening -> return listeningBookmark(listening, position) }
        }
        // A comic or PDF page has no text to quote: the bookmark is the page.
        val sentence = if (position.isFixedPage()) null
            else SavedPageScript.parseAnchor(bookController().runPageScript(SavedPageScript.firstSentence()))
        return newItem(
            type = SavedItemType.Bookmark,
            href = position.href,
            mediaType = position.type,
            text = sentence,
            fallbackPosition = position,
        )
    }

    private suspend fun listeningBookmark(listening: ListeningSentence, position: PositionUiModel): SavedItem {
        val controller = bookController()
        val onPage = sameChapterHref(listening.href, position.href)
        val sentence = when {
            !onPage -> null
            listening.elementId != null ->
                SavedPageScript.parseAnchor(controller.runPageScript(SavedPageScript.elementSentence(listening.elementId)))
            listening.text != null ->
                SavedPageScript.parseAnchor(controller.runPageScript(SavedPageScript.sentenceFor(PageAnchor(quote = listening.text))))
            else -> null
        } ?: listening.text?.let { text -> PageText(quote = text.take(SavedItemLimits.MAX_QUOTE_CHARS)) }
        return newItem(
            type = SavedItemType.Bookmark,
            href = listening.href,
            mediaType = listening.mediaType ?: position.type,
            text = sentence,
            fallbackPosition = position.takeIf { onPage },
        ).copy(audio = listening.audioMs?.let { ms -> SavedAudioPosition(href = listening.href, offsetMs = ms) })
    }

    // ==================== Selection and highlights ====================

    private suspend fun readSelection() {
        if (editingMenu) return
        val position = context().position ?: return
        val read = ++selectionRead
        val text = bookController().selectionForToolbar()
        if (read == selectionRead && !editingMenu) {
            if (text == null) {
                // A modal can retain the logical anchor after native handles go away. Every
                // platform reports the start of the next gesture, which starts a fresh poll.
                selectionPollJob?.cancel()
                selectionPollJob = null
            }
            receiveSelection(text?.let { ReaderTextSelection(position.href, position.type, it) })
        }
    }

    /** Native callbacks and the cross-platform poll observe the same range, often several times. */
    private fun receiveSelection(selected: ReaderTextSelection?) {
        Logger.d(tag = "SelectionKeep") { "selection received: ${selected?.text?.quote} retain=$retainOnNativeLoss" }
        val saved = state()
        if (selected == null) {
            if (editingMenu || saved.dictionaryEntry != null || saved.lookUp != null || saved.selectionNoteDraft != null ||
                saved.sentence != null || saved.translateNotice || saved.showsSaveWordSheet) {
                retainOnNativeLoss = true
            }
            if (!retainOnNativeLoss) forgetSelection()
            return
        }
        retainOnNativeLoss = false
        if (selected.sameRange(saved.selection)) {
            if (pendingSelection != null) {
                selectionJob?.cancel()
                pendingSelection = null
            }
            if (selected != saved.selection) update { it.copy(selection = selected) }
            watchSelection()
            return
        }
        if (selected.text.adjusting) {
            selectionJob?.cancel()
            pendingSelection = selected
            watchSelection()
            return
        }
        if (selected.sameRange(pendingSelection) && selectionJob?.isActive == true) {
            pendingSelection = selected
            return
        }
        selectionJob?.cancel()
        pendingSelection = selected
        selectionJob = scope.launch {
            delay(SELECTION_SETTLE_MS)
            val settled = pendingSelection ?: return@launch
            pendingSelection = null
            activateSelection(settled)
        }
        watchSelection()
    }

    private suspend fun activateSelection(selected: ReaderTextSelection) {
        ++resultGeneration
        stopSelectionTranslation()
        lookupJob?.cancel()
        tts()?.stopWord()
        val config = state().menuConfig
        val opening = config.openingWithInlineTranslation(translator.available).takeUnless { it == SelectionOpening.Menu ||
            !selected.isSingleWord && (it == SelectionOpening.LookUp || it == SelectionOpening.SaveWord) }
        update { saved -> saved.copy(selection = selected, automaticOpening = opening, definition = null, xray = null,
            dictionaryEntry = null, dictionarySelection = null, lookUp = null, selectionNoteDraft = null,
            selectionWordUnavailable = false, dictionarySaveFailed = false, translateOffered = handoff.translateOffered) }
        refreshSpeakWord()
        resolveXRay(selected.text.quote)
        when (opening) {
            SelectionOpening.Translate -> openSelectionTranslation(expanded = true)
            SelectionOpening.Note -> openSelectionNote()
            null, SelectionOpening.Menu -> refreshMenuPreview()
            else -> Unit
        }
        val definition = resolveDefinition(selected.text.quote, local = needsLocalDefinition())
        if (!selected.sameRange(state().selection)) return
        update { it.copy(definition = definition) }
        refreshSpeakWord()
    }

    private fun needsLocalDefinition() = state().let { saved ->
        saved.selectionWordUnavailable || saved.automaticOpening == SelectionOpening.LookUp ||
            saved.automaticOpening == SelectionOpening.SaveWord || saved.menuConfig.activePreview == SelectionMenuPreview.Definition
    }

    private suspend fun applyMenuConfig(config: SelectionMenuConfig, openingBeforeEdit: SelectionOpening? = null) {
        val previousPreview = state().menuConfig.activePreview
        update { it.copy(menuConfig = config) }
        val selected = state().selection ?: return
        if (openingBeforeEdit != null && openingBeforeEdit != config.opening) {
            activateSelection(selected)
            return
        }
        refreshMenuPreview()
        if (previousPreview != config.activePreview && config.activePreview == SelectionMenuPreview.Definition) {
            val generation = resultGeneration
            val definition = resolveDefinition(selected.text.quote, refresh = true, local = true)
            update { saved ->
                if (generation == resultGeneration && selected.sameRange(saved.selection) &&
                    saved.menuConfig.activePreview == SelectionMenuPreview.Definition) saved.copy(definition = definition)
                else saved
            }
        }
    }

    private fun refreshMenuPreview() {
        val saved = state()
        if (editingMenu || saved.selection == null || saved.automaticOpening != null || saved.selectionTranslationExpanded) return
        if (saved.menuConfig.previewWithInlineTranslation(translator.available) == SelectionMenuPreview.Translation) openSelectionTranslation(expanded = false)
        else stopSelectionTranslation()
    }

    private fun openSelectionTranslation(expanded: Boolean) {
        if (!translator.available) return
        val selected = state().selection ?: return
        if (expanded) {
            retainOnNativeLoss = true
            update { it.copy(selectionTranslationExpanded = true, sentence = it.previewTranslation) }
        }
        if (selected.sameRange(translationRequest)) return
        translationRequest = selected
        translationTargetJob?.cancel()
        translationTargetJob = scope.launch {
            val target = bookTarget()
            if (selected.sameRange(state().selection) && selected.sameRange(translationRequest)) {
                selectionTranslations.open(selected.text.quote, context().bookLanguage, target)
            }
        }
    }

    private fun stopSelectionTranslation() {
        translationTargetJob?.cancel()
        translationRequest = null
        selectionTranslations.close()
        update { it.copy(selectionTranslationExpanded = false) }
    }

    private fun showSelectionMenu() {
        ++resultGeneration
        lookupJob?.cancel()
        retainOnNativeLoss = state().selection != null
        update { saved -> saved.copy(automaticOpening = null, lookUp = null, dictionaryEntry = null, dictionarySelection = null,
            selectionNoteDraft = null, selectionWordUnavailable = false,
            sentence = if (saved.selectionTranslationExpanded) null else saved.sentence, selectionTranslationExpanded = false) }
        refreshMenuPreview()
    }

    private fun finishSelectionAction() {
        if (state().automaticOpening == null) showSelectionMenu()
        else {
            update { it.copy(dictionaryEntry = null, dictionarySelection = null) }
            clearSelection()
        }
    }

    /** The card closes when the other app opened; a cut text, a missing app or the first Translate say so instead. */
    private fun finishHandoff(outcome: HandoffOutcome) {
        when (outcome.kind) {
            HandoffKind.Opened -> {
                clearSelection()
                if (outcome.trimmed) showBar(SavedBar.Handoff(HandoffNotice.Trimmed, nextSerial()))
            }
            HandoffKind.NoApp -> showBar(SavedBar.Handoff(HandoffNotice.NoApp, nextSerial()))
            HandoffKind.NoDefinition -> showBar(SavedBar.Handoff(HandoffNotice.NoDefinition, nextSerial()))
            HandoffKind.Failed -> showBar(SavedBar.Handoff(HandoffNotice.Failed, nextSerial()))
            HandoffKind.Blocked -> showBar(SavedBar.Handoff(HandoffNotice.Blocked, nextSerial()))
            HandoffKind.EmptySelection -> showBar(SavedBar.Handoff(HandoffNotice.Empty, nextSerial()))
            HandoffKind.NeedsNotice -> update { it.copy(translateNotice = true) }
            HandoffKind.Off -> update { it.copy(translateOffered = false) }
        }
    }

    /** iOS doesn't say when a selection goes away; neither does a tap outside it on Android. */
    private fun watchSelection() {
        if (selectionPollJob?.isActive == true) return
        selectionPollJob = scope.launch {
            while (state().selection != null || pendingSelection != null) {
                delay(SELECTION_POLL_MS)
                readSelection()
            }
        }
    }

    /**
     * Looks the selected name up in the background, so the definition shows at once; the card joins when
     * it is ready. It uses only the text before the page the reader is on.
     */
    private fun resolveXRay(selection: String?) {
        xrayJob?.cancel()
        if (!state().menuConfig.xray) return // the menu hides "Who is this?"
        val request = xrayRequest(bookFilePath(), tts() == null, state().selection, context().position, context().bookLanguage)
        val path = bookFilePath()
        if (selection == null || request == null || path == null) return
        val selected = state().selection ?: return
        xrayJob = scope.launch {
            // A book that could not be read is reported once per lookup; the next lookup tries again.
            val card = try { xray.card(path, selection, request.href, request.progression, request.quote, request.before, context().bookLanguage) }
            catch (error: CancellationException) { throw error }
            catch (error: Throwable) { onError(error, "ReaderSavedItems: x-ray failed"); null }
            update { saved ->
                if (!selected.sameRange(saved.selection)) saved
                else saved.copy(xray = card?.let { XRayState(it, context().chapterTitleFor(it.first.href, it.first.progression),
                        it.quotes.map { quote -> context().chapterTitleFor(quote.place.href, quote.place.progression) }) })
            }
        }
    }

    /** "Back to where I was" comes with every jump that [navigate] makes. */
    private fun jumpToXRayFirst() {
        val shown = state().xray ?: return
        val place = shown.card.first
        val json = buildJsonObject {
            put("href", place.href)
            put("type", "application/xhtml+xml")
            shown.firstTitle?.let { title -> put("title", title) }
            putJsonObject("locations") { put("progression", place.progression) }
        }
        clearSelection()
        navigate(ReaderSearchResult(
            href = place.href, type = "application/xhtml+xml", title = shown.firstTitle, progression = place.progression,
            position = null, totalProgression = null, before = null, match = null, after = null, index = -1, locatorJson = json.toString(),
        ))
    }

    private suspend fun resolveDefinition(selection: String, refresh: Boolean = false, local: Boolean = false): DefinitionState? {
        if (!local && !handoff.showsBuiltInDefinition) return null // another dictionary was chosen
        val word = dictionaryWord(selection) ?: return null
        val language = context().bookLanguage
        val pack = dictionary.state.value
        if (!pack.installed) {
            if (!isEnglish(language)) {
                if (!local) return null
                return if (language.isNullOrBlank()) DefinitionState.Pack(pack) else DefinitionState.EnglishOnly
            }
            if (local || !packPromptOffered || pack.downloading || pack.error != null || refresh && state().definition is DefinitionState.Pack) {
                packPromptOffered = true
                return DefinitionState.Pack(pack)
            }
            return null
        }
        val entry = dictionary.lookup(word, language)
        return when {
            entry != null -> DefinitionState.Found(entry)
            !language.isNullOrBlank() && !isEnglish(language) -> DefinitionState.EnglishOnly
            (local || isEnglish(language)) && ' ' !in word -> DefinitionState.NotFound(word)
            else -> null
        }
    }

    private suspend fun saveWord() {
        val entry = state().dictionaryEntry ?: return
        val selection = state().dictionarySelection ?: return
        wordWrites.withLock {
            if (state().dictionarySaved || !selection.sameRange(state().dictionarySelection)) return
            persistWord(selection, entry, direct = false)
        }
    }

    private suspend fun saveSelectionWord(selection: ReaderTextSelection) {
        val generation = resultGeneration
        wordWrites.withLock {
            val definition = state().definition ?: resolveDefinition(selection.text.quote, local = true)
            if (generation != resultGeneration || !selection.sameRange(state().selection)) return
            if (definition !is DefinitionState.Found) {
                update { it.copy(definition = definition, selectionWordUnavailable = true) }
                return
            }
            persistWord(selection, definition.entry, direct = true)
        }
    }

    private suspend fun persistWord(selection: ReaderTextSelection, entry: DictionaryEntry, direct: Boolean) {
        val generation = resultGeneration
        try {
            itemsReady.await()
            val existing = state().savedWordItem(entry.headword)
            // Saving from a selection keeps the existing anchor. The dictionary entry can move it.
            val alreadySaved = existing != null && (direct || existing.isWordAt(entry.headword, selection.href, selection.text.toTextAnchor()))
            val item = if (alreadySaved) requireNotNull(existing) else {
                val fresh = newItem(SavedItemType.Word, selection.href, selection.mediaType, selection.text, null)
                    .copy(word = SavedWord(selection.text.quote.take(100), entry.headword, entry.firstSense.language, entry.firstSense.gloss.take(160), entry.partOfSpeech), snippetPending = false)
                if (existing == null) fresh else existing.copy(location = fresh.location, anchor = fresh.anchor, word = fresh.word)
            }
            if (generation != resultGeneration || !selection.sameRange(if (direct) state().selection else state().dictionarySelection)) return
            if (!alreadySaved) {
                saveItems(item)
                // A second queued press can run before the repository observer delivers this write.
                update { saved -> saved.copy(items = saved.items.filterNot { it.id == item.id } + item) }
            }
            if (generation != resultGeneration || !selection.sameRange(if (direct) state().selection else state().dictionarySelection)) return
            update { it.copy(dictionarySaved = true, dictionarySaveFailed = false) }
            if (direct) {
                update { it.copy(selectionWordUnavailable = false) }
                val result = SavedBar.WordSaved(selection.text.quote, item.id, alreadySaved, nextSerial())
                if (state().automaticOpening == SelectionOpening.SaveWord) clearSelection()
                showBar(result)
            }
        } catch (error: CancellationException) { throw error }
        catch (error: Throwable) {
            onError(error, "ReaderSavedItems: failed to save word")
            if (selection.sameRange(state().selection)) update {
                it.copy(dictionarySaveFailed = true, selectionWordUnavailable = direct)
            }
        }
    }

    private fun withSelection(block: (PageText) -> Unit) {
        val selection = state().selection ?: return
        block(selection.text)
        clearSelection()
    }

    /** One tap, one answer: Parrot's sheet, waiting while the definition loads (QA-BUG-2420); an outside app only when settings choose one. */
    private fun lookUp() {
        val selection = state().selection ?: return
        if (lookUpTarget(handoff.showsBuiltInDefinition) == LookUpTarget.OutsideApp) {
            finishHandoff(handoff.lookUp(selection.text.quote, context().bookLanguage))
            return
        }
        val known = state().definition
        update { it.copy(lookUp = LookUpSheetState(selection.text.quote, loading = known == null)) }
        if (known is DefinitionState.Found) { handle(SavedAction.OpenDictionary); return }
        lookupJob?.cancel()
        lookupJob = scope.launch {
            val definition = known ?: resolveDefinition(selection.text.quote)
            if (!selection.sameRange(state().selection) || state().lookUp == null) return@launch
            update { saved -> if (!selection.sameRange(saved.selection)) saved else saved.copy(definition = definition ?: saved.definition, lookUp = saved.lookUp?.copy(loading = false)) }
            if (definition is DefinitionState.Found) handle(SavedAction.OpenDictionary)
        }
    }

    private fun forgetSelection() {
        Logger.d(tag = "SelectionKeep") { "selection forgotten: ${state().selection?.text?.quote}" }
        ++selectionRead
        ++resultGeneration
        selectionJob?.cancel()
        lookupJob?.cancel()
        xrayJob?.cancel()
        pendingSelection = null
        retainOnNativeLoss = false
        stopSelectionTranslation()
        tts()?.stopWord()
        update { it.copy(selection = null, automaticOpening = null, lookUp = null, definition = null, xray = null,
            selectionNoteDraft = null, selectionWordUnavailable = false,
            speakWord = it.speakWord.copy(visible = false)) }
    }

    private fun clearSelection() {
        forgetSelection()
        bookController().clearSelection()
        scope.launch { bookController().runPageScript(SavedPageScript.clearSelection()) }
    }

    private fun ReaderTextSelection.noteKey() = href to text.toPageAnchor()

    private suspend fun openSelectionNote() {
        val selection = state().selection ?: return
        if (selection.text.tooLong) {
            showSelectionMenu()
            showBar(SavedBar.TooLong(nextSerial()))
            return
        }
        val generation = resultGeneration
        retainOnNativeLoss = true
        try {
            val draft = noteDrafts[selection.noteKey()] ?: run {
                itemsReady.await()
                val existing = state().items.firstOrNull { it.type == SavedItemType.Highlight &&
                    sameChapterHref(it.location.href, selection.href) && it.anchor == selection.text.toTextAnchor() }
                val item = existing ?: newItem(SavedItemType.Highlight, selection.href, selection.mediaType, selection.text, null)
                    .copy(color = state().lastColor)
                SelectionNoteDraft(selection, item)
            }
            if (resultGeneration == generation && selection.sameRange(state().selection)) update { it.copy(selectionNoteDraft = draft) }
        } catch (error: CancellationException) { throw error }
        catch (error: Throwable) {
            showSelectionMenu()
            onError(error, "ReaderSavedItems: failed to open note")
        }
    }

    private suspend fun highlightSelection(color: HighlightColor) {
        val selection = state().selection ?: return
        clearSelection()
        saveSelectionHighlight(selection, color)
    }

    /** Highlights the selection, joining any existing highlights it touches. */
    private suspend fun saveSelectionHighlight(selection: ReaderTextSelection, color: HighlightColor, note: String? = null): Boolean {
        if (selection.text.tooLong) {
            showBar(SavedBar.TooLong(nextSerial()))
            return false
        }
        try {
            val existing = state().items.filter { item ->
                item.type == SavedItemType.Highlight && item.anchor != null && sameChapterHref(item.location.href, selection.href)
            }
            val merged = if (existing.isEmpty()) {
                null
            } else {
                SavedPageScript.parseAnchor(
                    bookController().runPageScript(
                        SavedPageScript.merge(selection.text.toPageAnchor(), existing.mapNotNull { item -> item.toPageAnchor() }),
                    ),
                )
            }
            val range = merged ?: selection.text
            if (range.tooLong) {
                showBar(SavedBar.TooLong(nextSerial()))
                return false
            }
            val fresh = newItem(SavedItemType.Highlight, selection.href, selection.mediaType, selection.text, null)
                .copy(color = color)
            val result = mergeSelection(
                existing = existing,
                range = range,
                fresh = fresh,
                location = fresh.location.copy(
                    progression = range.progression,
                    totalProgression = totalProgression(selection.href, range.progression) ?: fresh.location.totalProgression,
                ),
                color = color,
                now = Clock.System.now(),
            )
            val survivor = result.survivor
            val saved = if (note == null) survivor else {
                survivor.copy(note = listOfNotNull(survivor.note, note).distinct().joinToString("\n\n"))
            }
            saveItems(saved)
            result.absorbedIds.forEach { id -> deleteItem(id) }
            update { it.copy(lastColor = color) }
            return true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            onError(error, "ReaderSavedItems: failed to save highlight")
            return false
        }
    }

    // ==================== Details, notes, removal ====================

    private fun openDetail(id: String) {
        if (item(id) == null) return
        val saved = item(id) ?: return
        tts()?.stopWord()
        if (saved.type == SavedItemType.Word && saved.word != null) {
            scope.launch {
                val word = saved.word ?: return@launch
                val entry = word.lookupEntry(context().bookLanguage, dictionary::lookup)
                update { it.copy(dictionaryEntry = entry, dictionarySelection = null, dictionarySaved = true, detailId = id, selection = null) }
                refreshSpeakWord()
            }
        } else update { it.copy(detailId = id, selection = null) }
    }

    private fun edit(id: String, change: (SavedItem) -> SavedItem) {
        val current = item(id) ?: return
        scope.launch { saveItems(change(current)) }
    }

    private fun remove(id: String, onRemoved: () -> Unit = {}) {
        val removed = item(id) ?: return
        update { it.copy(detailId = null, onPageIds = it.onPageIds - id) }
        scope.launch {
            if (deleteItem(id) != null) onRemoved()
            showBar(SavedBar.Removed(listOf(removed), nextSerial()))
        }
    }

    private fun undoBar() {
        val bar = state().bar ?: return
        update { it.copy(bar = null) }
        scope.launch {
            when (bar) {
                is SavedBar.WordSaved -> if (!bar.alreadySaved) deleteItem(bar.itemId)
                is SavedBar.BookmarkAdded -> deleteItem(bar.itemId)
                is SavedBar.Removed -> bar.items.forEach { item -> restoreItem(item) }
                is SavedBar.Highlighted -> {
                    bar.before?.let { item -> restoreItem(item) } ?: deleteItem(bar.itemId)
                    bar.absorbed.forEach { item -> restoreItem(item) }
                }
                is SavedBar.TooLong, is SavedBar.Handoff -> Unit
            }
        }
    }

    private fun showBar(bar: SavedBar) {
        barJob?.cancel()
        barPageKey = context().position?.pageKey()
        update { it.copy(bar = bar) }
        if (decorationStyle?.eink == true) return
        barJob = scope.launch {
            delay(BAR_VISIBLE_MS)
            update { saved -> if (saved.bar?.serial == bar.serial) saved.copy(bar = null) else saved }
        }
    }

    // ==================== Speak word ====================

    /** A tap speaks the selected surface form; while Preparing or Speaking it cancels. */
    private fun speakWord() {
        if (state().speakWord.state != SpeakWordState.Idle) {
            tts()?.stopWord()
            return
        }
        val surface = speakSurface() ?: return
        if (!isSpeakableWordForm(surface)) return
        update { it.copy(speakWord = it.speakWord.copy(failureSerial = null)) }
        tts()?.speakWord(surface, SPEAK_WORD_LANGUAGE)
    }

    /** The selected surface form a speaker tap speaks: the selection, else the saved word. */
    private fun speakSurface(): String? =
        state().dictionarySelection?.text?.quote
            ?: state().selection?.text?.quote
            ?: state().detail?.word?.selected

    /**
     * Shows the speaker button when the surface form is speakable and some voice can say it,
     * and warms the engine only if the surface survives ~300 ms: quick mis-taps must not load
     * a 130 MB model (battery saver is skipped inside the controller).
     */
    private fun refreshSpeakWord() {
        scope.launch {
            val surface = speakSurface()
            val inDictionaryContext =
                state().definition is DefinitionState.Found || state().dictionaryEntry != null
            val visible = surface != null && inDictionaryContext &&
                isSpeakableWordForm(surface) &&
                tts()?.canSpeakWord(SPEAK_WORD_LANGUAGE) == true
            update { it.copy(speakWord = it.speakWord.copy(visible = visible)) }
            if (visible) {
                speakWarmUpJob?.cancel()
                speakWarmUpJob = scope.launch {
                    delay(SPEAK_WARM_UP_DELAY_MS)
                    if (state().speakWord.visible) tts()?.warmUpWordVoice(SPEAK_WORD_LANGUAGE)
                }
            }
        }
    }

    private fun showSpeakFailure() {
        val failureSerial = nextSerial()
        update { it.copy(speakWord = it.speakWord.copy(failureSerial = failureSerial)) }
        // E-ink keeps the line until the next discrete event instead of timing it away.
        if (decorationStyle?.eink == true) return
        speakFailureJob?.cancel()
        speakFailureJob = scope.launch {
            delay(SPEAK_FAILURE_VISIBLE_MS)
            update { saved ->
                if (saved.speakWord.failureSerial == failureSerial) {
                    saved.copy(speakWord = saved.speakWord.copy(failureSerial = null))
                } else {
                    saved
                }
            }
        }
    }

    // ==================== Navigation and export ====================

    private fun goTo(item: SavedItem) {
        update { it.copy(isEditing = false) }
        navigate(item.toSearchResult())
    }

    /** The same save and share as Notes & highlights' export. */
    private fun export(file: HighlightExportFile, save: Boolean) {
        update { it.copy(isExportVisible = false) }
        runShare { fileSharer.exportHighlights(file, save) }
    }

    private fun copy(text: String) {
        update { it.copy(effect = SavedEffect.Copy(text, nextSerial())) }
    }

    private fun share(text: String) = runShare { fileSharer.shareText(text, context().bookTitle) }

    private fun runShare(block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            onError(error, "ReaderSavedItems: share failed")
        }
    }

    // ==================== Page state ====================

    private fun refreshDecorations() {
        if (context().position?.isFixedPage() == true) return // a PDF or comic page has no text layer to mark
        val style = decorationStyle ?: return
        val marks = markSelectors.apply(SavedMarks.marks(state().items, style))
        bookController().applySavedDecorations(marks)
        // One run at a time. The shown chapter is measured and drawn first; the chapters kept ready beside it are measured
        // after, once they have loaded, which may be after this refresh. The shown chapter is measured at every refresh, not
        // once: a chapter edited or downloaded again has its paragraphs elsewhere, and a mark the page no longer finds must
        // not keep a path that points the navigator at the wrong element.
        markMeasuring.start(marks, bookController(), shown = { context().position?.href }, afterShown = { drawMarks(marks, style) }) {
            bookController().applySavedDecorations(markSelectors.apply(marks))
        }
    }

    /**
     * Draws the rules and the edge bars for [marks], and learns which of them start on the
     * page being shown.
     */
    private suspend fun drawMarks(marks: List<PageMark>, style: SavedMarkStyle) {
        if (marks.isEmpty()) return
        val raw = withTimeoutOrNull(MarkSelectors.NEIGHBOUR_TIMEOUT_MS) { bookController().runPageScript(SavedPageScript.page(marks, style.options())) } ?: return
        val ids = SavedPageScript.parseIds(raw).toSet()
        update { saved -> if (saved.onPageIds == ids) saved else saved.copy(onPageIds = ids) }
    }

    private suspend fun refreshPage() {
        val current = context()
        if (current.isClosing) return
        val position = current.position ?: return
        if (position.isFixedPage()) {
            // A bookmark is on this page when it saved this page, or any page of a comic spread.
            val shown = (bookController() as? ComicBookController)?.shownPages()?.map { page -> page + 1 }
            val ids = state().items
                .filter { item ->
                    item.type == SavedItemType.Bookmark &&
                        fixedPageBookmarkShown(item.location.href, item.location.position, position, shown)
                }
                .mapTo(mutableSetOf()) { item -> item.id }
            update { saved -> if (saved.onPageIds == ids) saved else saved.copy(onPageIds = ids) }
            return
        }
        val inChapter = state().items.filter { item -> sameChapterHref(item.location.href, position.href) }
        val generation = savedPagePercentages.generation
        val progression = position.totalProgression
        val words = inChapter.filter { it.type == SavedItemType.Word && it.anchor != null }
        if (progression != null && words.isNotEmpty()) {
            bookController().awaitPageLayout()
            val latest = context()
            if (latest.isClosing || latest.position != position) return
            savedPagePercentages.settled(generation)
            for (item in words) {
                val anchor = item.anchor ?: continue
                val relation = SavedPageScript.parseRelation(bookController().runPageScript(
                    SavedPageScript.placeRelation(PageAnchor(quote = anchor.quote, before = anchor.before, after = anchor.after, progression = item.location.progression)),
                ))
                Logger.d(tag = "SavedPagePercent") { "relation=$relation samePage=${context().position == position} sameItem=${state().items.any { it == item }} generation=$generation" }
                val latest = context()
                if (relation == "on" && !latest.isClosing && latest.position == position && state().items.any { it == item }) {
                    savedPagePercentages.record(item.id, item.pageMeasurementKey(), progression, generation)
                }
            }
        }
        resolveSnippets(inChapter.filter { item -> item.snippetPending && item.anchor == null })
        // A different chapter (or a reflow) needs the marks drawn again. Nothing is drawn
        // until the theme has said what colour they are: drawing earlier would paint them
        // transparent and wipe the ones already on the page.
        if (decorationStyle != null) refreshDecorations()
    }

    /** Bookmarks from before sentences were kept get theirs the first time their chapter is open. */
    private suspend fun resolveSnippets(pending: List<SavedItem>) {
        val ctx = context()
        pending.filter { item -> resolvingSnippets.add(item.id) }.forEach { item ->
            val sentence = SavedPageScript.parseAnchor(
                bookController().runPageScript(SavedPageScript.sentenceAt(item.location.progression ?: 0.0)),
            ) ?: return@forEach
            val tocTitle = ctx.chapterTitleFor(item.location.href, sentence.progression)
            val oldTitle = item.location.chapterTitle?.trim()?.takeIf { title -> title.isNotEmpty() }
            // An old bookmark's title was the chapter, unless the reader renamed it: keep a
            // renamed title as the note so nothing they typed is lost.
            val renamed = oldTitle != null && tocTitle != null && oldTitle != tocTitle.trim()
            saveItems(
                item.copy(
                    anchor = sentence.toTextAnchor(),
                    snippetPending = false,
                    note = item.note ?: oldTitle.takeIf { renamed },
                    location = item.location.copy(
                        chapterTitle = tocTitle ?: item.location.chapterTitle,
                        progression = sentence.progression,
                    ),
                ),
            )
        }
    }

    private suspend fun applySelectionStyle() {
        val eink = decorationStyle?.eink ?: return
        bookController().runPageScript(SavedPageScript.setSelectionStyle(eink))
    }

    // ==================== Helpers ====================

    private suspend fun newItem(
        type: SavedItemType,
        href: String,
        mediaType: String?,
        text: PageText?,
        fallbackPosition: PositionUiModel?,
    ): SavedItem {
        val ctx = context()
        val book = identity()
        val now = Clock.System.now()
        val progression = text?.progression ?: fallbackPosition?.progression
        return SavedItem(
            id = Uuid.random().toString(),
            book = SavedBookRef(
                key = book.selfKey,
                uuid = book.selfUuid,
                title = ctx.bookTitle,
                author = ctx.bookAuthor,
            ),
            type = type,
            location = SavedLocation(
                href = href,
                mediaType = mediaType,
                progression = progression,
                totalProgression = savedTotalProgression(fallbackPosition) { totalProgression(href, progression) },
                position = fallbackPosition?.position,
                chapterTitle = ctx.chapterTitleFor(href, progression) ?: fallbackPosition?.title,
            ),
            anchor = text?.toTextAnchor(),
            color = if (type == SavedItemType.Highlight) HighlightColor.Default else null,
            note = null,
            audio = null,
            snippetPending = text == null && fallbackPosition?.isFixedPage() != true,
            createdAt = now,
            updatedAt = now,
            remoteRevision = null,
        )
    }

    /** Whole-book fraction of a point in a chapter, from where each chapter starts. */
    private suspend fun totalProgression(href: String, progression: Double?): Double? {
        if (progression == null) return null
        val controller = bookController()
        val starts = chapterStarts ?: controller.chapterStartProgressions().also { chapterStarts = it }
        val index = controller.searchReadingOrder().indexOfChapterHref(href)
        if (index < 0 || index >= starts.size) return null
        val start = starts[index]
        val end = starts.getOrNull(index + 1) ?: 1.0
        return (start + (end - start) * progression).coerceIn(0.0, 1.0)
    }

    private suspend fun bookTarget(): String =
        identity().let { languageSettings?.target(appLanguage(), it.selfUuid, currentLanguageIds(it)) } ?: appLanguage()

    private fun setLanguageMode(mode: com.retro99.base.ui.translate.LanguageMode) {
        scope.launch { identity().let { languageSettings?.setMode(it.selfUuid, mode, currentLanguageIds(it)) } }
    }

    private fun currentLanguageIds(book: SavedBookIdentity) = observedLanguageIds ?: languageModeIds(book)

    private suspend fun identity(): SavedBookIdentity =
        identity ?: resolveBook(serverId, bookUuid).also { resolved -> identity = resolved }

    private fun item(id: String): SavedItem? = state().items.firstOrNull { item -> item.id == id }

    private fun nextSerial(): Long = ++serial

    private fun SavedItem.toPageAnchor(): PageAnchor? = anchor?.let { text ->
        PageAnchor(id = id, quote = text.quote, before = text.before, after = text.after, progression = location.progression)
    }

    private fun SavedItem.shareText(): String = buildString {
        val snapshot = word
        if (snapshot != null) append(snapshot.headword).append(" — ").append(snapshot.gloss)
        else append("“").append(text?.oneLine() ?: location.chapterTitle.orEmpty()).append("”")
        val title = context().bookTitle
        if (title.isNotBlank()) append(" — ").append(title)
        if (hasNote) append("\n\n").append(note!!.trim())
    }

    /** A Readium locator with the item's text, so the jump lands on the sentence itself. */
    private fun SavedItem.toSearchResult(): ReaderSearchResult {
        val json = buildJsonObject {
            put("href", location.href)
            put("type", location.mediaType ?: "application/xhtml+xml")
            location.chapterTitle?.let { title -> put("title", title) }
            putJsonObject("locations") {
                location.progression?.let { value -> put("progression", value) }
                location.totalProgression?.let { value -> put("totalProgression", value) }
                location.position?.let { value -> put("position", value) }
            }
            anchor?.let { text ->
                putJsonObject("text") {
                    text.before?.let { value -> put("before", value) }
                    put("highlight", text.quote)
                    text.after?.let { value -> put("after", value) }
                }
            }
        }
        return ReaderSearchResult(
            href = location.href,
            type = location.mediaType ?: "application/xhtml+xml",
            title = location.chapterTitle,
            progression = location.progression,
            position = location.position,
            totalProgression = location.totalProgression,
            before = anchor?.before,
            match = anchor?.quote,
            after = anchor?.after,
            index = -1,
            locatorJson = json.toString(),
        )
    }

    private companion object {
        const val SELECTION_SETTLE_MS = 150L
        const val SELECTION_POLL_MS = 80L
        const val PAGE_SETTLE_MS = 250L
        const val BAR_VISIBLE_MS = 5_000L
        const val SEARCH_MAX_CHARS = 120
        const val SPEAK_FAILURE_VISIBLE_MS = 3_000L
        const val SPEAK_WARM_UP_DELAY_MS = 300L
        const val SPEAK_WORD_LANGUAGE = "en"
    }
}

/**
 * What highlighting [range] saves: the highlights in [existing] whose ids the page script found
 * touching it are folded into the oldest, which keeps its id and every note ([HighlightMerger]).
 */
internal fun mergeSelection(
    existing: List<SavedItem>,
    range: PageText,
    fresh: SavedItem,
    location: SavedLocation,
    color: HighlightColor,
    now: kotlin.time.Instant,
): HighlightMerger.Result = HighlightMerger.merge(
    fresh = fresh,
    overlapping = existing.filter { item -> item.id in range.ids },
    mergedAnchor = range.toTextAnchor(),
    mergedLocation = location,
    pickedColor = color,
    now = now,
)

private fun PageText.toTextAnchor() = TextAnchor(before = before.ifEmpty { null }, quote = quote, after = after.ifEmpty { null })

private fun PageText.toPageAnchor() = PageAnchor(quote = quote, before = before, after = after, progression = progression)

private fun String.oneLine(): String = replace(Regex("\\s+"), " ").trim()

private fun PositionUiModel.pageKey(): String = "$href@${progression ?: 0.0}"

/** Readium's position number is one per kilobyte or so of a file: a page turn changes it, a relayout by a pixel does not. */
internal fun PositionUiModel.isSamePageAs(before: PositionUiModel?): Boolean =
    before != null && href == before.href && position != null && position == before.position &&
        kotlin.math.abs((progression ?: 0.0) - (before.progression ?: 0.0)) < SAME_PAGE_PROGRESSION

/** A pixel of reader height moved a chapter's progression by 0.0055 on the web (QA-BUG-3140); a page is a good deal more. */
private const val SAME_PAGE_PROGRESSION = 0.01

/**
 * Whether a bookmark saved at [href] and 1-based [page] is on screen at [position]: a PDF's
 * href is the whole file, so its page must match; a comic matches any of its [shownPages]
 * (1-based; null means just the position's own page).
 */
internal fun fixedPageBookmarkShown(href: String, page: Int?, position: PositionUiModel, shownPages: List<Int>?): Boolean =
    if (shownPages != null) page in shownPages else href == position.href && page == position.position

/**
 * A saved item's whole-book fraction. A PDF or comic page already knows it (PdfPosition,
 * ComicPosition); its in-page scroll is no chapter fraction, and web's PDF has one "chapter"
 * starting at 0, so working it out there gave 0%. Text books work it out from [fromChapter].
 */
internal suspend fun savedTotalProgression(position: PositionUiModel?, fromChapter: suspend () -> Double?): Double? =
    if (position?.isFixedPage() == true) position.totalProgression ?: fromChapter()
    else fromChapter() ?: position?.totalProgression

/** Whether the book's language [bookLanguage] is the language [target] already (base tags compared). */
internal fun sameLanguage(bookLanguage: String?, target: String): Boolean =
    com.retro99.base.bookLanguageCode(bookLanguage)?.let { it == target.substringBefore('-').lowercase() } == true
