@file:OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
package com.retro99.reader.ui

import java.io.File
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * QA-BUG-1080 diagnostic: some test in this module leaks a coroutine that later dispatches to the unset Dispatchers.Main
 * and fails an unrelated test. When that happens again, the leaking function is in the stack of the exception this
 * handler writes to build/leak-probe.log (a frame like `SomeClass$fn$1.invokeSuspend` just below `withContext`). It only logs.
 */
class MainLeakLogHandler : AbstractCoroutineContextElement(CoroutineExceptionHandler), CoroutineExceptionHandler {
    override fun handleException(context: CoroutineContext, exception: Throwable) {
        var e: Throwable? = exception
        var hit = false
        while (e != null) { if (e.message?.contains("Dispatchers.Main was accessed") == true) hit = true; e = e.cause }
        if (!hit) return
        val text = java.io.StringWriter().also { exception.printStackTrace(java.io.PrintWriter(it)) }.toString()
        runCatching { File("build/leak-probe.log").appendText("[${Thread.currentThread().name}] ctx=$context\n$text\n=====\n") }
    }
}
