package com.retro99.books.data

import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.annotation.Single

@Single(binds = [AudioTrackDurationMeasurer::class])
internal class AndroidAudioTrackDurationMeasurer : AudioTrackDurationMeasurer {
    override suspend fun measureMs(path: String): Long? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }
}
