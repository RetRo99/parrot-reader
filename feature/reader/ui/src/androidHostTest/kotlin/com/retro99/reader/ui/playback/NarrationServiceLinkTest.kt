package com.retro99.reader.ui.playback

import com.retro99.reader.ui.media.MediaOverlayClip
import org.junit.runner.RunWith
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The offset and first seek belong to narration's prepared chapter, not to a service binding: they reach a service when
 * narration takes it, survive the service's death, and go only when the narration book closes (round 3 a, b). One reader
 * owns the prepared chapter and the service it claimed; nobody else's writes reach that service (round 4 c, N4, d).
 */
@RunWith(RobolectricTestRunner::class) // Readium's Url parses with android.net.Uri
@Config(sdk = [34])
class NarrationServiceLinkTest {

    private class FakeService : NarrationSink {
        val calls = mutableListOf<String>()
        override fun setChapterStartOffset(offsetMs: Long) { calls += "offset $offsetMs" }
        override fun setInitialPosition(chapterMs: Long) { calls += "seek $chapterMs" }
        override fun setChapterClips(clips: List<MediaOverlayClip>) { calls += "clips ${clips.size}" }
        override fun setCurrentAudioHref(audioHref: Url) { calls += "href $audioHref" }
        override fun setTotalDuration(durationMs: Long) { calls += "duration $durationMs" }
    }

    private val reader = Any()
    private val otherReader = Any()
    private val audio = Url("OEBPS/Audio/book.mp3")!!
    private val clip = MediaOverlayClip(Url("OEBPS/Text/ch2.xhtml")!!, "c2s1", audio, 38.019, 42.0)

    @Test
    fun `an offset and a seek set before the service exists apply when narration takes it`() {
        val link = NarrationServiceLink()
        link.setChapterStartOffset(reader, 38_019L)
        link.setInitialPosition(reader, 3_015L)
        val service = FakeService()
        link.bind(service)
        link.claim(reader)
        assertEquals(listOf("offset 38019", "seek 3015"), service.calls)
    }

    @Test
    fun `a service another kind of playback starts gets nothing at its bind`() {
        val link = NarrationServiceLink()
        link.setChapterStartOffset(reader, 38_019L)
        link.setInitialPosition(reader, 3_015L)
        val service = FakeService()
        link.bind(service)
        assertEquals(emptyList(), service.calls)
    }

    @Test
    fun `after the claim the owner's writes go straight through`() {
        val link = NarrationServiceLink()
        val service = FakeService()
        link.bind(service)
        link.claim(reader)
        service.calls.clear()
        link.setChapterStartOffset(reader, 10L)
        link.setInitialPosition(reader, 5L)
        assertEquals(listOf("offset 10", "seek 5"), service.calls)
    }

    @Test
    fun `a service restarted while the chapter stays prepared gets the chapter's offset again`() {
        val link = NarrationServiceLink()
        link.setChapterStartOffset(reader, 38_019L)
        link.bind(FakeService())
        link.claim(reader)
        link.unbind() // Stop: stopSelf, idle timeout or the system
        assertEquals(38_019L, link.chapterStartOffsetMs(reader))
        val second = FakeService()
        link.bind(second)
        link.claim(reader)
        assertEquals(listOf("offset 38019"), second.calls)
    }

    @Test
    fun `when the narration book closes the offset and the pending seek are forgotten`() {
        val link = NarrationServiceLink()
        link.setChapterStartOffset(reader, 38_019L)
        link.setInitialPosition(reader, 3_015L)
        link.clear(reader)
        val service = FakeService()
        link.bind(service)
        link.claim(reader)
        assertEquals(listOf("offset 0"), service.calls)
        assertEquals(0L, link.chapterStartOffsetMs(reader))
    }

    @Test
    fun `a seek set while a service is bound but not claimed replaces the older pending seek`() {
        // Item d: idle with no service (3015 pending), a service bound by Android Auto or another playback, the bar moved
        // to 0: the claim must seek 0, not the stale 3015.
        val link = NarrationServiceLink()
        link.setChapterStartOffset(reader, 38_019L)
        link.setInitialPosition(reader, 3_015L)
        val service = FakeService()
        link.bind(service)
        link.setInitialPosition(reader, 0L)
        link.claim(reader)
        assertEquals(listOf("offset 38019", "seek 0"), service.calls)
    }

    @Test
    fun `a seek the owned service already took is not replayed by the next claim`() {
        val link = NarrationServiceLink()
        val service = FakeService()
        link.bind(service)
        link.claim(reader)
        link.setInitialPosition(reader, 3_015L)
        link.claim(reader) // the next Play
        assertEquals(listOf("offset 0", "seek 3015"), service.calls)
    }

