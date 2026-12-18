package com.retro99.reader.ui.playback.auto

import com.retro99.reader.domain.usecase.DownloadedAudioLibrary
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en")
class AutoBookExcerptTest {
    @Test
    @OptIn(UnstableApi::class)
    fun `a fresh car browser can find and open the bundled audiobook passage offline`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val browser = AutoMediaBrowser(mockk { every { this@mockk() } returns flowOf(DownloadedAudioLibrary(emptyList(), true)) }, backgroundScope)
        val categories = assertNotNull(browser.getChildren(AutoMediaIds.ROOT))
        val samples = assertNotNull(categories.firstOrNull { it.mediaMetadata.title == "Sample" }, "No sample on fresh install")
        assertEquals(true, samples.mediaMetadata.isBrowsable)
        val excerpt = assertNotNull(browser.getChildren(samples.mediaId)).single()
        assertEquals(true, excerpt.mediaMetadata.isPlayable)
        assertEquals(false, excerpt.mediaMetadata.isBrowsable)
        assertEquals("Mary Shelley", excerpt.mediaMetadata.artist.toString())
        assertTrue(excerpt.mediaMetadata.title.toString().contains("Frankenstein"))
        assertTrue(excerpt.mediaMetadata.title.toString().contains("Sample"))

        val uri = assertNotNull(excerpt.localConfiguration).uri
        assertTrue(uri.scheme == "file" || uri.scheme == "asset", "Expected a packaged recording, got $uri")
        val source = DefaultDataSource.Factory(context).createDataSource()
        try {
            assertTrue(source.open(DataSpec(uri)) > 10_000)
            val header = ByteArray(8)
            assertEquals(8, source.read(header, 0, header.size))
            assertEquals("ftyp", header.decodeToString(4, 8))
        } finally {
            source.close()
        }
    }
}
