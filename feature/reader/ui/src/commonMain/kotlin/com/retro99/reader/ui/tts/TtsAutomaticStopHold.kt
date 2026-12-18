package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import okio.FileSystem
import okio.Path

/** The phone's charging state at one check. */
internal data class TtsChargeMark(
    /** Time since boot; a smaller one later means the phone restarted. */
    val sinceBootMs: Long,
    val plugged: Boolean,
)

/**
 * RA-26: Stop or Clear on the preparing queue holds automatic preparation for the rest of
 * this charge. It ends when any check sees the phone unplugged (Android also tells [release]
 * directly on unplug or the next plug-in while the app process lives), on a restart, when the user starts preparing by
 * hand, when the setting is turned off and on again, or after [HOLD_CAP_MS].
 * The battery level is not used: a full phone on the charger drifts to 95-98% and back.
 *
 * shortcut: an unplug while the process is dead, with Parrot not run before the next
 * plug-in, keeps the hold until the cap; upgrade to a manifest ACTION_POWER_DISCONNECTED
 * receiver or a charging-session id if a held night is seen to skip the next one.
 */
internal class TtsAutomaticStopHold(
    /** Null keeps the hold in memory only. */
    private val file: Path?,
    private val chargeMark: () -> TtsChargeMark?,
    private val nowMs: () -> Long,
    private val fileSystem: FileSystem = systemFileSystem,
) {
    private class Record(val atMs: Long, val mark: TtsChargeMark?)

    private val lock = SynchronizedObject()
    private var loaded = false
    private var record: Record? = null

    fun stop(): Unit = synchronized(lock) {
        val held = Record(nowMs(), chargeMark())
        loaded = true
        record = held
        file?.let { path ->
            runCatching {
                val line = listOf(held.atMs, held.mark?.sinceBootMs ?: -1).joinToString(" ")
                val staging = path.parent!! / "${path.name}.part"
                fileSystem.write(staging) { writeUtf8(line) }
                fileSystem.atomicMove(staging, path)
            }
        }
    }

    fun release(): Unit = synchronized(lock) {
        loaded = true
        record = null
        file?.let { path -> runCatching { fileSystem.delete(path) } }
    }

    /** True while automatic preparation must add and start nothing. */
    fun holds(): Boolean = synchronized(lock) {
        val held = load() ?: return false
        val now = chargeMark()
        val ended = nowMs() - held.atMs >= HOLD_CAP_MS ||
            nowMs() < held.atMs ||
            (now != null && (!now.plugged || (held.mark != null && now.sinceBootMs < held.mark.sinceBootMs)))
        if (ended) {
            release()
            false
        } else {
            true
        }
    }

    private fun load(): Record? {
        if (!loaded) {
            loaded = true
            record = file?.let { path ->
                runCatching {
                    fileSystem.read(path) { readUtf8() }.trim().split(" ").map(String::toLong)
                }.getOrNull()?.takeIf { parts -> parts.size >= 2 }?.let { (at, boot) ->
                    Record(at, if (boot < 0) null else TtsChargeMark(boot, plugged = true))
                }
            }
        }
        return record
    }

    companion object {
        /** 12 hours: a Stop at night never reaches into the next night's charge. */
        const val HOLD_CAP_MS = 12 * 60 * 60 * 1_000L
    }
}
