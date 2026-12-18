package com.retro99.reader.ui.tts

import com.retro99.base.ui.translate.TranslationFailure
import com.retro99.base.ui.translate.TranslationResult

/** How many sentences after the one starting are translated ahead (the web's Listen translated). */
const val LISTEN_AHEAD = 2

/** The sentences to translate when the one at [at] starts: it and [LISTEN_AHEAD] after it, within the chapter, not [asked] for yet. */
fun listenWanted(at: Int, lastIndex: Int, asked: Set<Int>): List<Int> =
    if (at < 0) emptyList() else (at..minOf(at + LISTEN_AHEAD, lastIndex)).filter { it !in asked }

/** What is spoken for a translation result: the translation, or null when the sentence is read as it is. */
fun listenSpoken(result: TranslationResult): String? =
    (result as? TranslationResult.Text)?.text?.takeIf { it.isNotBlank() }

/** What the listener is told about a result: only a missing model (it can be downloaded), once. */
fun listenHint(result: TranslationResult): BilingualHint? =
    BilingualHint.NoModel.takeIf { (result as? TranslationResult.Failure)?.reason == TranslationFailure.ModelMissing }

/**
 * Whether the engine is told of a result: a translation always, a missing one only for the sentence being read (it is waiting
 * for it). A sentence ahead with none is asked for again when its turn comes, as the language pack may be downloaded by then.
 */
fun listenTell(spoken: String?, sentence: Int, current: Int): Boolean = spoken != null || sentence == current
