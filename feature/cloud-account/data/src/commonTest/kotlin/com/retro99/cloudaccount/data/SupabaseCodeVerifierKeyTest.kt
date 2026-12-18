package com.retro99.cloudaccount.data

import com.russhwolf.settings.Settings
import io.github.jan.supabase.auth.SettingsCodeVerifierCache
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Guard for the web app's Google sign-in return (docs/web-before-release.txt item 10): the page
 * finds the PKCE verifier the Supabase library stored before the tab left, by a localStorage key
 * ending "supabase_code_verifier" (web/app/src/wasmJsMain/resources/cloud-config.js). Written
 * against supabase-kt auth-kt 3.8.0. If an update stores it under another key, this fails: change
 * cloud-config.js (and web/tools/release-check.mjs) to the new key, then this test.
 */
class SupabaseCodeVerifierKeyTest {

    @Test
    fun theLibrarysCacheStoresTheVerifierUnderAKeyEndingSupabaseCodeVerifier() = runTest {
        val settings = MemorySettings()
        // The library's own cache with its own default key, as Auth makes it (it adds a prefix).
        val cache = SettingsCodeVerifierCache(settings)

        cache.saveCodeVerifier("verifier")

        assertEquals(1, settings.keys.size, "keys stored: ${settings.keys}")
        val key = settings.keys.single()
        assertEquals(true, key.endsWith("supabase_code_verifier"), "the verifier is stored under \"$key\"")
        assertEquals("verifier", settings.getStringOrNull(key))
        assertEquals("verifier", cache.loadCodeVerifier())
    }
}

// An in-memory store (the library's MapSettings lives in a test artifact this module lacks).
private class MemorySettings : Settings {
    private val values = mutableMapOf<String, Any>()
    override val keys: Set<String> get() = values.keys
    override val size: Int get() = values.size
    override fun clear() = values.clear()
    override fun remove(key: String) { values.remove(key) }
    override fun hasKey(key: String) = key in values
    override fun putInt(key: String, value: Int) { values[key] = value }
    override fun getInt(key: String, defaultValue: Int) = getIntOrNull(key) ?: defaultValue
    override fun getIntOrNull(key: String) = values[key] as? Int
    override fun putLong(key: String, value: Long) { values[key] = value }
    override fun getLong(key: String, defaultValue: Long) = getLongOrNull(key) ?: defaultValue
    override fun getLongOrNull(key: String) = values[key] as? Long
    override fun putString(key: String, value: String) { values[key] = value }
    override fun getString(key: String, defaultValue: String) = getStringOrNull(key) ?: defaultValue
    override fun getStringOrNull(key: String) = values[key] as? String
    override fun putFloat(key: String, value: Float) { values[key] = value }
    override fun getFloat(key: String, defaultValue: Float) = getFloatOrNull(key) ?: defaultValue
    override fun getFloatOrNull(key: String) = values[key] as? Float
    override fun putDouble(key: String, value: Double) { values[key] = value }
    override fun getDouble(key: String, defaultValue: Double) = getDoubleOrNull(key) ?: defaultValue
    override fun getDoubleOrNull(key: String) = values[key] as? Double
    override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    override fun getBoolean(key: String, defaultValue: Boolean) = getBooleanOrNull(key) ?: defaultValue
    override fun getBooleanOrNull(key: String) = values[key] as? Boolean
}
