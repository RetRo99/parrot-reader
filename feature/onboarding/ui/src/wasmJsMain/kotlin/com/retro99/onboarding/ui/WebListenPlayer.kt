@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.onboarding.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember

// The element is also kept on globalThis.parrotOnboardingAudio so a browser check can read its currentTime.
private fun jsNew(url: String): JsAny =
    js("(function () { var a = new Audio(url); a.preload = 'auto'; a.preservesPitch = true; globalThis.parrotOnboardingAudio = a; return a; })()")
private fun jsPlay(a: JsAny) { js("a.play().catch(function (e) { console.log('OnboardingListen play failed: ' + e); })") }
private fun jsPause(a: JsAny) { js("a.pause()") }
private fun jsSeek(a: JsAny, s: Double) { js("a.currentTime = s") }
private fun jsRate(a: JsAny, r: Double) { js("a.playbackRate = r") }
private fun jsTime(a: JsAny): Double = js("a.currentTime")
private fun jsDuration(a: JsAny): Double = js("(isFinite(a.duration) ? a.duration : 0)")
private fun jsPaused(a: JsAny): Boolean = js("a.paused")
private fun jsEnded(a: JsAny): Boolean = js("a.ended")
private fun jsFailed(a: JsAny): Boolean = js("!!a.error")
private fun jsRelease(a: JsAny) { js("a.pause(); a.removeAttribute('src'); a.load(); if (globalThis.parrotOnboardingAudio === a) globalThis.parrotOnboardingAudio = null;") }

@Composable
actual fun rememberListenPlayer(): ListenPlayer {
    val player = remember { WebListenPlayer() }
    DisposableEffect(player) { onDispose { player.release() } }
    return player
}

/** An HTML audio element on the bundled clip's address. */
internal class WebListenPlayer : ListenPlayer {
    private var audio: JsAny? = null
    private var rate = 1.0

    override fun load(uri: String, bytes: ByteArray) {
        release()
        audio = jsNew(uri).also { jsRate(it, rate) }
    }

    override fun play() { audio?.let { jsPlay(it) } }
    override fun pause() { audio?.let { jsPause(it) } }
    override fun seekTo(seconds: Double) { audio?.let { jsSeek(it, seconds) } }
    override fun setRate(rate: Float) { this.rate = rate.toDouble(); audio?.let { jsRate(it, this.rate) } }
    override val positionSec get() = audio?.let { jsTime(it) } ?: 0.0
    override val durationSec get() = audio?.let { jsDuration(it) } ?: 0.0
    override val isPlaying get() = audio?.let { !jsPaused(it) && !jsEnded(it) } ?: false
    override val isEnded get() = audio?.let { jsEnded(it) } ?: false

    override val hasFailed get() = audio?.let { jsFailed(it) } ?: false

    override fun release() { audio?.let { jsRelease(it) }; audio = null }
}
