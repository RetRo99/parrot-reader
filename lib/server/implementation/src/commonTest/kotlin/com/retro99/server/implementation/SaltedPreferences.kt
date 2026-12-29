package com.retro99.server.implementation

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.AddressSalt

/** The salt every test phone of one test account holds (fix 6: a row name is made with the account's salt). */
internal val TEST_SALT = ByteArray(16) { it.toByte() }

/** The profile ids the server tests use; each is signed in as "cloud-user", the account that owns [TEST_SALT]. */
private val TEST_PROFILES = listOf("a", "profile-a")

internal fun saltedPreferences() = InMemoryPreferences().also { prefs ->
    AddressSalt.store(prefs, "cloud-user", TEST_SALT)
    TEST_PROFILES.forEach { prefs.putString(PreferencesKey.CloudSessionAccount(it), "cloud-user") }
}
