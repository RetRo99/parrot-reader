package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.PreparedAudioStorage
import org.koin.core.annotation.Single

/** The prepared chapters the web downloaded from Parrot Cloud to read aloud (it prepares none itself). */
@Single(binds = [PreparedAudioStorage::class])
class WebPreparedAudioStorage(private val audio: WebPreparedChapterAudio) : PreparedAudioStorage {

    override suspend fun totalBytes(): Long = audio.totalBytes()

    override suspend fun deleteAll() = audio.deleteAll()
}
