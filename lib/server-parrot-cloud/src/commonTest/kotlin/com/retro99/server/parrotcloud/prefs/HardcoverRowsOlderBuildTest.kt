package com.retro99.server.parrotcloud.prefs

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * QA-BUG-0588: how an older app build meets the `HardcoverEnabled` and `book:<id>:HardcoverLink` rows.
 * Release 1.0.2 (and 1.0.1) already classify both as Synced with these exact names and the policy file's Hardcover rules
 * are unchanged since. The older builds' classifications are checked-in data ([Release102Classification]); how a build
 * with each of them reconciles the rows is in AppPreferenceSyncTest (`...OlderBuild...`).
 */
class HardcoverRowsOlderBuildTest {
    private val book = "cloud-book-1"
    private val link = """{"bookId":7,"editionId":9,"title":"","pages":474,"rating":4.5}"""

    @Test
    fun theRowsThisBuildWritesAreByteForByteTheOnesRelease102Wrote() {
        // Recorded from v1.0.2's encodeRow: name, the group separator, then V and the value.
        assertEquals("\"HardcoverEnabled\\u001dVtrue\"", AppPreferenceSyncPolicy.encodeRow("HardcoverEnabled", "true"))
        assertEquals("\"HardcoverEnabled\\u001dU\"", AppPreferenceSyncPolicy.encodeRow("HardcoverEnabled", null))
        assertEquals("\"book:$book:HardcoverLink\\u001dVx\"", AppPreferenceSyncPolicy.encodeRow("book:$book:HardcoverLink", "x"))
        assertEquals("pref_HardcoverEnabled", AppPreferenceSyncPolicy.rowKey("HardcoverEnabled"))
        val prefs = InMemoryPreferences()
        prefs.putBoolean(PreferencesKey.Named("HardcoverEnabled"), true)
        prefs.putString(PreferencesKey.HardcoverLink(book), link)
        val (out, tooLarge) = AppPreferenceSyncPolicy.collect(prefs, "p1", cloudBookIds = setOf(book))
        assertEquals(emptyList(), tooLarge.toList())
        assertEquals(mapOf("HardcoverEnabled" to "true", "book:$book:HardcoverLink" to link), out.filterKeys { "Hardcover" in it })
    }

    @Test
    fun theFixturesOfOlderBuildsDifferOnlyInTheHardcoverRows() {
        assertEquals(setOf("HardcoverEnabled", "HardcoverLink"), Release102Classification.treatment.keys - Release102Classification.beforeHardcover.keys)
        assertTrue(Release102Classification.treatment.keys.all { it in AppPreferenceSyncPolicy.treatment })
        assertTrue(AppPreferenceSyncPolicy.knows("HardcoverEnabled", Release102Classification.treatment))
        assertFalse(AppPreferenceSyncPolicy.knows("HardcoverEnabled", Release102Classification.beforeHardcover))
        assertFalse(AppPreferenceSyncPolicy.accepts("book:$book:HardcoverLink", link, Release102Classification.beforeHardcover))
    }
}
