@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.tts

import org.koin.core.annotation.Single

private fun jsAcceptedVersion(): Int = js("(() => { try { return Number(localStorage.getItem('parrot.supertonicTermsVersion')) || 0; } catch (_) { return 0; } })()")
private fun jsAccept(version: Int) { js("(() => { try { localStorage.setItem('parrot.supertonicTermsVersion', String(version)); } catch (_) { } })()") }

/** Per browser, as phones keep it per device. Blocked storage: this page's memory only. */
@Single(binds = [SupertonicTermsStore::class])
class WebSupertonicTermsStore : SupertonicTermsStore {
    private var acceptedHere = false
    override fun hasAcceptedCurrentTerms(): Boolean = acceptedHere || jsAcceptedVersion() >= CURRENT_SUPERTONIC_TERMS_VERSION
    override fun acceptCurrentTerms() {
        acceptedHere = true
        jsAccept(CURRENT_SUPERTONIC_TERMS_VERSION)
    }
}
