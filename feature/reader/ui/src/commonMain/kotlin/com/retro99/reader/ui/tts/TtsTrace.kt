package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger

internal fun String?.traceEngineName(): String =
    if (isOwnVoice()) "OWN_VOICE" else neuralVoicePackage()?.name ?: "SYSTEM"

/**
 * Debug-only read-aloud trace, logcat tag [TAG]: one line per event,
 * `<elapsedRealtimeMs> <event> key=value ...`, for measuring highlight lag, gaps and preparing
 * on a device. Off unless a debug build turns it on at start ([TtsTraceInitializer]); a release
 * build never logs. Logging only: nothing here changes playback.
 */
object TtsTrace {
    const val TAG = "ParrotTtsTrace"

    var enabled = false
    var clock: () -> Long = { 0L }

    /** Debug measurements (slow-voice-rate, QA-BUG-3034); set by [TtsTraceInitializer], all 0 or false elsewhere. */
    var threadCpuMs: () -> Long = { 0L }
    var processCpuMs: () -> Long = { 0L }
    var thermalStatus: () -> Int = { -1 }

    /** Screen state, cpuset, cgroup of the calling thread and CPU max clock (slow-voice-rate part 2). */
    var environment: () -> String = { "" }

    /** Debug-only switch, set by `run-as <pkg> touch files/debug-no-live-save`: offers of heard live audio are dropped. */
    var liveSaveOff: () -> Boolean = { false }

    /** Wall time the live-audio encoder has been busy, so a synthesis can say how much of it overlapped. */
    object Encode {
        private val lock = kotlinx.atomicfu.locks.SynchronizedObject()
        private var active = 0
        private var busyMs = 0L
        private var busySince = 0L

        fun begin() = kotlinx.atomicfu.locks.synchronized(lock) {
            if (active++ == 0) busySince = clock()
        }

        fun end() = kotlinx.atomicfu.locks.synchronized(lock) {
            if (--active == 0) busyMs += clock() - busySince
        }

        /** Cumulative busy wall time up to now, and whether the encoder is busy right now. */
        fun busy(): Pair<Long, Boolean> = kotlinx.atomicfu.locks.synchronized(lock) {
            (busyMs + if (active > 0) clock() - busySince else 0L) to (active > 0)
        }
    }

    fun log(event: String, vararg fields: Pair<String, Any?>) {
        if (!enabled) return
        runCatching { Logger.i(tag = TAG) { line(clock(), event, *fields) } }
    }

    /** Values lose spaces so a line always splits back into its fields. */
    fun line(atMs: Long, event: String, vararg fields: Pair<String, Any?>): String =
        buildString {
            append(atMs).append(' ').append(event)
            fields.forEach { (key, value) -> append(' ').append(key).append('=').append(value.toString().replace(' ', '_')) }
        }

    /** The reverse of [line]: time, event and fields, or null for a line that is not one. */
    fun parse(line: String): Triple<Long, String, Map<String, String>>? {
        val parts = line.trim().split(' ')
        val atMs = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val event = parts.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return null
        val fields = parts.drop(2).associate { part -> part.substringBefore('=') to part.substringAfter('=', "") }
        return Triple(atMs, event, fields)
    }
}
