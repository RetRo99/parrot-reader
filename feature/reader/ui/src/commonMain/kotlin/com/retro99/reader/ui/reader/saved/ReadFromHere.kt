package com.retro99.reader.ui.reader.saved

import com.retro99.reader.ui.navigator.BookController
import com.retro99.reader.ui.navigator.PageAnchor
import com.retro99.reader.ui.navigator.SavedPageScript

/** "Read from here" in the selection panel: read-aloud from the sentence holding the selection's start. */
internal class ReadFromHere(
    private val bookController: () -> BookController,
    /** Starts read-aloud at a sentence element of a chapter, as a double-tapped sentence does. */
    private val readFrom: (sentenceId: String, chapterHref: String) -> Unit,
) {
    /** The platform answers; see [BookController.canReadFromSelection]. */
    val offered: Boolean get() = bookController().canReadFromSelection

    suspend fun press(chapterHref: String, anchor: PageAnchor, clearSelection: () -> Unit) {
        // Read before the selection goes; sentences after, since cutting the chapter into them
        // (read-aloud off until now) would break the selection.
        val offset = SavedPageScript.decode(
            bookController().runPageScript(SavedPageScript.selectionStartOffset(anchor)),
        )?.toIntOrNull()
        clearSelection()
        offset ?: return
        val sentences = bookController().getChapterSentences().filter { it.elementId != null && it.startOffset != null }
        val sentence = sentences.filter { it.startOffset!! <= offset }.maxByOrNull { it.startOffset!! }
            ?: sentences.minByOrNull { it.startOffset!! }
            ?: return
        readFrom(sentence.elementId!!, chapterHref)
    }
}
