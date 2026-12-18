package com.retro99.reader.ui.media

import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.reader.ui.media.smil.SmilLoadingManager
import com.retro99.reader.ui.playback.metadataBuilder
import com.retro99.reader.ui.playback.nowPlayingLabels
import com.retro99.reader.ui.playback.setArtworkDataIfSmall
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.reader.NarrationChapterFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url

private const val TAG = "čič123"
private const val CHAPTER_END_POLL_MS = 200L

/**
 * Metadata for a book being played headlessly.
 */
data class HeadlessBookMetadata(
    val title: String,
    val author: String?,
    val coverArtwork: ByteArray?,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as HeadlessBookMetadata
        return title == other.title && author == other.author
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + (author?.hashCode() ?: 0)
        return result
    }
}

/**
 * Headless audio player for EPUB media overlays.
 *
 * This is a simplified version of [MediaOverlayPlayer] designed for Android Auto
 * and other headless playback scenarios. It:
 * 1. Uses a shared ExoPlayer (owned by MediaPlaybackService)
 * 2. Loads SMIL clips and builds playlists
 * 3. Does NOT emit locators for text highlighting
 * 4. Does NOT interact with UI components
 *
 * The player is created by [HeadlessSessionFactory] and managed per-book.
 *
 * @param epubPublication The EpubPublication containing the EPUB
 * @param analytics Analytics for error logging
 * @param smilLoadingManager Manager for loading SMIL clips
 * @param exoPlayer The shared ExoPlayer from MediaPlaybackService
 * @param bookMetadata Optional metadata for notifications and Android Auto
 */
