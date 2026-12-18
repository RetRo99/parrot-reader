package com.retro99.reader.ui.playback

import com.retro99.reader.ui.media.MediaOverlayClip
import org.readium.r2.shared.util.Url

/** What the playback service lets the controller push. */
internal interface NarrationSink {
    fun setChapterStartOffset(offsetMs: Long)

    /** Chapter time; the sink converts it to file time with its own offset. */
    fun setInitialPosition(chapterMs: Long)

    fun setChapterClips(clips: List<MediaOverlayClip>)

    fun setCurrentAudioHref(audioHref: Url)

    fun setTotalDuration(durationMs: Long)
}

/**
 * Each narration reader's prepared chapter as the playback service needs it (its clips, audio file, length, start offset in
 * the file, and a first seek), and which reader owns the service (QA-BUG-0107, NEW-narration-2, NEW-narration-4).
 *
 * A reader's chapter belongs to that reader, not to a service: it outlives a service's death (Stop, idle, the system) and
 * reaches a service when the reader takes it ([claim], its Play) or [reconnect]s to it, never at a bind, which an audiobook,
 * read-aloud, Android Auto or the system also causes. Only the owner's writes reach the service; every other reader's are
 * kept for its own claim. Another playback taking the service ends the ownership ([otherPlaybackTook]); a reader's close
 * forgets only its own chapter and gives up only its own ownership ([clear]).
 */
internal class NarrationServiceLink {
    private class Chapter {
        var offsetMs = 0L
        var pendingSeekMs: Long? = null
        var clips: List<MediaOverlayClip> = emptyList()
        var audioHref: Url? = null
        var durationMs: Long? = null
    }

    /** Holds the service while no narration reader may write into it: another playback, or narration whose reader closed. */
    private object NotNarration

    /** Narration whose reader closed while it played on: no reader writes into it, and none moves it between chapters. */
    private object ReaderClosed

    private var sink: NarrationSink? = null
    private var serviceOwner: Any? = null
    private val chapters = mutableMapOf<Any, Chapter>()

    private fun chapter(writer: Any) = chapters.getOrPut(writer) { Chapter() }

    /** [writer]'s chapter's start in its audio file. */
    fun chapterStartOffsetMs(writer: Any): Long = chapters[writer]?.offsetMs ?: 0L

    /** Narration plays on in the service with no reader to move it: its reader closed while it played. */
    fun narrationWithoutReader(): Boolean = sink != null && serviceOwner === ReaderClosed

    val attachedReader: Any?
        get() = serviceOwner?.takeUnless { it === NotNarration || it === ReaderClosed }

    /** Whether [writer]'s writes reach the bound service. */
    fun owns(writer: Any): Boolean = sink != null && serviceOwner === writer

    /**
     * Whether [writer] may set what every playback shares (the bar's proxies, the book playing now): with no service, a
     * service nobody took yet, or its own.
     */
    fun sharesState(writer: Any): Boolean = sink == null || serviceOwner == null || serviceOwner === writer

    /** The owner's writes reach the service; anyone else's wait in its chapter for its claim. */
    private inline fun write(writer: Any, push: NarrationSink.() -> Unit) {
        if (owns(writer)) sink?.push()
    }

    fun setChapterStartOffset(writer: Any, ms: Long) {
        chapter(writer).offsetMs = ms
        write(writer) { setChapterStartOffset(ms) }
    }

    fun setInitialPosition(writer: Any, chapterMs: Long) {
        // A newer seek replaces an older pending one: sent now, or kept for the claim (item d).
        chapter(writer).pendingSeekMs = if (owns(writer)) null else chapterMs
        write(writer) { setInitialPosition(chapterMs) }
    }

    fun setChapterClips(writer: Any, clips: List<MediaOverlayClip>) {
        chapter(writer).clips = clips
        write(writer) { setChapterClips(clips) }
    }

    fun setCurrentAudioHref(writer: Any, audioHref: Url) {
        chapter(writer).audioHref = audioHref
        write(writer) { setCurrentAudioHref(audioHref) }
    }

    fun setTotalDuration(writer: Any, durationMs: Long) {
        chapter(writer).durationMs = durationMs
        write(writer) { setTotalDuration(durationMs) }
    }

    /** A service exists. It may be an audiobook's or read-aloud's: it gets nothing of narration's until narration takes it. */
    fun bind(service: NarrationSink) {
        sink = service
        serviceOwner = null
    }

    /**
     * [writer]'s Play takes the service: it starts empty, or holds another playback's or reader's state, so it gets this
     * reader's chapter. A reader that already owns it sent everything as it went.
     */
    fun claim(writer: Any) {
        val bound = sink ?: return
        if (serviceOwner === writer) return
        serviceOwner = writer
        val chapter = chapter(writer)
        if (chapter.clips.isNotEmpty()) bound.setChapterClips(chapter.clips)
        chapter.audioHref?.let(bound::setCurrentAudioHref)
        chapter.durationMs?.let(bound::setTotalDuration)
        bound.setChapterStartOffset(chapter.offsetMs)
        chapter.pendingSeekMs?.let(bound::setInitialPosition)
        chapter.pendingSeekMs = null
    }

    /** [writer] reopened on narration still loaded in the service: it owns it again, with the offset the service holds. */
    fun reconnect(writer: Any, serviceOffsetMs: Long) {
        if (sink == null) return
        serviceOwner = writer
        chapter(writer).offsetMs = serviceOffsetMs
    }

    /** An audiobook, read-aloud or Android Auto took the service: no narration reader writes into it until one claims it. */
    fun otherPlaybackTook() {
        serviceOwner = NotNarration
    }

    /** The service went away; every reader's chapter is still prepared, so its offset stays for the next service. */
    fun unbind() {
        sink = null
        serviceOwner = null
    }

    /**
     * [writer]'s narration book closed: nothing of its chapter is left for a later service or book. A service it owned plays
     * on, or stops, with no reader: nobody else writes into it until a reader claims it or reconnects.
     */
    fun clear(writer: Any) {
        chapters.remove(writer)
        if (serviceOwner === writer) serviceOwner = ReaderClosed
    }
}
