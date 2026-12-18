package com.retro99.analytics.implementation

internal actual fun SanitizedDiagnosticException.keepStackFramesOf(original: Throwable) {
    stackTrace = original.stackTrace
}
