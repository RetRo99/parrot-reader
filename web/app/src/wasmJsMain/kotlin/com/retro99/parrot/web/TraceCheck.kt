package com.retro99.parrot.web

// Debug aid, not in a release (docs/web-before-release.txt item 20): parrotTraceCheck() in the
// console throws a Kotlin exception and prints its stack, to see whether the build's traces name
// Kotlin functions or only wasm-function[N].
private fun jsIsRelease(): Boolean = js("globalThis.parrotRelease === true")
private fun jsInstallTraceCheck(check: () -> Unit) { js("globalThis.parrotTraceCheck = check") }

internal fun installTraceCheck() {
    if (!jsIsRelease()) jsInstallTraceCheck(::throwForTraceCheck)
}

private fun throwForTraceCheck() {
    try {
        error("Parrot trace check")
    } catch (e: IllegalStateException) {
        e.printStackTrace()
    }
}