@OptIn(UnstableApi::class)
class HeadlessMediaOverlayPlayer(
    private val epubPublication: EpubPublication,
    private val analytics: Analytics,
    private val smilLoadingManager: SmilLoadingManager,
    private val exoPlayer: ExoPlayer,
    private val bookMetadata: HeadlessBookMetadata?,
) {
    private val publication: Publication = epubPublication.publication

    private val playerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // Custom DataSource.Factory that reads audio from the EPUB container
    private val dataSourceFactory = PublicationDataSource.Factory(publication)

    // Ordered list of audio hrefs in the current playlist
    private var playlistAudioHrefs: List<Url> = emptyList()

    // Mutex to prevent concurrent play calls
    private val playMutex = Mutex()

    /** Pending position to seek to once player is ready */
    private var pendingSeekPositionMs: Long? = null

    /** The prepared chapter's place in its files: the app stores chapter time, this player runs on file time (QA-BUG-0261). */
    private var chapterFrame: NarrationChapterFrame? = null
    var preparedChapterHref: String? = null
        private set
    private var released = false

    /** The chapter time to save for where the player is now. */
    fun chapterPositionMs(): Long =
        chapterFrame?.chapterMs(exoPlayer.currentMediaItemIndex, exoPlayer.narrationFilePositionMs()) ?: exoPlayer.currentPosition

    /** The audio file [chapterPositionMs] counts in, which a chapter time alone does not say (QA-BUG-0257). */
    fun currentAudioFile(): String? = playlistAudioHrefs.getOrNull(exoPlayer.currentMediaItemIndex)?.toString()

    /**
     * Callback invoked when the current chapter's audio playback completes.
     * Used by HeadlessPlaybackSession to trigger auto-play of the next chapter.
     */
    var onChapterCompleted: (() -> Unit)? = null
    var onPaused: (() -> Unit)? = null

    /** Listener to handle seeking once player is ready and chapter completion detection */
    private val playerStateListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && chapterFrame != null &&
                (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST ||
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            ) onPaused?.invoke()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            chapterEndWatch.playing(isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    pendingSeekPositionMs?.let { positionMs ->
                        // The initial media source position already applies. A second seek on an
                        // unseekable visit would move it back to the start of the visit.
                        if (positionMs > 0 && (exoPlayer.currentNarrationWindow() == null || exoPlayer.isCurrentMediaItemSeekable)) {
                            Log.d(TAG, "HeadlessPlayer: STATE_READY - seeking to $positionMs ms")
                            exoPlayer.seekTo(positionMs)
                        }
                        pendingSeekPositionMs = null
                    }
                }
                Player.STATE_ENDED -> {
                    Log.d(TAG, "HeadlessPlayer: STATE_ENDED - chapter completed")
                    onChapterCompleted?.invoke()
                }
            }
        }
    }

    private var listenerRegistered = false

    /**
     * Ends the prepared chapter at its own end in a shared file, not at the file's end: without it Android Auto played on into
     * the next chapter, then played that chapter again (QA-BUG-0259). Only for such a chapter, and only while playing.
     */
    private val chapterEndWatch = ChapterEndWatch(
        scope = playerScope,
        pollMs = CHAPTER_END_POLL_MS,
        place = { exoPlayer.currentMediaItemIndex to exoPlayer.currentPosition },
        onEnd = {
            Log.d(TAG, "HeadlessPlayer: chapter's own end reached at ${exoPlayer.currentPosition} ms")
            exoPlayer.pause()
            onChapterCompleted?.invoke()
        },
    )

    /**
     * Initializes the player with lazy SMIL loading.
     *
     * @param initialChapterHref The initial chapter href to optimize index building for
     */
    suspend fun initialize(initialChapterHref: String? = null) {
        Log.d(TAG, "HeadlessPlayer: initialize() chapter=$initialChapterHref")

        smilLoadingManager.initialize(playerScope)

        val chapterHref = initialChapterHref
            ?: publication.readingOrder.firstOrNull()?.href?.toString()
            ?: run {
                Log.w(TAG, "HeadlessPlayer: No chapter href found")
                return
            }

        smilLoadingManager.buildInitialIndex(chapterHref)
        Log.d(TAG, "HeadlessPlayer: initialize() complete")
    }

    /**
     * Starts playback for a chapter.
     *
     * @param chapterHref The href of the chapter to play
     * @param initialPositionMs Optional initial position in milliseconds
     * @param savedFile The audio file that position was saved in, when this device knows it
     * @param progression The saved text progression, which names the file when [savedFile] does not
     */
    suspend fun play(
        chapterHref: Url? = null,
        initialPositionMs: Long? = null,
        savedFile: String? = null,
        progression: Double? = null,
        startPlaying: Boolean = true,
    ) {
        Log.d(TAG, "HeadlessPlayer: play() chapter=$chapterHref posMs=$initialPositionMs")

        playMutex.lock()
        try {
            playInternal(chapterHref, initialPositionMs, savedFile, progression, startPlaying)
        } finally {
            playMutex.unlock()
        }
    }

    fun pause() {
        exoPlayer.pause()
    }

    fun resume() {
        exoPlayer.playWhenReady = true
        exoPlayer.play()
    }

    fun seekForward() {
        exoPlayer.seekForward()
    }

    fun seekBackward() {
        exoPlayer.seekBack()
    }

    /**
     * Releases resources. Does NOT release the ExoPlayer (owned by service).
     */
    fun release() {
        released = true
        preparedChapterHref = null
        Log.d(TAG, "HeadlessPlayer: release()")
        if (listenerRegistered) {
            exoPlayer.removeListener(playerStateListener)
            listenerRegistered = false
        }
        onChapterCompleted = null
        onPaused = null
        playerScope.cancel()
        smilLoadingManager.release()
    }

    private suspend fun playInternal(
        chapterHref: Url?,
        initialPositionMs: Long?,
        savedFile: String?,
        progression: Double?,
        startPlaying: Boolean,
    ) {
        val chapterToPlay = if (chapterHref != null) {
            val chapterWithAudio = smilLoadingManager.findChapterWithAudio(
                chapterHref.removeFragment().toString(),
            )
            if (chapterWithAudio == null) {
                analytics.logException(
                    IllegalStateException("No chapters with audio found"),
                    DiagnosticContext(screen = "reader", operation = "headless_find_audio_chapter", outcome = "failed"),
                )
                return
            }
            Url(chapterWithAudio)
        } else {
            null
        }

        if (chapterToPlay != null) {
            prepareChapter(chapterToPlay, initialPositionMs, savedFile, progression, startPlaying)
        } else {
            if (initialPositionMs != null && initialPositionMs > 0) {
                val filePosition = chapterFrame?.startInFile(initialPositionMs, exoPlayer.currentMediaItemIndex) ?: initialPositionMs
                exoPlayer.seekTo(exoPlayer.currentNarrationWindow().positionInItem(filePosition))
            }
            if (startPlaying) exoPlayer.play()
        }
    }

    private suspend fun prepareChapter(
        chapterHref: Url,
        initialPositionMs: Long?,
        savedFile: String?,
        progression: Double?,
        startPlaying: Boolean,
    ) {
        try {
            val success = prepareChapterAsync(chapterHref, initialPositionMs, savedFile, progression, startPlaying)
            if (!success) {
                analytics.logException(
                    IllegalStateException("Chapter preparation returned no content"),
                    DiagnosticContext(screen = "reader", operation = "headless_prepare_chapter", outcome = "failed"),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "HeadlessPlayer: prepareChapter failed", e)
            analytics.logException(e, DiagnosticContext(screen = "reader", operation = "headless_prepare_chapter", outcome = "failed"))
        }
    }

    private suspend fun prepareChapterAsync(
        chapterHref: Url,
        initialPositionMs: Long?,
        savedFile: String?,
        progression: Double?,
        startPlaying: Boolean,
    ): Boolean {
        val normalizedHref = chapterHref.removeFragment().toString()

        // Load clips for this chapter
        val smilClips = smilLoadingManager.getClipsForChapter(normalizedHref)
        Log.d(TAG, "HeadlessPlayer: Got ${smilClips.size} clips for $normalizedHref")

        if (smilClips.isEmpty()) {
            return false
        }

        // Chapter time to file time as the app does: the stored time counts from the chapter's start in its first file.
        val nextClips = smilLoadingManager.findNextChapterWithAudio(normalizedHref)
            ?.let { next -> smilLoadingManager.getClipsForChapter(next) }.orEmpty()
        val plan = headlessNarrationPlan(chapterHref, smilClips, nextClips, initialPositionMs, savedFile, progression) ?: return false

        // Get chapter title for metadata
        val chapterTitle = getChapterTitle(chapterHref)

        // Prepare playlist with updated chapter title
        if (released) return false
        preparedChapterHref = null
        preparePlaylist(plan, chapterTitle)
        chapterFrame = plan.frame
        preparedChapterHref = normalizedHref
        // Clipped visits already end the chapter when the final media item ends.
        chapterEndWatch.chapter(plan.frame.takeIf { plan.windows.isEmpty() })

        if (startPlaying) exoPlayer.play()

        // Prefetch next chapter
        smilLoadingManager.prefetchNextChapter(normalizedHref)
        return true
    }

    private fun preparePlaylist(
        plan: HeadlessNarrationPlan,
        chapterTitle: String? = null,
    ) {
        // Register listener for seek-on-ready and chapter completion if not already registered
        if (!listenerRegistered) {
            exoPlayer.addListener(playerStateListener)
            listenerRegistered = true
        }

        pendingSeekPositionMs = plan.positionInItemMs

        // Build metadata for notifications and Android Auto with chapter title
        val metadata = buildMediaMetadata(chapterTitle)

        val mediaSources = plan.files.mapIndexed { index, audioHref ->
            val audioUrl = publication.baseUrl?.resolve(audioHref)?.toString()
                ?: audioHref.toString()

            val mediaId = "${bookMetadata?.title ?: publication.metadata.title}:$index"

            val window = plan.windows.getOrNull(index)
            val mediaItem = MediaItem.Builder()
                .setMediaId(mediaId)
                .setUri(audioUrl)
                .setMediaMetadata(metadata)
                .apply { window?.let(::setTag) }
                .build()

            val source = ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem)
            window.clip(source)
        }

        // Set playlist
        playlistAudioHrefs = plan.files
        exoPlayer.setMediaSources(mediaSources, plan.initialTrack, plan.positionInItemMs)
        exoPlayer.prepare()
    }

    private fun buildMediaMetadata(chapterTitle: String? = null): MediaMetadata {
        val bookTitle = bookMetadata?.title ?: publication.metadata.title
        val author = bookMetadata?.author ?: publication.metadata.authors.firstOrNull()?.name
        val builder = nowPlayingLabels(bookTitle, chapterTitle, author).metadataBuilder()
            .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK)
            .setIsBrowsable(false)
            .setIsPlayable(true)

        builder.setArtworkDataIfSmall(bookMetadata?.coverArtwork, TAG)

        return builder.build()
    }

    /**
     * Gets the chapter title from the publication's reading order or table of contents.
     *
     * First tries to find the chapter in the reading order by matching the href.
     * Falls back to the table of contents if not found in reading order.
     *
     * @param chapterHref The href of the chapter
     * @return The chapter title, or null if not found
     */
    private fun getChapterTitle(chapterHref: Url): String? {
        val normalizedHref = chapterHref.removeFragment().toString()
        Log.d(TAG, "HeadlessPlayer: getChapterTitle normalizedHref=$normalizedHref")

        // Try reading order first (most common case)
        val readingOrderTitle = publication.readingOrder.find { link ->
            link.href.toString().substringBefore('#') == normalizedHref
        }?.title

        if (readingOrderTitle != null) {
            Log.d(TAG, "HeadlessPlayer: Found title in readingOrder: $readingOrderTitle")
            return readingOrderTitle
        }

        // Fall back to table of contents (may have more descriptive titles)
        val tocTitle = findTitleInToc(publication.tableOfContents, normalizedHref)
        Log.d(TAG, "HeadlessPlayer: TOC lookup result: $tocTitle")
        return tocTitle
    }

    /**
     * Recursively searches the table of contents for a matching href.
     */
    private fun findTitleInToc(
        links: List<org.readium.r2.shared.publication.Link>,
        normalizedHref: String,
    ): String? {
        for (link in links) {
            if (link.href.toString().substringBefore('#') == normalizedHref) {
                return link.title
            }
            // Search children recursively
            val childTitle = findTitleInToc(link.children, normalizedHref)
            if (childTitle != null) {
                return childTitle
            }
        }
        return null
    }
}
