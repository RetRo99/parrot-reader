package com.retro99.books.data

import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.decodeStoredObject
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * A book's own settings live in preference keys that hold its id, so a merge or rename of the book moves them
 * too. The list is the per-book keys of `PreferencesKey`: a new one that holds a library book's id goes here
 * (the design `docs/release-1.0/BOOK-FINGERPRINT-DESIGN.md`, section 1.2). A value the surviving book already
 * has is kept; ids inside lists are rewritten.
 */
internal object BookPreferencesMover {
    /** The servers a library book is opened under: a device file, and a Parrot Cloud copy. */
    private val LIBRARY_SERVERS = listOf(LOCAL_SERVER_ID, PARROT_CLOUD_SERVER_ID)

    fun move(preferences: Preferences, fromId: String, intoId: String, profileId: String) {
        if (fromId == intoId) return
        fun scoped(key: PreferencesKey) = PreferencesKey.UserScoped(profileId, key.name)

        fun moveText(from: PreferencesKey, into: PreferencesKey, canReplace: (String, String) -> Boolean = { _, _ -> false }) {
            val value = preferences.getStringOrNull(from) ?: return
            val destination = preferences.getStringOrNull(into)
            if (destination == null || canReplace(destination, value)) preferences.putString(into, value)
            preferences.remove(from)
        }

        fun moveBoth(from: PreferencesKey, into: PreferencesKey) {
            moveText(from, into)
            moveText(scoped(from), scoped(into))
        }

        fun rewriteIds(key: PreferencesKey) {
            val value = preferences.getStringOrNull(key) ?: return
            if (fromId in value) preferences.putString(key, value.replace(fromId, intoId))
        }

        // Cast is on or off: only "on" is worth keeping.
        if (preferences.getBoolean(PreferencesKey.CastEnabled(fromId))) {
            preferences.putBoolean(PreferencesKey.CastEnabled(intoId), true)
        }
        preferences.remove(PreferencesKey.CastEnabled(fromId))

        moveBoth(PreferencesKey.BookLanguageMode(fromId), PreferencesKey.BookLanguageMode(intoId))
        moveText(PreferencesKey.BookLanguageTarget(fromId), PreferencesKey.BookLanguageTarget(intoId))
        val survivingHardcoverLink = PreferencesKey.HardcoverLink(intoId)
        moveText(PreferencesKey.HardcoverLink(fromId), survivingHardcoverLink)
        val linkedBookId = preferences.getObject<JsonObject>(survivingHardcoverLink)?.hardcoverBookId()
        val oldHardcoverPush = PreferencesKey.HardcoverPush(fromId)
        val newHardcoverPush = PreferencesKey.HardcoverPush(intoId)
        val oldScopedPush = scoped(oldHardcoverPush)
        val newScopedPush = scoped(newHardcoverPush)
        val keepsLegacyDestination = preferences.getStringOrNull(newScopedPush) == null &&
            preferences.getObject<JsonObject>(newHardcoverPush)?.let { push ->
                val bookId = push.hardcoverBookId()
                bookId != null && (linkedBookId == null || linkedBookId == bookId) && push.ownedRatingEdit(profileId) != null
            } == true
        val promotedLegacyEdit = !keepsLegacyDestination && preferences.getStringOrNull(oldScopedPush) == null &&
            moveLegacyHardcoverEdit(preferences, oldHardcoverPush, newHardcoverPush, newScopedPush, profileId, linkedBookId)
        if (!promotedLegacyEdit) moveText(oldHardcoverPush, newHardcoverPush)
        if (keepsLegacyDestination) {
            preferences.remove(oldScopedPush)
        } else {
            moveText(oldScopedPush, newScopedPush) { destination, source ->
                decodeStoredObject<JsonObject>(destination)
                    ?.canReplaceHardcoverPush(decodeStoredObject<JsonObject>(source), profileId, linkedBookId) == true
            }
        }
        moveBoth(PreferencesKey.PronunciationRules("book:$fromId"), PreferencesKey.PronunciationRules("book:$intoId"))
        moveBoth(PreferencesKey.PronunciationSeries(fromId), PreferencesKey.PronunciationSeries(intoId))
        LIBRARY_SERVERS.forEach { server ->
            moveBoth(PreferencesKey.RecentBookSearches(server, fromId), PreferencesKey.RecentBookSearches(server, intoId))
            moveBoth(PreferencesKey.PreviouslyOffered(server, fromId), PreferencesKey.PreviouslyOffered(server, intoId))
            moveBoth(PreferencesKey.FurthestReadPosition(server, fromId), PreferencesKey.FurthestReadPosition(server, intoId))
            moveBoth(PreferencesKey.PositionChoice(server, fromId), PreferencesKey.PositionChoice(server, intoId))
            moveBoth(PreferencesKey.NarrationAudioFile(server, fromId), PreferencesKey.NarrationAudioFile(server, intoId))
            moveBoth(PreferencesKey.AudiobookChapters(server, fromId), PreferencesKey.AudiobookChapters(server, intoId))
            moveBoth(PreferencesKey.ReadAloudSentencePlace(server, fromId), PreferencesKey.ReadAloudSentencePlace(server, intoId))
            moveBoth(PreferencesKey.ComicRightToLeft(server, fromId), PreferencesKey.ComicRightToLeft(server, intoId))
            val books = PreferencesKey.ReadAloudSentencePlaceBooks(server)
            rewriteIds(books)
            rewriteIds(scoped(books))
        }
        // The index lists "<server>\t<book>" lines so sign out can find the keys above.
        preferences.getStringOrNull(PreferencesKey.PositionChoiceIndex)?.let { index ->
            if (fromId in index) preferences.putString(PreferencesKey.PositionChoiceIndex, index.lines().map { it.replace(fromId, intoId) }.distinct().joinToString("\n"))
        }
        rewriteIds(PreferencesKey.AudiobookQueue(profileId))
        rewriteIds(PreferencesKey.PreparedAudioDropboxOfferDismissed)
    }

