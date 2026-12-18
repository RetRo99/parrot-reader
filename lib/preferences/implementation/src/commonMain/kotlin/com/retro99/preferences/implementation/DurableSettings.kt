package com.retro99.preferences.implementation

/** Settings that can write a string and return only once it is on storage (Android: SharedPreferences commit). */
interface DurableSettings {
    fun putStringDurably(key: String, value: String)
}
