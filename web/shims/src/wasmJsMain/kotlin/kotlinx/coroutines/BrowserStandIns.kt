package kotlinx.coroutines

import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

// shortcut: kotlinx.coroutines has no Dispatchers.IO for the browser (one thread), so shared code's
// `import kotlinx.coroutines.IO` resolves here. Delete if the library adds its own.
val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.Default

// shortcut: a browser cannot block. This only finishes work that never really waits; the four shared
// callers need a real change (make them suspend) before the web app can rely on them.
fun <T> runBlocking(
    context: CoroutineContext = EmptyCoroutineContext,
    block: suspend CoroutineScope.() -> T,
): T {
    var result: Result<T>? = null
    block.startCoroutine(CoroutineScope(context), Continuation(context) { result = it })
    return (result ?: error("runBlocking cannot wait in the browser")).getOrThrow()
}
