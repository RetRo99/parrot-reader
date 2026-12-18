package retro99.network.api

import io.ktor.util.AttributeKey
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** A provisional request whose caller presents the next connection decision. */
class SuppressBrowserReachabilityNotice : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SuppressBrowserReachabilityNotice>
}

val SuppressBrowserReachabilityNoticeAttribute = AttributeKey<Unit>("SuppressBrowserReachabilityNotice")
