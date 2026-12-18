package com.retro99.reader.ui.playback.auto

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.Variant
import com.retro99.onboarding.domain.VoiceId
import org.jetbrains.compose.resources.getString
import resources.translations.Res
import resources.translations.reader_preview_sample_label

internal object AutoBookExcerpt {
    const val CATEGORY_ID = "[samples]"
    const val ID = "sample:frankenstein-letter-1"

    suspend fun categoryItem(): MediaItem = MediaItem.Builder()
        .setMediaId(CATEGORY_ID)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(getString(Res.string.reader_preview_sample_label))
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build()
        )
        .build()

    suspend fun mediaItem(): MediaItem {
        // The bundled setup recording reads the opening two sentences of Letter 1.
        val book = StarterBooks.of(Variant.Fr)
        val sample = getString(Res.string.reader_preview_sample_label)
        return MediaItem.Builder()
            .setMediaId(ID)
            .setUri(Res.getUri("files/${VoiceId.Ava.sampleAudioPath}"))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("${book.title} · ${book.where} ($sample)")
                    .setArtist(book.author)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
                    .build()
            )
            .build()
    }
}
