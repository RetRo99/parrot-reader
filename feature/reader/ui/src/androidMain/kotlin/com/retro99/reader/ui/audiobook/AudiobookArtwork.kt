package com.retro99.reader.ui.audiobook

import androidx.media3.common.Player
import co.touchlab.kermit.Logger
import com.retro99.reader.ui.playback.setArtworkDataIfSmall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * An audiobook's cover for its media notification, lock screen and widgets (RA-38): loaded
 * off the main thread once per book and cover, then handed to [show] each time the book is
 * set, as when its tracks are set anew. A failed load logs and shows none.
 */
internal class AudiobookArtwork(
    private val scope: CoroutineScope,
    private val load: suspend (coverUrl: String) -> ByteArray?,
    private val show: (ByteArray) -> Unit,
    private val loadContext: CoroutineContext = Dispatchers.IO,
) {
    private var key: Pair<String, String?>? = null
    private var artwork: ByteArray? = null
    private var job: Job? = null

    /** The host is released or the service gone: a load still running must not show its cover on what plays next. */
    fun cancel() {
        job?.cancel()
        key = null
        artwork = null
    }

    fun setBook(bookUuid: String, coverUrl: String?) {
        val bookKey = bookUuid to coverUrl
        if (bookKey == key) {
            artwork?.let(show)
            return
        }
        key = bookKey
        artwork = null
        job?.cancel()
        val url = coverUrl ?: return
        job = scope.launch {
            val bytes = try {
                withContext(loadContext) { load(url) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Audiobook cover could not be loaded; no artwork" }
                null
            }
            if (bytes == null) {
                Logger.w { "Audiobook cover gave no artwork" }
                return@launch
            }
            artwork = bytes
            show(bytes)
        }
    }
}

/** Marks the media items the audiobook player made, so a cover is never put on another player's items. */
internal object AudiobookTrackTag

/** The cover on every audiobook track of [player]; the file's own title and tags stay (ExoPlayer merges them). */
internal fun showArtworkOn(player: Player, cover: ByteArray, logTag: String) {
    for (index in 0 until player.mediaItemCount) {
        val item = player.getMediaItemAt(index)
        // A slow load can finish after read-aloud took the shared player: its items are not the audiobook's.
        if (item.localConfiguration?.tag !== AudiobookTrackTag) continue
        if (item.mediaMetadata.artworkData?.contentEquals(cover) == true) continue
        val metadata = item.mediaMetadata.buildUpon().setArtworkDataIfSmall(cover, logTag).build()
        player.replaceMediaItem(index, item.buildUpon().setMediaMetadata(metadata).build())
    }
}
