package com.retro99.books.ui.model

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The old build's classes, verbatim, read through the real preferences JSON. */
private object OldBuild {
    @Serializable
    enum class BookListViewMode { LIST, GRID }

    @Serializable
    data class BookListSettings(
        val filterState: BookFilterState = BookFilterState(),
        val sortConfig: BookSortConfig = BookSortConfig(),
        val viewMode: BookListViewMode = BookListViewMode.LIST,
    )
}

class BookListSettingsDowngradeTest {
    private val key = PreferencesKey.BookListFilterSort
    private val chosen = BookFilterState(activeQuickFilters = setOf(BookQuickFilter.FAVORITES), shelfId = "s1", tag = "cosy")
    private val sort = BookSortConfig(BookSortOption.AUTHOR, SortDirection.DESCENDING)

    @Test
    fun `an old build reads SHELVES as list and keeps every other setting`() {
        val prefs = MemoryPreferences()
        prefs.putObject(key, BookListSettings(chosen, sort, BookListViewMode.SHELVES))
        assertEquals("SHELVES", prefs.stored().substringAfter("\"viewMode\":\"").substringBefore('"'))

        val old = prefs.getObject<OldBuild.BookListSettings>(key)!!
        assertEquals(OldBuild.BookListViewMode.LIST, old.viewMode)
        assertEquals(chosen, old.filterState)
        assertEquals(sort, old.sortConfig)
    }

    @Test
    fun `an old build reads AUTHORS as list and keeps every other setting`() {
        val prefs = MemoryPreferences()
        prefs.putObject(key, BookListSettings(chosen, sort, BookListViewMode.AUTHORS))

        val old = prefs.getObject<OldBuild.BookListSettings>(key)!!
        assertEquals(OldBuild.BookListViewMode.LIST, old.viewMode)
        assertEquals(chosen, old.filterState)
        assertEquals(sort, old.sortConfig)
    }

    @Test
    fun `an old build reads no view yet as list and keeps every other setting`() {
        val prefs = MemoryPreferences()
        prefs.putObject(key, BookListSettings(chosen, sort, viewMode = null))

        val old = prefs.getObject<OldBuild.BookListSettings>(key)!!
        assertEquals(OldBuild.BookListViewMode.LIST, old.viewMode)
        assertEquals(chosen, old.filterState)
        assertEquals(sort, old.sortConfig)
    }

    @Test
    fun `an old build reads a stored grid as grid`() {
        val prefs = MemoryPreferences()
        prefs.putObject(key, BookListSettings(chosen, sort, BookListViewMode.GRID))
        assertEquals(OldBuild.BookListViewMode.GRID, prefs.getObject<OldBuild.BookListSettings>(key)!!.viewMode)
    }

    @Test
    fun `a row the old build saved on grid stays grid`() {
        val prefs = MemoryPreferences()
        prefs.putObject(key, OldBuild.BookListSettings(chosen, sort, OldBuild.BookListViewMode.GRID))
        assertEquals(BookListSettings(chosen, sort, BookListViewMode.GRID), prefs.getObject<BookListSettings>(key))
    }

    // The old build never wrote LIST, its default: the key is absent from every list reader's row.
    @Test
    fun `a row the old build saved on list stays list`() {
        val prefs = MemoryPreferences()
        prefs.putObject(key, OldBuild.BookListSettings(chosen, sort, OldBuild.BookListViewMode.LIST))
        assertEquals(false, "viewMode" in prefs.stored())
        assertEquals(BookListViewMode.LIST, prefs.getObject<BookListSettings>(key)!!.viewMode)
    }

    @Test
    fun `no view yet survives a save and a read`() {
        val prefs = MemoryPreferences()
        prefs.putObject(key, BookListSettings(chosen, sort, viewMode = null))
        assertNull(prefs.getObject<BookListSettings>(key)!!.viewMode)
    }

    @Test
    fun `every picked view survives a save and a read`() {
        BookListViewMode.entries.forEach { mode ->
            val prefs = MemoryPreferences()
            prefs.putObject(key, BookListSettings(chosen, sort, mode))
            assertEquals(mode, prefs.getObject<BookListSettings>(key)!!.viewMode)
        }
    }

    private class MemoryPreferences : Preferences {
        private val strings = mutableMapOf<String, String>()
        fun stored() = strings.values.single()
        override fun getStringOrNull(key: PreferencesKey) = strings[key.name]
        override fun putString(key: PreferencesKey, value: String) { strings[key.name] = value }
        override fun observeStringOrNull(key: PreferencesKey): Flow<String?> = flowOf(strings[key.name])
        override fun getBoolean(key: PreferencesKey, defaultValue: Boolean) = defaultValue
        override fun putBoolean(key: PreferencesKey, value: Boolean) = Unit
        override fun observeBoolean(key: PreferencesKey, defaultValue: Boolean): Flow<Boolean> = flowOf(defaultValue)
        override fun getLong(key: PreferencesKey, defaultValue: Long) = defaultValue
        override fun putLong(key: PreferencesKey, value: Long) = Unit
        override fun remove(key: PreferencesKey) { strings.remove(key.name) }
    }
}
