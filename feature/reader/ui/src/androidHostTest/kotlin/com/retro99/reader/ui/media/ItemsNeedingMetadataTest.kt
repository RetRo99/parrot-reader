package com.retro99.reader.ui.media

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * QA-BUG-0255: a chapter change on a kept playlist left every item's title at the first chapter's,
 * and the notification reads the item's metadata.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ItemsNeedingMetadataTest {
    private fun item(title: String) = MediaItem.Builder()
        .setMediaId("file")
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
        .build()

    @Test
    fun `items still carrying the old chapter title are given the new metadata`() {
        val updated = itemsNeedingMetadata(listOf(item("Chapter 1"), item("Chapter 1")), MediaMetadata.Builder().setTitle("Chapter 2").build())

        assertEquals(listOf(0, 1), updated.map { it.first })
        assertEquals(listOf("Chapter 2", "Chapter 2"), updated.map { it.second.mediaMetadata.title.toString() })
    }

    @Test
    fun `items that already carry the metadata are left alone`() {
        val metadata = MediaMetadata.Builder().setTitle("Chapter 2").build()

        assertEquals(emptyList(), itemsNeedingMetadata(listOf(item("Chapter 2")), metadata))
    }
}
