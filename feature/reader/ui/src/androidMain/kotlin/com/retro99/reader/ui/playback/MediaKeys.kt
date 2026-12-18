package com.retro99.reader.ui.playback

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent

/**
 * RA-28: a Play, Pause or Play/Pause key that reaches a Parrot window goes to the media
 * session, as a headset or `cmd media_session dispatch` does. True when it was handed on.
 */
fun handMediaKeyToSession(context: Context, event: KeyEvent): Boolean {
    if (event.keyCode !in PLAY_PAUSE_KEYS) return false
    // A held key repeats its DOWN; the session gets the first DOWN and its UP, so it toggles once.
    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount > 0) return true
    val audio = context.getSystemService(AudioManager::class.java) ?: return false
    audio.dispatchMediaKeyEvent(event)
    return true
}

private val PLAY_PAUSE_KEYS = setOf(
    KeyEvent.KEYCODE_MEDIA_PLAY,
    KeyEvent.KEYCODE_MEDIA_PAUSE,
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
)
