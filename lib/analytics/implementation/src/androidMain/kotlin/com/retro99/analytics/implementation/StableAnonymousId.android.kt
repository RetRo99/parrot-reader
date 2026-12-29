package com.retro99.analytics.implementation

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.util.Log
import java.security.MessageDigest
import java.util.UUID

/**
 * Keeps one phone one PostHog user across reinstall and Clear data (QA-BUG-3340). posthog-android keeps its anonymous ID in
 * app data, so every wipe made a new person. Android 8+ gives ANDROID_ID per device, signing key and user, and it survives a
 * wipe; the SDK's own preference is seeded with a UUID derived from it, so the raw ANDROID_ID never leaves the phone.
 */
internal const val ANDROID_ID_BROKEN = "9774d56d682e549c" // the old shared value, the same on many phones

// Pinned by StableAnonymousIdTest: posthog-android 3.66.0 PostHogSharedPreferences.kt (getSharedPreferences("posthog-android-" + apiKey)),
// core 6.38.0 PostHogPreferences.ANONYMOUS_ID. A PostHog upgrade that moves them must fail that test.
internal fun posthogPreferencesName(projectToken: String) = "posthog-android-$projectToken"
internal const val POSTHOG_ANONYMOUS_ID_KEY = "anonymousId"

internal val PARROT_NAMESPACE: UUID = UUID.fromString("6f1d3c52-8a4e-5b0f-9c27-4d1e7a3b5c90")

/** Name-based UUID (version 5, SHA-1) of [PARROT_NAMESPACE] and [androidId]; null for a missing, blank or known-broken ID. */
internal fun anonymousIdFor(androidId: String?, namespace: UUID = PARROT_NAMESPACE): String? {
    val id = androidId?.trim()
    if (id.isNullOrEmpty() || id.equals(ANDROID_ID_BROKEN, ignoreCase = true)) return null
    val ns = namespace
    val namespaceBytes = ByteArray(16) { i ->
        ((if (i < 8) ns.mostSignificantBits else ns.leastSignificantBits) ushr (8 * (7 - i % 8))).toByte()
    }
    val hash = MessageDigest.getInstance("SHA-1").run {
        update(namespaceBytes)
        digest(id.toByteArray(Charsets.UTF_8))
    }
    hash[6] = ((hash[6].toInt() and 0x0f) or 0x50).toByte()
    hash[8] = ((hash[8].toInt() and 0x3f) or 0x80).toByte()
    fun long(from: Int) = (0 until 8).fold(0L) { acc, i -> (acc shl 8) or (hash[from + i].toLong() and 0xff) }
    return UUID(long(0), long(8)).toString()
}

/**
 * Writes [anonymousId] under PostHog's key only if none is there, so a current install keeps its ID; [overwrite] is for right
 * after PostHog.reset(), which has already made a random one nothing has used. Returns true if it wrote.
 */
internal fun seedAnonymousId(prefs: SharedPreferences, anonymousId: String?, overwrite: Boolean = false): Boolean {
    if (anonymousId == null || (!overwrite && !prefs.getString(POSTHOG_ANONYMOUS_ID_KEY, null).isNullOrBlank())) return false
    prefs.edit().putString(POSTHOG_ANONYMOUS_ID_KEY, anonymousId).apply()
    return true
}

/** Before PostHog's setup, and again after its reset (which removes the ID); any failure leaves the SDK's random ID. */
internal fun seedStableAnonymousId(context: Context, projectToken: String, overwrite: Boolean) {
    try {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        val prefs = context.getSharedPreferences(posthogPreferencesName(projectToken), Context.MODE_PRIVATE)
        Log.d("PostHog", "stable anonymous id seeded=${seedAnonymousId(prefs, anonymousIdFor(androidId), overwrite)} id=${prefs.getString(POSTHOG_ANONYMOUS_ID_KEY, null)}")
    } catch (e: Throwable) {
        Log.w("PostHog", "stable anonymous id not seeded: $e")
    }
}
