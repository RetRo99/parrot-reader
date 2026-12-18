package com.retro99.analytics.implementation

import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.InstallAttribution
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** What the store's referrer service said. [Found] holds the text to parse, whatever its kind. */
sealed interface ReferrerResult {
    /** The referrer string, or null when there is none. */
    data class Found(val referrer: String?) : ReferrerResult

    /** The service was busy or disconnected: ask again next launch. */
    data object Unavailable : ReferrerResult

    /** This store has no referrer (a sideload, a phone without Play): never ask again. */
    data object NotSupported : ReferrerResult
}

/** The platform's referrer service; calls [onResult] once, possibly later and on another thread. */
fun interface InstallReferrerSource {
    fun read(onResult: (ReferrerResult) -> Unit)
}

/**
 * The reader for the store this install came from, by [com.retro99.analytics.api.InstallAttribution.installerWord];
 * a store with no reader (a sideload, an unknown store) has no referrer. One more store is one more entry in [readers].
 */
fun pickReferrerSource(installerWord: String, readers: Map<String, InstallReferrerSource>): InstallReferrerSource =
    readers[installerWord] ?: InstallReferrerSource { it(ReferrerResult.NotSupported) }

/**
 * Sends [InstallAttribution] once per install. The "done" flag is set only after [analytics] took it while usage
 * sharing was on: with sharing off, or not yet applied, the answer is kept in memory and sent when [whenSharing] fires
 * (sharing turning on); if the app closes first, the next launch asks the store again. A store answer of "busy"
 * sets nothing, so a later answer, in this launch or the next, still counts.
 */
class InstallAttributionReporter(
    private val preferences: Preferences,
    private val analytics: Analytics,
    private val source: InstallReferrerSource,
    /** Registers a listener called every time usage sharing is applied as on (and now, if it already is). */
    private val whenSharing: (() -> Unit) -> Unit,
    /** Turns what the source found (the referrer string, Apple's JSON, or null) into the attribution to send. */
    private val attribute: (String?) -> InstallAttribution,
) {
    private val lock = SynchronizedObject()
    private var pending: InstallAttribution? = null

    fun reportOnce() {
        if (preferences.getBoolean(PreferencesKey.InstallAttributionDone)) return
        source.read { result ->
            val referrer = when (result) {
                is ReferrerResult.Found -> result.referrer
                ReferrerResult.NotSupported -> null
                ReferrerResult.Unavailable -> return@read
            }
            synchronized(lock) { if (pending == null) pending = attribute(referrer) }
            flush()
        }
        whenSharing { flush() }
    }

    private fun flush() = synchronized(lock) {
        val attribution = pending ?: return@synchronized
        if (preferences.getBoolean(PreferencesKey.InstallAttributionDone)) {
            pending = null
        } else if (analytics.setInstallAttribution(attribution)) {
            preferences.putBoolean(PreferencesKey.InstallAttributionDone, true)
            pending = null
        }
    }
}
