package com.retro99.reader.ui.playback.auto

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Keeps the driver's transport intent while the selected publication opens and its first sentence is synthesized. */
internal class CarSpeechTransport(
    private val scope: CoroutineScope,
    private val onError: suspend (Throwable?) -> Unit,
) {
    var selection: String? = null
        private set
    private var session: CarReadAloudSession? = null
    private var wantsPlay = false
    private var starting: Job? = null

    val ownsEngine: Boolean get() = session?.ownsEngine == true

    fun select(id: String) {
        close()
        selection = id
    }

    fun attach(id: String, prepared: CarReadAloudSession) {
        if (selection != id) {
            prepared.close()
            return
        }
        session = prepared
        if (wantsPlay) request(true)
    }

    fun request(play: Boolean): Boolean {
        if (selection == null) return false
        wantsPlay = play
        val current = session ?: return true
        if (!play) {
            starting?.cancel()
            starting = null
            current.pause()
        } else if (starting?.isActive != true) {
            starting = scope.launch {
                try {
                    if (!current.play() && session === current && wantsPlay) onError(null)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (session === current && wantsPlay) onError(e)
                }
            }
        }
        return true
    }

    fun close() {
        selection = null
        wantsPlay = false
        starting?.cancel()
        starting = null
        val old = session
        session = null
        old?.close()
    }
}
