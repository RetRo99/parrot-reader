package com.retro99.books.data

import com.retro99.preferences.api.PositionChoiceKeys
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookPreferencesMoverTest {

    private val preferences = InMemoryPreferences()

    @Test
    fun `a book's global settings follow its new id`() {
        preferences.putBoolean(PreferencesKey.CastEnabled(FROM), true)
        preferences.putString(PreferencesKey.BookLanguageMode(FROM), "bilingual")
        preferences.putString(PreferencesKey.PronunciationRules("book:$FROM"), """[{"from":"a"}]""")
        preferences.putString(PreferencesKey.PronunciationSeries(FROM), "series:one")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertTrue(preferences.getBoolean(PreferencesKey.CastEnabled(INTO)))
        assertEquals("bilingual", preferences.getStringOrNull(PreferencesKey.BookLanguageMode(INTO)))
        assertEquals("""[{"from":"a"}]""", preferences.getStringOrNull(PreferencesKey.PronunciationRules("book:$INTO")))
        assertEquals("series:one", preferences.getStringOrNull(PreferencesKey.PronunciationSeries(INTO)))
    }

    @Test
    fun `a remembered position choice is listed under the new id so sign out still clears it`() {
        PositionChoiceKeys.put(preferences, "local", FROM, "sig")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("sig", preferences.getStringOrNull(PreferencesKey.PositionChoice("local", INTO)))
        PositionChoiceKeys.clear(preferences)
        assertNull(preferences.getStringOrNull(PreferencesKey.PositionChoice("local", INTO)))
    }

    @Test
    fun `a Hardcover match and what was sent for it follow the book's new id`() {
        preferences.putString(PreferencesKey.HardcoverLink(FROM), """{"bookId":7,"rating":4.5}""")
        preferences.putString(PreferencesKey.HardcoverPush(FROM), """{"userBookId":99,"status":3}""")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("""{"bookId":7,"rating":4.5}""", preferences.getStringOrNull(PreferencesKey.HardcoverLink(INTO)))
        assertEquals("""{"userBookId":99,"status":3}""", preferences.getStringOrNull(PreferencesKey.HardcoverPush(INTO)))
        assertNull(preferences.getStringOrNull(PreferencesKey.HardcoverLink(FROM)))
        assertNull(preferences.getStringOrNull(PreferencesKey.HardcoverPush(FROM)))
    }

    @Test
    fun `a Hardcover book move carries only the active profile's pending state`() {
        val first = scoped(PreferencesKey.HardcoverPush(FROM))
        val moved = scoped(PreferencesKey.HardcoverPush(INTO))
        val second = PreferencesKey.UserScoped("profile-2", PreferencesKey.HardcoverPush(FROM).name)
        val secondTarget = PreferencesKey.UserScoped("profile-2", PreferencesKey.HardcoverPush(INTO).name)
        preferences.putString(first, """{"bookId":7,"ratingEdit":{"id":"first"}}""")
        preferences.putString(second, """{"bookId":7,"ratingEdit":{"id":"second"}}""")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("""{"bookId":7,"ratingEdit":{"id":"first"}}""", preferences.getStringOrNull(moved))
        assertNull(preferences.getStringOrNull(first))
        assertEquals("""{"bookId":7,"ratingEdit":{"id":"second"}}""", preferences.getStringOrNull(second))
        assertNull(preferences.getStringOrNull(secondTarget))
    }

    @Test
    fun `a pending Hardcover rating moves over an empty scoped destination`() {
        val source = scoped(PreferencesKey.HardcoverPush(FROM))
        val target = scoped(PreferencesKey.HardcoverPush(INTO))
        val pending = """{"bookId":7,"ratingEdit":{"id":"pending","rating":4.5,"owner":{"profileId":"$PROFILE","accountId":42}}}"""
        preferences.putString(source, pending)
        preferences.putString(target, "{}") // Scoped empty value used when unlinking with a legacy record.

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals(pending, preferences.getStringOrNull(target))
        assertNull(preferences.getStringOrNull(source))
    }

    @Test
    fun `an owned legacy pending rating survives moving onto a previously unlinked book`() {
        val source = PreferencesKey.HardcoverPush(FROM)
        val target = PreferencesKey.HardcoverPush(INTO)
        val pending = """{"bookId":7,"ratingEdit":{"id":"legacy-pending","rating":4.5,"owner":{"profileId":"$PROFILE","accountId":42}}}"""
        preferences.putString(source, pending)
        preferences.putString(scoped(target), "{}") // Store value after unlink with a raw legacy record.

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals(pending, preferences.getStringOrNull(scoped(target)))
        assertNull(preferences.getStringOrNull(source))
    }

    @Test
    fun `a legacy pending rating moves without replacing another profile's legacy destination`() {
        val source = PreferencesKey.HardcoverPush(FROM)
        val target = PreferencesKey.HardcoverPush(INTO)
        val pending = """{"bookId":7,"ratingEdit":{"id":"legacy-pending","owner":{"profileId":"$PROFILE","accountId":42}}}"""
        val foreign = """{"bookId":7,"userBookId":99,"rating":2.5,"ratingOwner":{"profileId":"profile-2","accountId":88},"ratingEdit":{"id":"foreign-pending","rating":2.0,"owner":{"profileId":"profile-2","accountId":88}}}"""
        preferences.putString(source, pending)
        preferences.putString(target, foreign)
        preferences.putString(scoped(target), "{}")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals(pending, preferences.getStringOrNull(scoped(target)))
        assertEquals(foreign, preferences.getStringOrNull(target))
        assertNull(preferences.getStringOrNull(source))
    }

    @Test
    fun `promoting a legacy edit does not import ownerless progress into its scoped record`() {
        val source = PreferencesKey.HardcoverPush(FROM)
        val target = PreferencesKey.HardcoverPush(INTO)
        val edit = """"ratingEdit":{"id":"legacy-pending","owner":{"profileId":"$PROFILE","accountId":42}}"""
        val history = """{"bookId":7,"userBookId":43,"status":3}"""
        preferences.putString(source, """{"bookId":7,"userBookId":43,"status":3,$edit}""")
        preferences.putString(scoped(target), "{}")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("""{"bookId":7,$edit}""", preferences.getStringOrNull(scoped(target)))
        assertEquals(history, preferences.getStringOrNull(target))
        assertNull(preferences.getStringOrNull(source))
    }

    @Test
    fun `an unlinked source does not hide the surviving book's legacy pending rating`() {
        keepsTheSurvivingLegacyEdit(sourceScoped = "{}")
    }

    @Test
    fun `a matched source does not hide the surviving book's legacy pending rating`() {
        val pending = """{"bookId":7,"ratingEdit":{"id":"source","rating":4.5,"owner":{"profileId":"$PROFILE","accountId":42}}}"""
        keepsTheSurvivingLegacyEdit(sourceScoped = pending)
    }

    @Test
    fun `a legacy source does not hide the surviving book's legacy pending rating`() {
        val pending = """{"bookId":7,"ratingEdit":{"id":"source","rating":4.5,"owner":{"profileId":"$PROFILE","accountId":42}}}"""
        keepsTheSurvivingLegacyEdit(sourceRaw = pending)
    }

    @Test
    fun `a pending edit follows the move when the destination legacy edit belongs to another profile`() {
        val source = PreferencesKey.HardcoverPush(FROM)
        val target = PreferencesKey.HardcoverPush(INTO)
        val incoming = """{"bookId":8,"ratingEdit":{"id":"source","rating":4.5,"owner":{"profileId":"$PROFILE","accountId":42}}}"""
        val foreign = """{"bookId":8,"ratingEdit":{"id":"foreign","owner":{"profileId":"profile-2","accountId":88}}}"""
        preferences.putString(scoped(source), incoming)
        preferences.putString(target, foreign)
        preferences.putString(PreferencesKey.HardcoverLink(INTO), """{"bookId":8}""")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals(incoming, preferences.getStringOrNull(scoped(target)))
        assertEquals(foreign, preferences.getStringOrNull(target))
    }

    @Test
    fun `a pending edit follows the move when the destination legacy edit belongs to an obsolete match`() {
        val source = PreferencesKey.HardcoverPush(FROM)
        val target = PreferencesKey.HardcoverPush(INTO)
        val incoming = """{"bookId":8,"ratingEdit":{"id":"source","rating":4.5,"owner":{"profileId":"$PROFILE","accountId":42}}}"""
        val stale = """{"bookId":7,"ratingEdit":{"id":"stale","owner":{"profileId":"$PROFILE","accountId":42}}}"""
        preferences.putString(scoped(source), incoming)
        preferences.putString(target, stale)
        preferences.putString(PreferencesKey.HardcoverLink(INTO), """{"bookId":8}""")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals(incoming, preferences.getStringOrNull(scoped(target)))
    }

    @Test
    fun `a pending edit follows the move when the target had already suppressed its legacy edit`() {
        val source = PreferencesKey.HardcoverPush(FROM)
        val target = PreferencesKey.HardcoverPush(INTO)
        val incoming = """{"bookId":8,"ratingEdit":{"id":"source","rating":4.5,"owner":{"profileId":"$PROFILE","accountId":42}}}"""
        val suppressed = """{"bookId":8,"ratingEdit":{"id":"suppressed","owner":{"profileId":"$PROFILE","accountId":42}}}"""
        preferences.putString(scoped(source), incoming)
        preferences.putString(target, suppressed)
        preferences.putString(scoped(target), "{}")
        preferences.putString(PreferencesKey.HardcoverLink(INTO), """{"bookId":8}""")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals(incoming, preferences.getStringOrNull(scoped(target)))
    }

    private fun keepsTheSurvivingLegacyEdit(sourceScoped: String? = null, sourceRaw: String? = null) {
        val source = PreferencesKey.HardcoverPush(FROM)
        val target = PreferencesKey.HardcoverPush(INTO)
        val established = """{"bookId":8,"ratingEdit":{"id":"target","owner":{"profileId":"$PROFILE","accountId":42}}}"""
        sourceScoped?.let { preferences.putString(scoped(source), it) }
        sourceRaw?.let { preferences.putString(source, it) }
        preferences.putString(target, established)
        if (sourceScoped != "{}") preferences.putString(PreferencesKey.HardcoverLink(FROM), """{"bookId":7}""")
        preferences.putString(PreferencesKey.HardcoverLink(INTO), """{"bookId":8}""")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("""{"bookId":8}""", preferences.getStringOrNull(PreferencesKey.HardcoverLink(INTO)))
        assertNull(preferences.getStringOrNull(scoped(target)))
        assertEquals(established, preferences.getStringOrNull(target))
        assertNull(preferences.getStringOrNull(scoped(source)))
        assertNull(preferences.getStringOrNull(source))
    }

    @Test
    fun `a pending scoped edit for the surviving match replaces old scoped match state`() {
        moveOntoRematchedHardcoverBook(sourceBookId = 8, targetBookId = 7, legacySource = false, incomingWins = true)
    }

    @Test
    fun `a pending legacy edit for the surviving match replaces old scoped match state`() {
        moveOntoRematchedHardcoverBook(sourceBookId = 8, targetBookId = 7, legacySource = true, incomingWins = true)
    }

    @Test
    fun `a current scoped destination stays when another edit for that match moves in`() {
        moveOntoRematchedHardcoverBook(sourceBookId = 8, targetBookId = 8, legacySource = false, incomingWins = false)
    }

    @Test
    fun `a stale incoming scoped edit cannot replace old scoped match state`() {
        moveOntoRematchedHardcoverBook(sourceBookId = 6, targetBookId = 7, legacySource = false, incomingWins = false)
    }

    @Test
    fun `a stale incoming legacy edit cannot replace old scoped match state`() {
        moveOntoRematchedHardcoverBook(sourceBookId = 6, targetBookId = 7, legacySource = true, incomingWins = false)
    }

    private fun moveOntoRematchedHardcoverBook(sourceBookId: Int, targetBookId: Int, legacySource: Boolean, incomingWins: Boolean) {
        val rawSource = PreferencesKey.HardcoverPush(FROM)
        val source = if (legacySource) rawSource else scoped(rawSource)
        val target = scoped(PreferencesKey.HardcoverPush(INTO))
        val incoming = """{"bookId":$sourceBookId,"ratingEdit":{"id":"incoming","rating":4.5,"owner":{"profileId":"$PROFILE","accountId":42}}}"""
        val before = """{"bookId":$targetBookId,"userBookId":99,"status":3}"""
        preferences.putString(source, incoming)
        preferences.putString(target, before)
        preferences.putString(PreferencesKey.HardcoverLink(FROM), """{"bookId":$sourceBookId}""")
        preferences.putString(PreferencesKey.HardcoverLink(INTO), """{"bookId":8}""")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("""{"bookId":8}""", preferences.getStringOrNull(PreferencesKey.HardcoverLink(INTO)))
        assertEquals(if (incomingWins) incoming else before, preferences.getStringOrNull(target))
        assertNull(preferences.getStringOrNull(source))
    }

    @Test
    fun `a populated Hardcover destination keeps its established scoped state`() {
        val source = scoped(PreferencesKey.HardcoverPush(FROM))
        val target = scoped(PreferencesKey.HardcoverPush(INTO))
        val established = """{"bookId":8,"userBookId":55,"status":3}"""
        preferences.putString(source, """{"bookId":7,"ratingEdit":{"id":"pending","rating":4.5,"owner":{"profileId":"$PROFILE","accountId":42}}}""")
        preferences.putString(target, established)

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals(established, preferences.getStringOrNull(target))
        assertNull(preferences.getStringOrNull(source))
    }

    @Test
    fun `the old keys are gone after the move`() {
        preferences.putBoolean(PreferencesKey.CastEnabled(FROM), true)
        preferences.putString(PreferencesKey.BookLanguageMode(FROM), "sheet")
        preferences.putString(PreferencesKey.PronunciationRules("book:$FROM"), "[]")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertFalse(preferences.getBoolean(PreferencesKey.CastEnabled(FROM)))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageMode(FROM)))
        assertNull(preferences.getStringOrNull(PreferencesKey.PronunciationRules("book:$FROM")))
    }

    @Test
    fun `a user scoped per book setting follows for local and Parrot Cloud copies`() {
        listOf("local", "parrot-cloud").forEach { server ->
            preferences.putString(scoped(PreferencesKey.ComicRightToLeft(server, FROM)), "true")
            preferences.putString(scoped(PreferencesKey.FurthestReadPosition(server, FROM)), "0.4")
            preferences.putString(scoped(PreferencesKey.ReadAloudSentencePlace(server, FROM)), "chapter|3")
            preferences.putString(scoped(PreferencesKey.RecentBookSearches(server, FROM)), "[]")
        }

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        listOf("local", "parrot-cloud").forEach { server ->
            assertEquals("true", preferences.getStringOrNull(scoped(PreferencesKey.ComicRightToLeft(server, INTO))))
            assertEquals("0.4", preferences.getStringOrNull(scoped(PreferencesKey.FurthestReadPosition(server, INTO))))
            assertEquals("chapter|3", preferences.getStringOrNull(scoped(PreferencesKey.ReadAloudSentencePlace(server, INTO))))
            assertEquals("[]", preferences.getStringOrNull(scoped(PreferencesKey.RecentBookSearches(server, INTO))))
            assertNull(preferences.getStringOrNull(scoped(PreferencesKey.ComicRightToLeft(server, FROM))))
        }
    }

    @Test
    fun `a merged book's language target goes to the surviving book`() {
        preferences.putString(PreferencesKey.BookLanguageTarget(FROM), "de")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("de", preferences.getStringOrNull(PreferencesKey.BookLanguageTarget(INTO)))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageTarget(FROM)))
    }

    @Test
    fun `a surviving book keeps its own language target`() {
        preferences.putString(PreferencesKey.BookLanguageTarget(FROM), "de")
        preferences.putString(PreferencesKey.BookLanguageTarget(INTO), "es")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("es", preferences.getStringOrNull(PreferencesKey.BookLanguageTarget(INTO)))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageTarget(FROM)))
    }

    @Test
    fun `a setting the surviving book already has is kept`() {
        preferences.putString(PreferencesKey.BookLanguageMode(FROM), "sheet")
        preferences.putString(PreferencesKey.BookLanguageMode(INTO), "bilingual")
        preferences.putString(scoped(PreferencesKey.ComicRightToLeft("local", FROM)), "true")
        preferences.putString(scoped(PreferencesKey.ComicRightToLeft("local", INTO)), "false")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("bilingual", preferences.getStringOrNull(PreferencesKey.BookLanguageMode(INTO)))
        assertEquals("false", preferences.getStringOrNull(scoped(PreferencesKey.ComicRightToLeft("local", INTO))))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageMode(FROM)))
    }

    @Test
    fun `lists of book ids are rewritten`() {
        preferences.putString(PreferencesKey.AudiobookQueue(PROFILE), """[{"serverId":"local","bookUuid":"$FROM"},{"serverId":"local","bookUuid":"other"}]""")
        preferences.putString(PreferencesKey.PreparedAudioDropboxOfferDismissed, "other,$FROM")
        preferences.putString(scoped(PreferencesKey.ReadAloudSentencePlaceBooks("local")), """["$FROM"]""")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals(
            """[{"serverId":"local","bookUuid":"$INTO"},{"serverId":"local","bookUuid":"other"}]""",
            preferences.getStringOrNull(PreferencesKey.AudiobookQueue(PROFILE)),
        )
        assertEquals("other,$INTO", preferences.getStringOrNull(PreferencesKey.PreparedAudioDropboxOfferDismissed))
        assertEquals("""["$INTO"]""", preferences.getStringOrNull(scoped(PreferencesKey.ReadAloudSentencePlaceBooks("local"))))
    }

    @Test
    fun `a book with no settings leaves the store untouched`() {
        preferences.putString(PreferencesKey.BookLanguageMode("other"), "sheet")

        BookPreferencesMover.move(preferences, FROM, INTO, PROFILE)

        assertEquals("sheet", preferences.getStringOrNull(PreferencesKey.BookLanguageMode("other")))
        assertNull(preferences.getStringOrNull(PreferencesKey.BookLanguageMode(INTO)))
    }

    private fun scoped(key: PreferencesKey) = PreferencesKey.UserScoped(PROFILE, key.name)

    private companion object {
        const val FROM = "11111111-1111-4111-8111-111111111111"
        const val INTO = "22222222-2222-4222-8222-222222222222"
        const val PROFILE = "profile-1"
    }
}
