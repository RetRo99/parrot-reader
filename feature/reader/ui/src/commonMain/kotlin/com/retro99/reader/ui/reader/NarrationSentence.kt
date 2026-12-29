package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.SavedPageScript
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Recorded narration starts only at a sentence its media overlay has a clip for. A narrated chapter's page can also hold
 * Parrot's own app-voice spans (`parrot-sentence-N`): "Listen" on a selection, the device voice and its player build them
 * inside the book's overlay sentences. A double tap or a selection that names one of those plays the overlay sentence
 * holding it, never the chapter's first clip (QA-BUG-NEW-user-email-2).
 */
internal object NarrationSentence {

    /** [requested] when narration has a clip for it, else the nearest enclosing element that has one, else [requested]. */
    fun pick(requested: String, enclosingIds: List<String>, clipIds: Set<String>): String =
        if (requested in clipIds) requested else enclosingIds.firstOrNull { it in clipIds } ?: requested

    /** The ids of the elements around [id] on the page shown, nearest first, as a JSON array string. */
    fun enclosingIdsScript(id: String): String {
        val quoted = Json.encodeToString(String.serializer(), id)
        return "(function(id){var ids=[];var el=document.getElementById(id);" +
            "for(el=el&&el.parentElement;el&&el!==document.body;el=el.parentElement){if(el.id)ids.push(el.id);}" +
            "return JSON.stringify(ids);})($quoted)"
    }

    /** [enclosingIdsScript]'s answer as the platform hands it back; empty when the page did not answer. */
    fun parseIds(raw: String?): List<String> = SavedPageScript.decode(raw)
        ?.let { body -> runCatching { Json.decodeFromString(ListSerializer(String.serializer()), body) }.getOrNull() }
        .orEmpty()
}
