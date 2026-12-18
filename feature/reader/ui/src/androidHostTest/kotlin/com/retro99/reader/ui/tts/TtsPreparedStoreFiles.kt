package com.retro99.reader.ui.tts

import java.io.File
import okio.Path.Companion.toOkioPath

// The prepared store is on okio since R13; these let the Android-only tests keep java.io.File.

internal fun TtsPreparedStore(
    root: File,
    now: () -> Long = System::currentTimeMillis,
    automaticBudgetBytes: Long = 256L * 1024 * 1024,
    totalBudgetBytes: Long = 1024L * 1024 * 1024,
    usableBytes: () -> Long = { root.usableSpace },
) = TtsPreparedStore(root.toOkioPath(), usableBytes, now, automaticBudgetBytes = automaticBudgetBytes, totalBudgetBytes = totalBudgetBytes)

internal fun TtsPreparedStore.add(id: PreparedChapterId, key: String, audio: File, durationMs: Long) =
    add(id, key, audio.toOkioPath(), durationMs)

internal fun TtsPreparedStore.addAutomatically(
    id: PreparedChapterId,
    key: String,
    audio: File,
    durationMs: Long,
    currentlyPlaying: PreparedChapterId?,
    checkpointHref: String,
) = addAutomatically(id, key, audio.toOkioPath(), durationMs, currentlyPlaying, checkpointHref)

internal fun TtsPreparedStore.chapterFolder(id: PreparedChapterId): File = chapterDirectory(id).toFile()
