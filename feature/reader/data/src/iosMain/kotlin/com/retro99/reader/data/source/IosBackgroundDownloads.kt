package com.retro99.reader.data.source

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDownloadDelegateProtocol
import platform.Foundation.NSURLSessionDownloadTask
import platform.Foundation.NSURLSessionTask
import platform.darwin.NSObject
import kotlin.coroutines.resume

/**
 * Book downloads on a background URLSession, so they keep going after Parrot is left: iOS
 * finishes them in its own process and wakes the app to hand the file over. Every member is
 * used on the main queue only (the session's delegate queue).
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
object IosBackgroundDownloads {
    private const val SESSION_ID = "com.retro99.parrot.downloads"

    private class Pending(val onProgress: (Long, Long?) -> Unit, val onDone: (Boolean) -> Unit)

    private val pending = mutableMapOf<ULong, Pending>()
    private val moved = mutableSetOf<ULong>()
    private var eventsCompletion: (() -> Unit)? = null

    private val delegate = object : NSObject(), NSURLSessionDownloadDelegateProtocol {
        override fun URLSession(
            session: NSURLSession,
            downloadTask: NSURLSessionDownloadTask,
            didFinishDownloadingToURL: NSURL,
        ) {
            // The temp file is deleted when this returns, so it is moved here; the destination
            // travels in taskDescription, so a download finished after a relaunch lands too.
            val destination = downloadTask.taskDescription ?: return
            val status = (downloadTask.response as? NSHTTPURLResponse)?.statusCode ?: 0L
            if (status !in 200L..299L) return
            val files = NSFileManager.defaultManager
            files.removeItemAtPath(destination, error = null)
            if (files.moveItemAtURL(didFinishDownloadingToURL, NSURL.fileURLWithPath(destination), error = null)) {
                moved += downloadTask.taskIdentifier
            }
        }

        override fun URLSession(
            session: NSURLSession,
            downloadTask: NSURLSessionDownloadTask,
            didWriteData: Long,
            totalBytesWritten: Long,
            totalBytesExpectedToWrite: Long,
        ) {
            pending[downloadTask.taskIdentifier]
                ?.onProgress(totalBytesWritten, totalBytesExpectedToWrite.takeIf { it > 0 })
        }

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
            val ok = moved.remove(task.taskIdentifier) && didCompleteWithError == null
            pending.remove(task.taskIdentifier)?.onDone(ok)
        }

        override fun URLSessionDidFinishEventsForBackgroundURLSession(session: NSURLSession) {
            eventsCompletion?.invoke()
            eventsCompletion = null
        }
    }

    private val session: NSURLSession by lazy {
        val configuration = NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(SESSION_ID)
        configuration.sessionSendsLaunchEvents = true
        NSURLSession.sessionWithConfiguration(configuration, delegate, NSOperationQueue.mainQueue)
    }

    /**
     * From the app delegate's handleEventsForBackgroundURLSession. Returns false when [identifier]
     * is not this session's (the caller then calls its completion itself).
     */
    fun handleEvents(identifier: String, completion: () -> Unit): Boolean {
        if (identifier != SESSION_ID) return false
        eventsCompletion = completion
        session // reconnects the session after a relaunch, so its events arrive
        return true
    }

    /**
     * Downloads a headerless [url] to [destinationPath]. False when it did not get there (any HTTP error,
     * network failure or bad URL): the caller then downloads through its network client, which
     * refreshes tokens and reports the error properly.
     */
    internal suspend fun download(
        url: String,
        destinationPath: String,
        onProgress: suspend (bytesDownloaded: Long, totalBytes: Long?) -> Unit,
    ): Boolean = coroutineScope {
        val progress = MutableStateFlow<Pair<Long, Long?>?>(null)
        val reporter = launch { progress.filterNotNull().collect { (done, total) -> onProgress(done, total) } }
        try {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { continuation ->
                    val requestUrl = NSURL.URLWithString(url)
                    if (requestUrl == null) {
                        continuation.resume(false)
                        return@suspendCancellableCoroutine
                    }
                    val task = session.downloadTaskWithURL(requestUrl)
                    task.taskDescription = destinationPath
                    pending[task.taskIdentifier] = Pending(
                        onProgress = { done, total -> progress.value = done to total },
                        onDone = { ok -> if (continuation.isActive) continuation.resume(ok) },
                    )
                    continuation.invokeOnCancellation { task.cancel() }
                    task.resume()
                }
            }
        } finally {
            reporter.cancel()
        }
    }
}
