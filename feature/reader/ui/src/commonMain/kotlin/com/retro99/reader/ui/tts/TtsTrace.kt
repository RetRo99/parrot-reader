package com.retro99.reader.ui.tts

import co.touchlab.kermit.Logger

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
