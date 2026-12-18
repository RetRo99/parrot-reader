package com.retro99.reader.ui.reader

import com.retro99.reader.domain.pronunciation.PronunciationLexicon
import com.retro99.reader.domain.pronunciation.PronunciationRule
import com.retro99.reader.domain.pronunciation.PronunciationScope
import com.retro99.reader.domain.pronunciation.ResolveBookSeriesKeysUseCase
import com.retro99.reader.domain.pronunciation.ScopedPronunciationRule
import com.retro99.reader.ui.navigator.TtsController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The word being fixed: what it says, how it should sound, and how far the fix reaches. */
data class PronunciationForm(
    val word: String = "",
    val sounds: String = "",
    val series: Boolean = false,
    val allBooks: Boolean = false,
    /** The saved rule this edits, replaced when saved; null for a new one. */
    val editing: ScopedPronunciationRule? = null,
    /** Hear found no voice that can speak it: the sheet says so (QA-BUG-0433). */
    val hearUnavailable: Boolean = false,
) {
    val canSave: Boolean get() = word.isNotBlank() && sounds.isNotBlank()
}

data class PronunciationUi(
    /** The sheet is open: the form when [form] is set, else the list. */
    val visible: Boolean = false,
    val form: PronunciationForm? = null,
    val rules: List<ScopedPronunciationRule> = emptyList(),
    /** The book belongs to a series, so the series switch is offered. */
    val hasSeries: Boolean = false,
)

sealed interface PronunciationAction {
    data object OpenList : PronunciationAction
    data class OpenForm(val word: String) : PronunciationAction
    data class Edit(val rule: ScopedPronunciationRule) : PronunciationAction
    data class Delete(val rule: ScopedPronunciationRule) : PronunciationAction
    data class SetWord(val word: String) : PronunciationAction
    data class SetSounds(val sounds: String) : PronunciationAction
    data class SetSeries(val on: Boolean) : PronunciationAction
    data class SetAllBooks(val on: Boolean) : PronunciationAction
    data object Hear : PronunciationAction
    data object Save : PronunciationAction
    /** Back from the form to the list, or closes the sheet from the list. */
    data object Back : PronunciationAction
    data object Close : PronunciationAction
}

/** The reader's pronunciation sheet: owns its state and the lexicon calls; the ViewModel only forwards actions. */
internal class ReaderPronunciation(
    private val scope: CoroutineScope,
    private val serverId: String,
    private val bookUuid: String,
    private val lexicon: PronunciationLexicon,
    private val seriesKeys: ResolveBookSeriesKeysUseCase,
    private val state: () -> PronunciationUi,
    private val update: ((PronunciationUi) -> PronunciationUi) -> Unit,
    private val tts: () -> TtsController?,
    private val language: () -> String?,
) {
    /** Learns the book's series, so a series fix reaches it from the queue and the engine too. */
    fun start() {
        update { it.copy(rules = lexicon.rulesFor(bookUuid), hasSeries = lexicon.hasSeries(bookUuid)) }
        scope.launch {
            // Asked again each time the reader opens: a series change in the library is picked up.
            seriesKeys(serverId, bookUuid)?.let { keys -> lexicon.rememberSeries(bookUuid, keys) }
            update { it.copy(rules = lexicon.rulesFor(bookUuid), hasSeries = lexicon.hasSeries(bookUuid)) }
        }
    }

    fun on(action: PronunciationAction) {
        when (action) {
            PronunciationAction.OpenList -> update { it.copy(visible = true, form = null, rules = lexicon.rulesFor(bookUuid)) }
            is PronunciationAction.OpenForm -> update { it.copy(visible = true, form = PronunciationForm(word = action.word), rules = lexicon.rulesFor(bookUuid)) }
            is PronunciationAction.Edit -> update {
                it.copy(
                    form = PronunciationForm(
                        word = action.rule.rule.word,
                        sounds = action.rule.rule.sounds,
                        series = action.rule.scope == PronunciationScope.Series,
                        allBooks = action.rule.scope == PronunciationScope.All,
                        editing = action.rule,
                    ),
                )
            }
            is PronunciationAction.Delete -> {
                lexicon.remove(bookUuid, action.rule.rule.word, action.rule.scope)
                update { it.copy(rules = lexicon.rulesFor(bookUuid)) }
            }
            is PronunciationAction.SetWord -> form { it.copy(word = action.word.take(MAX_LENGTH)) }
            is PronunciationAction.SetSounds -> form { it.copy(sounds = action.sounds.take(MAX_LENGTH), hearUnavailable = false) }
            is PronunciationAction.SetSeries -> form { it.copy(series = action.on) }
            is PronunciationAction.SetAllBooks -> form { it.copy(allBooks = action.on) }
            PronunciationAction.Hear -> state().form?.sounds?.trim()?.takeIf { it.isNotEmpty() }?.let { sounds ->
                val language = language()?.substringBefore('-') ?: DEFAULT_LANGUAGE
                scope.launch {
                    val controller = tts()
                    val spoke = speakIfPossible({ controller?.canSpeakWord(language) == true }) { controller?.speakText(sounds, language) }
                    form { it.copy(hearUnavailable = !spoke) }
                }
            }
            PronunciationAction.Save -> save()
            PronunciationAction.Back -> {
                tts()?.stopWord()
                update { if (it.form != null) it.copy(form = null) else it.copy(visible = false) }
            }
            PronunciationAction.Close -> {
                tts()?.stopWord()
                update { it.copy(visible = false, form = null) }
            }
        }
    }

    private fun form(change: (PronunciationForm) -> PronunciationForm) = update { ui -> ui.copy(form = ui.form?.let(change)) }

    private fun save() {
        val form = state().form?.takeIf { it.canSave } ?: return
        val rule = PronunciationRule(form.word, form.sounds)
        // An edit replaces its rule, except that narrowing keeps the wider rule for the other books.
        form.editing?.let { old -> lexicon.replace(bookUuid, old, rule, scopeOf(form)) }
            ?: lexicon.save(bookUuid, rule, scopeOf(form))
        tts()?.stopWord()
        // Back to the list when one was behind it, else closed: the word was fixed from the page.
        update { it.copy(rules = lexicon.rulesFor(bookUuid), form = null, visible = form.editing != null) }
    }

    private fun scopeOf(form: PronunciationForm) = when {
        form.allBooks -> PronunciationScope.All
        form.series && state().hasSeries -> PronunciationScope.Series
        else -> PronunciationScope.Book
    }

    companion object {
        private const val MAX_LENGTH = 80
        private const val DEFAULT_LANGUAGE = "en"
    }
}

/**
 * The word a selection offers to fix: up to three words (a name like "Mr. Darcy"), without the punctuation round it
 * or a closing 's. Null for anything longer or without a letter.
 */
fun pronunciationWordOf(quote: String): String? {
    val cleaned = quote.replace(Regex("\\s+"), " ").trim()
        .trim { !it.isLetterOrDigit() }
        .removeSuffix("'s").removeSuffix("’s")
    if (cleaned.isEmpty() || cleaned.length > MAX_SELECTION_LENGTH) return null
    if (cleaned.none { it.isLetter() }) return null
    if (cleaned.split(' ').size > MAX_SELECTION_WORDS) return null
    return cleaned
}

private const val MAX_SELECTION_LENGTH = 40
private const val MAX_SELECTION_WORDS = 3

/** Speaks when a voice can; false (nothing spoken) when none can, so the sheet can say so instead of staying silent. */
internal suspend fun speakIfPossible(canSpeak: suspend () -> Boolean, speak: () -> Unit): Boolean =
    canSpeak().also { can -> if (can) speak() }
