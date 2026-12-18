package com.retro99.analytics.implementation

import com.retro99.analytics.api.FileLogger
import com.retro99.preferences.api.Preferences
import com.retro99.preferences.api.PreferencesKey
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.crashlytics.crashlytics
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.invoke
import kotlinx.cinterop.staticCFunction
import platform.Foundation.NSException
import platform.Foundation.NSGetUncaughtExceptionHandler
import platform.Foundation.NSSetUncaughtExceptionHandler
import platform.Foundation.NSUncaughtExceptionHandler

private var crashFileLogger: FileLogger? = null
private var crashPreferences: Preferences? = null

@OptIn(ExperimentalNativeApi::class)
private var previousKotlinHook: ReportUnhandledExceptionHook? = null

@OptIn(ExperimentalForeignApi::class)
private var previousNSExceptionHandler: CPointer<NSUncaughtExceptionHandler>? = null

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
actual fun installCrashFileLogging(fileLogger: FileLogger, preferences: Preferences) {
    // Installing twice would chain each handler to itself.
    val alreadyInstalled = crashFileLogger != null
    crashFileLogger = fileLogger
    crashPreferences = preferences
    if (alreadyInstalled) return

    // An uncaught Kotlin exception aborts the process without becoming an NSException,
    // so the handler below never sees it.
    previousKotlinHook = setUnhandledExceptionHook { throwable ->
        // The console (simctl launch --console-pty, Xcode) names what ended the process: the crash report holds native frames only.
        // A debug build prints the whole stack, message included; a release build only the types and frames (a message can hold a book title, a path or a server address).
        runCatching { println(uncaughtExceptionConsoleText(throwable, debug = Platform.isDebugBinary)) }
        // A failure in here must not replace the exception that is ending the process.
        runCatching { logFatalToFile(throwable, "Fatal uncaught Kotlin exception with full stack trace") }
        // The abort below reaches Crashlytics with a native stack only; its logs carry the Kotlin one.
        runCatching { Firebase.crashlytics.log(throwable.diagnosticStackTrace()) }
        previousKotlinHook?.invoke(throwable)
        // With a hook set, the runtime no longer ends the process after an uncaught coroutine exception.
        terminateWithUnhandledException(throwable)
    }

    // Crashlytics installs its own handler first; replacing it would cost its reports the exception name.
    previousNSExceptionHandler = NSGetUncaughtExceptionHandler()
    NSSetUncaughtExceptionHandler(staticCFunction { exception: NSException? ->
        val name = exception?.name ?: "UnknownException"
        val reason = exception?.reason ?: "No reason provided"
        val stack = exception?.callStackSymbols?.joinToString("\n") ?: "No stack trace"
        runCatching {
            logFatalToFile(
                throwable = RuntimeException("$name: $reason"),
                message = "Fatal NSException: $name\nReason: $reason\nStack:\n$stack",
            )
        }
        val previous = previousNSExceptionHandler
        if (previous != null) previous(exception)
    })
}

/** What the console shows for an uncaught exception: the full stack in a debug build, types and frames only (no message) in a release one. */
@OptIn(ExperimentalNativeApi::class)
internal fun uncaughtExceptionConsoleText(throwable: Throwable, debug: Boolean): String =
    "Fatal uncaught Kotlin exception: " + if (debug) throwable.stackTraceToString() else throwable.diagnosticStackTrace()

private fun logFatalToFile(throwable: Throwable, message: String) {
    val logger = crashFileLogger ?: return
    val prefs = crashPreferences ?: return
    if (!prefs.getBoolean(PreferencesKey.FileLoggingEnabled, defaultValue = false)) return
    logger.logException(throwable = throwable, message = message)
}

/** Types and frames only: an exception message can hold a book title, a path or a server address. */
@OptIn(ExperimentalNativeApi::class)
private fun Throwable.diagnosticStackTrace(): String =
    generateSequence(this) { it.cause }
        .take(MAX_REPORTED_CAUSES)
        .joinToString(separator = "\nCaused by: ", prefix = "Uncaught Kotlin exception: ") { throwable ->
            (listOf(throwable.stableDiagnosticType()) + throwable.getStackTrace().take(MAX_REPORTED_FRAMES))
                .joinToString("\n")
        }

// Crashlytics keeps 64 kB of logs per session; stay well under it so earlier breadcrumbs survive.
private const val MAX_REPORTED_CAUSES = 3
private const val MAX_REPORTED_FRAMES = 30
