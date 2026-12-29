package com.retro99.server.api

import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey

/**
 * The secret that keys an address fingerprint ([SourceDefinition.fingerprintOf]): one random value per Parrot Cloud account, made by the
 * server and the same on every phone of the account. This phone keeps a copy with the account it belongs to; a [PreferencesKey.Named] key
 * is local, so the copy is never itself synced. Without it no definition row is named (so none is pushed).
 */
object AddressSalt {
    private val KEY = PreferencesKey.Named("AddressSalt")
    private const val MIN_BYTES = 16

    fun store(preferences: Preferences, account: String, salt: ByteArray) {
        require(salt.size >= MIN_BYTES) { "an address salt is at least $MIN_BYTES bytes" }
        preferences.putString(KEY, "$account:${salt.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }}")
    }

    /** The salt kept, or null; with [account], only when it is that account's. */
    fun read(preferences: Preferences, account: String? = null): ByteArray? {
        val kept = preferences.getStringOrNull(KEY) ?: return null
        val owner = kept.substringBeforeLast(':', "")
        val hex = kept.substringAfterLast(':')
        if (owner.isEmpty() || hex.length < MIN_BYTES * 2 || hex.length % 2 != 0 || (account != null && account != owner)) return null
        return runCatching { ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }.getOrNull()
    }

    /** The salt of the account signed in for [profile] (see [PreferencesKey.CloudSessionAccount]), or null: signed out, or the kept one is another account's. */
    fun readSignedIn(preferences: Preferences, profile: String): ByteArray? = preferences.getStringOrNull(PreferencesKey.CloudSessionAccount(profile))?.let { read(preferences, it) }
}
