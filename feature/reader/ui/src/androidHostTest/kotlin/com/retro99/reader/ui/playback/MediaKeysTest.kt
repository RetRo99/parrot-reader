package com.retro99.reader.ui.playback

import android.app.Application
import android.media.AudioManager
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** RA-28: media keys pressed to a Parrot window go to the media session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaKeysTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val audio = shadowOf(app.getSystemService(AudioManager::class.java))

    @Test
    fun `Play, Pause and Play-Pause keys are handed to the media session`() {
        val keys = listOf(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        keys.forEach { code ->
            assertTrue(handMediaKeyToSession(app, KeyEvent(KeyEvent.ACTION_DOWN, code)), "key $code kept by the window")
            assertTrue(handMediaKeyToSession(app, KeyEvent(KeyEvent.ACTION_UP, code)))
        }

        assertEquals(
            keys.flatMap { listOf(it, it) },
            audio.dispatchedMediaKeyEvents.map { it.keyCode },
            "the media session did not get the keys",
        )
    }

    @Test
    fun `other keys stay with the window`() {
        assertFalse(handMediaKeyToSession(app, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)))
        assertFalse(handMediaKeyToSession(app, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PAGE_DOWN)))
        assertTrue(audio.dispatchedMediaKeyEvents.isEmpty())
    }

    /** Review: a held key sends repeated DOWNs; only the first and its UP go on, so it toggles once. */
    @Test
    fun `a held key reaches the media session once`() {
        val down = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0)
        val presses = listOf(
            down,
            KeyEvent.changeTimeRepeat(down, 500L, 1, KeyEvent.FLAG_LONG_PRESS),
            KeyEvent.changeTimeRepeat(down, 550L, 2),
            KeyEvent(0L, 600L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0),
        )
        presses.forEach { assertTrue(handMediaKeyToSession(app, it), "a repeat reached the window") }

        assertEquals(
            listOf(KeyEvent.ACTION_DOWN to 0, KeyEvent.ACTION_UP to 0),
            audio.dispatchedMediaKeyEvents.map { it.action to it.repeatCount },
            "the held key was handed on more than once",
        )
    }
}
