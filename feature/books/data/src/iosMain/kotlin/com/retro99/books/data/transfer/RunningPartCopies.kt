package com.retro99.books.data.transfer

import platform.Foundation.NSLock
import platform.Foundation.NSURL

/**
 * `.part` copies of moves running now, which the start-up sweep must not delete (QA-BUG-0323; Android: `runningParts`).
 * Paths are compared standardized. The sweep's check and its claim (a rename) run under the lock a move registers under, so a move can
 * not register between them.
 */
internal object RunningPartCopies {
    private val lock = NSLock()
    private val paths = mutableSetOf<String>()

    private fun key(path: String): String = NSURL.fileURLWithPath(path).URLByStandardizingPath?.path ?: path

    fun add(path: String) { lock.lock(); paths.add(key(path)); lock.unlock() }

    fun remove(path: String) { lock.lock(); paths.remove(key(path)); lock.unlock() }

    fun contains(path: String): Boolean { lock.lock(); val running = key(path) in paths; lock.unlock(); return running }

    /**
     * Runs [claim] (quick: a rename) for [path] unless a move has it registered; the check and [claim] are one step against [add],
     * so a move can not register between them. The slow delete of what [claim] took runs after this returns, outside the lock
     * (QA-BUG-0338).
     */
    fun <T : Any> claimUnlessRunning(path: String, claim: () -> T?): T? {
        lock.lock()
        try {
            return if (key(path) in paths) null else claim()
        } finally {
            lock.unlock()
        }
    }
}
