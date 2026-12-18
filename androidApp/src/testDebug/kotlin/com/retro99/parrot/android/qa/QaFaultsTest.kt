package com.retro99.parrot.android.qa

import android.database.sqlite.SQLiteDiskIOException
import com.retro99.parrot.android.QA_FIXTURE_CLASSES
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

class QaFaultsTest {
    private val file = File.createTempFile("qa-faults", null).apply { delete() }
    private val faults = QaFaults(file) {}
    private val store = MapPreferences()
    private val preferences = FaultingPreferences(store, faults)

    @Test
    fun `nothing fails while the file is missing`() {
        preferences.putString(PreferencesKey.SkippedLogin, "x")
        faults.checkStatement("db.write", "UPDATE position SET locator = ?")
        assertEquals("x", store.values["SkippedLogin"])
    }

    @Test
    fun `an armed preference write fails before it reaches storage and others still pass`() {
        file.writeText("# comment\nprefs.write RegisteredServers\nbogus.point x\nprefs.write\n")

        assertFailsWith<SecurityException> {
            preferences.putString(PreferencesKey.UserScoped("p1", "RegisteredServers"), "[]")
        }
        assertNull(store.values["user_p1_RegisteredServers"])
        preferences.putBoolean(PreferencesKey.SkippedLogin, true)
        assertEquals(true, store.values["SkippedLogin"])
        assertEquals(listOf(QaFault("prefs.write", "RegisteredServers")), parseQaFaults(file.readText()))
    }

    @Test
    fun `an armed preference read fails gets and observers, and disarming restores them`() = runBlocking {
        file.writeText("prefs.read SkippedLogin\n")
        assertFailsWith<SecurityException> { preferences.getBoolean(PreferencesKey.SkippedLogin) }
        assertFailsWith<SecurityException> { preferences.observeBoolean(PreferencesKey.SkippedLogin).first() }

        file.delete()
        assertEquals(false, preferences.observeBoolean(PreferencesKey.SkippedLogin).first())
    }

    @Test
    fun `an armed table fails only statements that name it as a whole word`() {
        file.writeText("db.write position\ndb.read reading_session\n")

        assertFailsWith<SQLiteDiskIOException> { faults.checkStatement("db.write", "UPDATE position SET locator = ?") }
        assertFailsWith<SQLiteDiskIOException> { faults.checkStatement("db.read", "SELECT * FROM reading_session") }
        faults.checkStatement("db.write", "INSERT INTO remote_position VALUES (?)")
        faults.checkStatement("db.read", "SELECT * FROM position")
    }

    @Test
    fun `debug builds bind the reader's highlight test hook`() {
        val koin = org.koin.dsl.koinApplication { modules(qaFaultModules(android.content.ContextWrapper(null))) }.koin
        assertEquals(ReaderHighlightTestHook, koin.getOrNull<com.retro99.reader.ui.reader.ReaderPageTestHook>())
    }

    @Test
    fun `the release check looks for these names`() {
        assertEquals(QA_FIXTURE_CLASSES.sorted(), listOf(QaFaults::class, FaultingPreferences::class, FaultingSqlDriver::class, ReaderHighlightTestHook::class).map { it.java.name }.sorted())
    }

    private class MapPreferences : Preferences {
        val values = mutableMapOf<String, Any>()
        override fun getStringOrNull(key: PreferencesKey) = values[key.name] as String?
        override fun putString(key: PreferencesKey, value: String) { values[key.name] = value }
        override fun observeStringOrNull(key: PreferencesKey): Flow<String?> = flowOf(getStringOrNull(key))
        override fun getBoolean(key: PreferencesKey, defaultValue: Boolean) = values[key.name] as Boolean? ?: defaultValue
        override fun putBoolean(key: PreferencesKey, value: Boolean) { values[key.name] = value }
        override fun observeBoolean(key: PreferencesKey, defaultValue: Boolean) = flowOf(getBoolean(key, defaultValue))
        override fun getLong(key: PreferencesKey, defaultValue: Long) = values[key.name] as Long? ?: defaultValue
        override fun putLong(key: PreferencesKey, value: Long) { values[key.name] = value }
        override fun remove(key: PreferencesKey) { values.remove(key.name) }
    }
}
