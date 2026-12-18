package com.retro99.reader.ui.playback.auto

import android.content.Intent
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import com.retro99.reader.ui.playback.MediaPlaybackService
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoCoverGrantTest {
    @Before fun mainDispatcher() = Dispatchers.setMain(Dispatchers.Unconfined)
    @After fun resetDispatcher() = Dispatchers.resetMain()

    @Test fun `only a trusted car with verified package identity receives the exact thumbnail read grant`() = runTest {
        val service = spyk(Robolectric.buildService(MediaPlaybackService::class.java).get())
        every { service.grantUriPermission(any(), any(), any()) } just Runs
        every { service.revokeUriPermission(any<String>(), any(), any()) } just Runs
        val authority = "${service.packageName}.fileprovider"
        val uri = Uri.parse("content://$authority/auto_covers/${"a".repeat(64)}.jpg")
        val original = Uri.parse("content://$authority/internal_files/imported_covers/book.png")
        val browser = mockk<AutoMediaBrowser>()
        fun item(id: String, image: Uri) = MediaItem.Builder().setMediaId(id).setMediaMetadata(
            MediaMetadata.Builder().setIsBrowsable(false).setIsPlayable(true).setArtworkUri(image).build(),
        ).build()
        coEvery { browser.getItem("book") } returns item("book", uri)
        coEvery { browser.getItem("original") } returns item("original", original)
        val callback = service.LibraryCallback(browser)
        val session = mockk<MediaLibrarySession>(relaxed = true)
        fun client(pkg: String, trusted: Boolean, verified: Boolean, car: Boolean): MediaSession.ControllerInfo {
            val controller = mockk<MediaSession.ControllerInfo> {
                every { packageName } returns pkg
                every { isTrusted } returns trusted
                every { isPackageNameVerified } returns verified
            }
            every { session.isAutoCompanionController(controller) } returns car
            return controller
        }
        val untrusted = client("untrusted", false, true, true)
        val unverified = client("unverified", true, false, true)
        val other = client("other", true, true, false)
        val car = client("car", true, true, true)
        for (controller in listOf(untrusted, unverified, other)) callback.onGetItem(session, controller, "book").await()
        verify(exactly = 0) { service.grantUriPermission(any(), any(), any()) }
        callback.onGetItem(session, car, "original").await()
        callback.onGetItem(session, car, "book").await()
        callback.onGetItem(session, car, "book").await()
        verify(exactly = 0) { service.grantUriPermission(any(), original, any()) }
        verify(exactly = 1) { service.grantUriPermission("car", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        callback.onDisconnected(session, car)
        verify(exactly = 1) { service.revokeUriPermission("car", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
}