    /** A legacy edit must get its own slot if a destination record would hide it. */
    private fun moveLegacyHardcoverEdit(
        preferences: Preferences,
        source: PreferencesKey,
        destination: PreferencesKey,
        scopedDestination: PreferencesKey,
        profileId: String,
        linkedBookId: Long?,
    ): Boolean {
        val rawDestination = preferences.getStringOrNull(destination)
        val rawScopedDestination = preferences.getStringOrNull(scopedDestination)
        if (rawDestination == null && rawScopedDestination == null) return false

        val record = preferences.getObject<JsonObject>(source) ?: return false
        if (record.ownedRatingEdit(profileId) == null) return false
        val moving = JsonObject(record.filterKeys { it == "bookId" || it == "ratingEdit" })
        val existing = decodeStoredObject<JsonObject>(rawScopedDestination)
        if (rawScopedDestination != null && existing != moving &&
            existing?.canReplaceHardcoverPush(moving, profileId, linkedBookId) != true
        ) return false

        preferences.putObject(scopedDestination, moving)
        val remaining = JsonObject(record - "ratingEdit")
        if (remaining.filterKeys { it != "bookId" }.values.all { it == JsonNull }) {
            preferences.remove(source)
        } else if (rawDestination == null) {
            preferences.putObject(destination, remaining)
            preferences.remove(source)
        } else {
            preferences.putObject(source, remaining)
        }
        return true
    }

    private fun JsonObject.ownedRatingEdit(profileId: String): JsonObject? {
        val edit = this["ratingEdit"] as? JsonObject ?: return null
        val owner = edit["owner"] as? JsonObject ?: return null
        if ((owner["profileId"] as? JsonPrimitive)?.contentOrNull != profileId) return null
        if ((owner["accountId"] as? JsonPrimitive)?.longOrNull == null) return null
        return edit.takeIf { (it["id"] as? JsonPrimitive)?.contentOrNull != null }
    }

    private fun JsonObject.hardcoverBookId() = (this["bookId"] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.canReplaceHardcoverPush(incoming: JsonObject?, profileId: String, linkedBookId: Long?): Boolean {
        // Empty scoped records only suppress legacy fallback.
        if (values.all { it == JsonNull }) return true
        val existingBookId = hardcoverBookId() ?: return false
        return linkedBookId != null && existingBookId != linkedBookId &&
            incoming != null && incoming.hardcoverBookId() == linkedBookId && incoming.ownedRatingEdit(profileId) != null
    }
}
