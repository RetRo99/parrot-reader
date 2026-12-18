package com.retro99.analytics.implementation

// Kotlin/Native fixes a throwable's stack trace when it is created; it cannot be copied over.
internal actual fun SanitizedDiagnosticException.keepStackFramesOf(original: Throwable) = Unit
