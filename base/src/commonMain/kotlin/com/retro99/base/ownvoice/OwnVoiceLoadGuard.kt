package com.retro99.base.ownvoice

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import okio.FileSystem
import okio.Path

/**
 * A native model load that aborts the process cannot be caught, so it is noticed at the next start: [loading] leaves a
 * marker in [directory] for as long as a load runs, and a marker found by [start] means the last load never came back.
 * A kill is not proof that the model is at fault (the system also ends an app that holds 600 MB when memory runs out), so
 * one such start is forgiven and the load is tried again; the voice is off on this phone ([disabled]) only after two
 * in a row, with no load that came back in between. It stays off until the app is updated ([appVersion] changes: a newer
 * build may load it) or the person taps "Try again" ([tryAgain]).
 */
class OwnVoiceLoadGuard(private val fs: FileSystem, private val directory: Path, private val appVersion: String) {
    private val inProgress get() = directory / "load-in-progress"
    private val crashes get() = directory / "load-crashes"
    private val lock = SynchronizedObject()
    private var running = 0

    /** Once per process, before anything can load. */
    fun start() = synchronized(lock) {
        if (!fs.exists(inProgress)) return@synchronized
        val count = crashCount() + 1 // read before the file is opened for writing, which empties it
        fs.write(crashes) { writeUtf8("$appVersion:$count") }
        fs.delete(inProgress)
    }

    val disabled: Boolean get() = synchronized(lock) { crashCount() >= CRASHES_IN_A_ROW }

    /** "Try again" on the card: forgets the crashes, so the voice is tried again and forgiven once more. */
    fun tryAgain() = synchronized(lock) { fs.delete(crashes, mustExist = false) }

    /**
     * Runs a native load. A load that throws is an ordinary failure: only one that takes the process down leaves the
     * marker. The marker stays for as long as ANY load runs, so one load finishing never hides another's crash.
     * A load that comes back clears the crashes before it when it [provesTheModel] (loading the model does; loading the
     * native library does not: the model can still crash after it).
     */
    fun <T> loading(provesTheModel: Boolean = true, block: () -> T): T {
        synchronized(lock) {
            if (running++ == 0) {
                fs.createDirectories(directory)
                fs.write(inProgress) { writeUtf8(appVersion) }
            }
        }
        val result = try {
            block()
        } finally {
            synchronized(lock) { if (--running == 0) fs.delete(inProgress, mustExist = false) }
        }
        if (provesTheModel) synchronized(lock) { fs.delete(crashes, mustExist = false) }
        return result
    }

    /** The crashes of THIS app version in a row; those of an older one do not count. */
    private fun crashCount(): Int {
        if (!fs.exists(crashes)) return 0
        val text = runCatching { fs.read(crashes) { readUtf8() } }.getOrNull() ?: return 0
        return text.substringAfterLast(':', "0").toIntOrNull()?.takeIf { text.substringBeforeLast(':') == appVersion } ?: 0
    }

    private companion object {
        const val CRASHES_IN_A_ROW = 2
    }
}