    @Test
    fun `the chapter's clips and labels set before the claim reach the service at the claim`() {
        val link = NarrationServiceLink()
        link.setChapterClips(reader, listOf(clip))
        link.setCurrentAudioHref(reader, audio)
        link.setTotalDuration(reader, 37_571L)
        link.setChapterStartOffset(reader, 38_019L)
        val service = FakeService()
        link.bind(service)
        assertEquals(emptyList(), service.calls)
        link.claim(reader)
        assertEquals(listOf("clips 1", "href $audio", "duration 37571", "offset 38019"), service.calls)
    }

    @Test
    fun `no narration write reaches a service another playback took`() {
        // QA-BUG-0260: an audiobook (or read-aloud, or Android Auto) holds the service; a narration reader opens idle.
        val link = NarrationServiceLink()
        val service = FakeService()
        link.bind(service)
        link.otherPlaybackTook()
        link.setChapterClips(reader, listOf(clip))
        link.setCurrentAudioHref(reader, audio)
        link.setTotalDuration(reader, 37_571L)
        link.setChapterStartOffset(reader, 38_019L)
        link.setInitialPosition(reader, 3_015L)
        assertEquals(emptyList(), service.calls)
        assertFalse(link.owns(reader))
        assertFalse(link.sharesState(reader), "the narration reader would show its place on the audiobook's bar")
    }

    @Test
    fun `narration that owned the service loses it when another playback takes it`() {
        val link = NarrationServiceLink()
        val service = FakeService()
        link.bind(service)
        link.claim(reader)
        link.otherPlaybackTook()
        service.calls.clear()
        link.setChapterStartOffset(reader, 38_019L)
        link.setInitialPosition(reader, 3_015L)
        assertEquals(emptyList(), service.calls)
        link.claim(reader) // its next Play takes the service back with its own chapter
        assertEquals(listOf("offset 38019", "seek 3015"), service.calls)
    }

    @Test
    fun `only the reader that claimed the service writes into it`() {
        val link = NarrationServiceLink()
        val service = FakeService()
        link.bind(service)
        link.claim(reader)
        service.calls.clear()
        link.setChapterStartOffset(otherReader, 75_586L)
        link.setInitialPosition(otherReader, 1_000L)
        assertEquals(emptyList(), service.calls)
        assertTrue(link.owns(reader))
        assertFalse(link.owns(otherReader))
    }

    @Test
    fun `a closing reader clears nothing of another reader's chapter`() {
        // The old reader's release runs after the new one prepared its chapter.
        val link = NarrationServiceLink()
        link.setChapterStartOffset(otherReader, 38_019L)
        link.setInitialPosition(otherReader, 3_015L)
        link.clear(reader)
        assertEquals(38_019L, link.chapterStartOffsetMs(otherReader))
        val service = FakeService()
        link.bind(service)
        link.claim(otherReader)
        assertEquals(listOf("offset 38019", "seek 3015"), service.calls)
    }

    @Test
    fun `a reader that closes while its narration plays on leaves the service to nobody`() {
        val link = NarrationServiceLink()
        val service = FakeService()
        link.bind(service)
        link.claim(reader)
        link.clear(reader) // left the reader, the service plays on
        assertFalse(link.owns(reader))
        assertFalse(link.sharesState(otherReader), "another book's reader would take over the playing book's now-playing")
        link.reconnect(reader, 38_019L) // the same book reopened
        assertTrue(link.owns(reader))
        assertEquals(38_019L, link.chapterStartOffsetMs(reader))
    }

    @Test
    fun `an idle reader with no service shares its place with the bar`() {
        val link = NarrationServiceLink()
        assertTrue(link.sharesState(reader))
        assertFalse(link.owns(reader))
    }

    @Test
    fun `narration left playing by its closed reader has no reader to move it until one comes back`() {
        val link = NarrationServiceLink()
        link.bind(FakeService())
        assertFalse(link.narrationWithoutReader())
        link.claim(reader)
        assertFalse(link.narrationWithoutReader())
        link.clear(reader) // left the reader, narration plays on
        assertTrue(link.narrationWithoutReader())
        link.reconnect(reader, 38_019L)
        assertFalse(link.narrationWithoutReader())
        link.clear(reader)
        link.otherPlaybackTook() // an audiobook or read-aloud: it moves itself
        assertFalse(link.narrationWithoutReader())
        link.claim(reader)
        link.clear(reader)
        link.unbind()
        assertFalse(link.narrationWithoutReader())
    }
}
