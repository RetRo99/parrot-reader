package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.FileSystem
import okio.Path
import okio.buffer
import okio.use

/** Streams a chapter's PCM in reading order for the final file encoder. */
internal suspend fun writeChapterExportWav(
    output: Path,
    sentences: List<String>,
    onProgress: (completed: Int, total: Int) -> Unit,
    withSentenceWav: suspend (String, (Path) -> Unit) -> Unit,
) {
    val spoken = sentences.filter(::hasSomethingToSay)
    check(spoken.isNotEmpty()) { "Chapter has no speakable text" }
    var sampleRate = 0
    var dataBytes = 0L
    systemFileSystem.openReadWrite(output, mustExist = true).use { chapter ->
        chapter.sink(44L).buffer().use { pcm ->
            onProgress(0, spoken.size)
            spoken.forEachIndexed { index, sentence ->
                currentCoroutineContext().ensureActive()
                withSentenceWav(sentence) { wav ->
                    val part = checkNotNull(PreparedPcmWav.read(wav)) { "Voice produced invalid PCM" }
                    if (sampleRate == 0) sampleRate = part.sampleRate
                    check(part.sampleRate == sampleRate) { "Voice changed sample rate" }
                    dataBytes += part.dataBytes
                    check(dataBytes <= 0xffff_ffffL - 36) { "Chapter exceeds the WAV size limit" }
                    systemFileSystem.openReadOnly(wav).use { file ->
                        file.source(part.dataOffset).use { source -> pcm.write(source, part.dataBytes) }
                    }
                }
                onProgress(index + 1, spoken.size)
            }
        }
        val header = pcm16WavHeader(sampleRate, dataBytes).readByteArray()
        chapter.write(0L, header, 0, header.size)
    }
}
