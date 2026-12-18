package com.retro99.preferences.testing

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.SettingsWriteException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Map-backed [Preferences] for tests. Observers get the current value, then every change to it. */
class InMemoryPreferences : Preferences {
    private val values = MutableStateFlow<Map<String, Any>>(emptyMap())

    /** While true every put throws, as a full or broken store would. */
    var failWrites = false

    /** While set, puts to keys whose name contains it throw: a store that refuses one file. */
    var failWritesTo: String? = null

    override fun getStringOrNull(key: PreferencesKey): String? = values.value[key.name] as? String
    override fun putString(key: PreferencesKey, value: String) = put(key, value)

    /** The names of the keys written with [putStringDurably], in order. */
    val durablePuts = mutableListOf<String>()
    override fun putStringDurably(key: PreferencesKey, value: String) {
        durablePuts += key.name
        put(key, value)
    }
    override fun observeStringOrNull(key: PreferencesKey): Flow<String?> =
        values.map { it[key.name] as? String }.distinctUntilChanged()

    override fun getBoolean(key: PreferencesKey, defaultValue: Boolean): Boolean =
        values.value[key.name] as? Boolean ?: defaultValue
    override fun putBoolean(key: PreferencesKey, value: Boolean) = put(key, value)
    override fun observeBoolean(key: PreferencesKey, defaultValue: Boolean): Flow<Boolean> =
        values.map { it[key.name] as? Boolean ?: defaultValue }.distinctUntilChanged()

    override fun getLong(key: PreferencesKey, defaultValue: Long): Long = values.value[key.name] as? Long ?: defaultValue
    override fun putLong(key: PreferencesKey, value: Long) = put(key, value)

    override fun remove(key: PreferencesKey) {
        values.update { it - key.name }
        changed.tryEmit(key.name)
    }

    private val changed = MutableSharedFlow<String>(extraBufferCapacity = 256)
    override val changes: Flow<String> get() = changed
    override fun keyNames(): Set<String> = values.value.keys

    private fun put(key: PreferencesKey, value: Any) {
        if (failWrites || failWritesTo?.let { it in key.name } == true) throw SettingsWriteException("write failed")
        values.update { it + (key.name to value) }
        changed.tryEmit(key.name)
    }
}
