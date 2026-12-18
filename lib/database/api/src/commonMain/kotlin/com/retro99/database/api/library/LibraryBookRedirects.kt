package com.retro99.database.api.library

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Where a library book went when its id changed (a rename or a merge), for this run of the app (QA-BUG-0556).
 * A reader open on the old id keeps saving under it; the save follows the redirect. Recorded once the rename's transaction
 * has committed, and only followed when the old book row is gone, so a rename that rolled back changes nothing.
 * Redirects and deleted ids live in one immutable [State], so a reader that takes a [snapshot] never sees one without the other.
 */
object LibraryBookRedirects {
    class State internal constructor(
        internal val profileId: String?,
        private val moved: Map<String, String>,
        // Newest level first, each older than the one before; a key's newest entry wins. True when library_books still
        // holds a tombstone (a hard delete is remembered only for the session); null means the id was forgotten.
        // Levels merge when the older is no bigger than the newer, so a record costs O(log n) copies, not a copy of the set (QA-BUG-1146).
        private val deleted: List<Map<String, Boolean?>>,
    ) {
        private fun entry(id: String): Boolean? {
            for (level in deleted) if (id in level) return level[id]
            return null
        }

        fun wasDeleted(id: String): Boolean = entry(id) != null

        /** The id [id] became, following a chain of renames, or null when it never moved. */
        fun target(id: String): String? {
            var current = id
            val seen = mutableSetOf(id)
            while (true) {
                val next = moved[current] ?: break
                if (!seen.add(next)) break
                current = next
            }
            return current.takeIf { it != id }
        }

        internal fun withMoved(fromId: String, intoId: String) = State(profileId, moved + (fromId to intoId), deleted)

        internal fun withDeleted(id: String, persisted: Boolean) =
            if (entry(id) == persisted) this else State(profileId, moved, pushed(id, persisted))

        internal fun withoutDeleted(id: String) =
            if (entry(id) == null) this else State(profileId, moved, pushed(id, null))

        private fun pushed(id: String, value: Boolean?): List<Map<String, Boolean?>> {
            var top = mapOf(id to value)
            var rest = deleted
            while (rest.isNotEmpty() && rest.first().size <= top.size) {
                top = rest.first() + top
                rest = rest.drop(1)
            }
            return listOf(top) + rest
        }

        internal fun withoutAccountSession() =
            State(profileId, emptyMap(), listOf(deleted.asReversed().fold(emptyMap<String, Boolean?>()) { all, level -> all + level }.filterValues { it == true }))
    }

    private val state = MutableStateFlow(State(null, emptyMap(), emptyList()))

    /** One consistent view of the redirects and the deleted ids: read both answers from it, not from two calls. */
    fun snapshot(): State = state.value

    fun record(fromId: String, intoId: String) {
        if (fromId != intoId) state.update { it.withMoved(fromId, intoId) }
    }

    /** Forgets the state of a profile whose database is being closed. */
    fun clear() {
        state.value = State(null, emptyMap(), emptyList())
    }

    /** Seeds one physical profile before its database becomes available to writers. */
    fun openProfile(profileId: String, persistedDeletedIds: List<String>) {
        state.value = State(profileId, emptyMap(), listOf(persistedDeletedIds.associateWith { true }))
    }

    /** Ending a cloud session drops aliases and hard deletes. The open profile's tombstones remain on disk. */
    fun endAccountSession(profileId: String) {
        state.update {
            if (it.profileId == null || it.profileId == profileId) it.withoutAccountSession() else it
        }
    }

    /** The library deleted book [id] (QA-BUG-1110): a reader still open on it must not write rows for it. */
    fun recordDeleted(id: String, persisted: Boolean = false) {
        state.update { it.withDeleted(id, persisted) }
    }

    /** The book is in the library again (a pull or an import brought it back). */
    fun forgetDeleted(id: String) {
        state.update { it.withoutDeleted(id) }
    }

    fun wasDeleted(id: String): Boolean = snapshot().wasDeleted(id)

    fun target(id: String): String? = snapshot().target(id)
}
