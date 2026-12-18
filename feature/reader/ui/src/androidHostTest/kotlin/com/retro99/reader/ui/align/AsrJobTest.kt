package com.retro99.reader.ui.align

import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AsrJobTest {

    /** Samples carry their own time: the value is the second they sit at, over 1000, so a window shows where it starts. */
    private class FakeTrack(override val durationMs: Long, val streams: MutableList<Long> = mutableListOf()) : TrackAudio {
        /** Samples handed over so far (on the track's own timeline, in ms). */
        @Volatile var deliveredMs = 0L
        override suspend fun stream(fromMs: Long, onChunk: suspend (FloatArray) -> Unit) {
            streams += fromMs
            var at = fromMs * 16
            val end = durationMs * 16
            while (at < end) {
                val n = minOf(16_000L, end - at).toInt()
                onChunk(FloatArray(n) { (at + it) / 16_000f / 1000f })
                at += n
                deliveredMs = at / 16
            }
        }
    }

    /** Hears three tokens in every window, at 2 s, 15 s and 29 s of it. [failOn] makes the nth call fail like a kill. */
    private class FakeRecognizer(val failOn: Int = -1) : WindowRecognizer {
        var calls = 0
        override fun recognize(samples: FloatArray): List<AsrToken> {
            calls++
            if (calls == failOn) error("killed")
            val start = (samples[0] * 1000f * 1000f).roundToInt() / 1000
            return listOf(2_000L, 15_000L, 29_000L).filter { it < samples.size / 16 }.map { AsrToken(it, "▁t${start}_${it / 1000}") }
        }
    }

    private val dir = Files.createTempDirectory("asr-job").toFile().also { it.deleteOnExit() }
    private fun checkpoint(name: String) = dir.resolve("$name.jsonl").toOkioPath()

    @Test
    fun `windows overlap by three seconds and each token is kept once on the timeline of all files`() = runTest {
        val job = AsrJob(listOf(FakeTrack(100_000), FakeTrack(40_000)), FakeRecognizer(), checkpoint("a"))
        val result = job.run()
        assertEquals(listOf(100_000L, 40_000L), result.trackDurationsMs)
        // Track 0: windows at 0, 27, 54, 81 s; a window keeps 1.5 s to 28.5 s of itself (all of it for the first start and the last end).
        val first = result.words.filter { it.startMs < 100_000 }
        assertEquals(listOf(2_000L, 15_000L, 29_000L, 42_000L, 56_000L, 69_000L, 83_000L, 96_000L), first.map { it.startMs })
        // Track 1 starts where track 0 ends.
        assertEquals(100_000L + 2_000L, result.words.first { it.startMs >= 100_000 }.startMs)
        assertEquals(1f, job.progress.value.fraction)
        assertTrue(job.progress.value.finished)
    }

    @Test
    fun `a run killed in the middle continues at the first window not in the checkpoint and hears the same`() = runTest {
        val whole = AsrJob(listOf(FakeTrack(100_000)), FakeRecognizer(), checkpoint("whole")).run()

        val killed = FakeRecognizer(failOn = 3)
        assertFailsWith<IllegalStateException> { AsrJob(listOf(FakeTrack(100_000)), killed, checkpoint("resume")).run() }
        assertEquals(2, checkpoint("resume").toFile().readLines().size)

        val track = FakeTrack(100_000)
        val again = FakeRecognizer()
        val resumed = AsrJob(listOf(track), again, checkpoint("resume")).run()
        assertEquals(2, again.calls, "windows 2 and 3 only")
        assertEquals(listOf(54_000L), track.streams)
        assertEquals(whole.words.map { it.text to it.startMs }, resumed.words.map { it.text to it.startMs })
    }

    @Test
    fun `a last line cut short by the kill is ignored and its window is done again`() = runTest {
        assertFailsWith<IllegalStateException> { AsrJob(listOf(FakeTrack(100_000)), FakeRecognizer(failOn = 3), checkpoint("torn")).run() }
        checkpoint("torn").toFile().appendText("""{"track":0,"window":2,"ms":[56""")
        val again = FakeRecognizer()
        val result = AsrJob(listOf(FakeTrack(100_000)), again, checkpoint("torn")).run()
        assertEquals(2, again.calls)
        assertEquals(8, result.words.size)
    }

    @Test
    fun `files that are finished are not decoded again`() = runTest {
        AsrJob(listOf(FakeTrack(50_000)), FakeRecognizer(), checkpoint("done")).run()
        val track = FakeTrack(50_000)
        val recognizer = FakeRecognizer()
        val result = AsrJob(listOf(track), recognizer, checkpoint("done")).run()
        assertEquals(0, recognizer.calls)
        assertTrue(track.streams.isEmpty())
        assertEquals(listOf(50_000L), result.trackDurationsMs)
    }

    @Test
    fun `tokens that start with the word mark begin a word and the others continue it`() = runTest {
        val recognizer = WindowRecognizer { listOf(AsrToken(0, "▁ne"), AsrToken(80, "go"), AsrToken(160, "▁to")) }
        val result = AsrJob(listOf(FakeTrack(5_000)), recognizer, checkpoint("words")).run()
        assertEquals(listOf("nego" to 0L, "to" to 160L), result.words.map { it.text to it.startMs })
    }

    @Test
    fun `decoding goes on while the model works on an earlier window`() = runTest {
        val track = FakeTrack(200_000)
        var seenDuringFirst = -1L
        val recognizer = object : WindowRecognizer {
            var calls = 0
            override fun recognize(samples: FloatArray): List<AsrToken> {
                if (calls++ == 0) {
                    // Window 0 is 0 to 30 s; window 1 ends at 57 s. A producer that waits for the model never gets past 30 s.
                    val deadline = System.nanoTime() + 5_000_000_000L
                    while (track.deliveredMs < 57_000 && System.nanoTime() < deadline) Thread.sleep(5)
                    seenDuringFirst = track.deliveredMs
                }
                return emptyList()
            }
        }
        AsrJob(listOf(track), recognizer, checkpoint("pipe")).run()
        assertTrue(seenDuringFirst >= 57_000, "decoded only $seenDuringFirst ms while window 0 was recognised")
    }

    @Test
    fun `a model that fails stops the decoding at once and the error comes out unchanged`() = runTest {
        val track = FakeTrack(3_000_000)
        val error = assertFailsWith<IllegalStateException> { AsrJob(listOf(track), FakeRecognizer(failOn = 2), checkpoint("stop")).run() }
        assertEquals("killed", error.message)
        // Two windows in the channel, one being recognised, one in the producer's hands: nowhere near the 50 minutes.
        assertTrue(track.deliveredMs < 400_000, "decoded ${track.deliveredMs} ms")
        assertEquals(1, checkpoint("stop").toFile().readLines().size)
    }

    private fun otherBook() = List(5_000) { "other$it" }

    @Test
    fun `another book stops the run at the first window past ten minutes with BooksDontMatch`() = runTest {
        val recognizer = FakeRecognizer()
        assertFailsWith<BooksDontMatch> { AsrJob(listOf(FakeTrack(900_000)), recognizer, checkpoint("mismatch"), bookWords = otherBook()).run() }
        // Window n ends at n * 27 + 30 s: window 22 is the first to reach 600 s.
        assertEquals(23, recognizer.calls)
    }

    @Test
    fun `the same book is not stopped`() = runTest {
        val unchecked = FakeRecognizer()
        val heard = AsrJob(listOf(FakeTrack(900_000)), unchecked, checkpoint("same-first")).run().words.map { it.text }
        val recognizer = FakeRecognizer()
        val result = AsrJob(listOf(FakeTrack(900_000)), recognizer, checkpoint("same"), bookWords = heard).run()
        assertEquals(heard, result.words.map { it.text })
        assertEquals(unchecked.calls, recognizer.calls)
    }

    @Test
    fun `an audiobook shorter than ten minutes is checked once at its end`() = runTest {
        assertFailsWith<BooksDontMatch> { AsrJob(listOf(FakeTrack(100_000)), FakeRecognizer(), checkpoint("short"), bookWords = otherBook()).run() }
    }

    @Test
    fun `a run that is resumed past ten minutes is checked at its first new window`() = runTest {
        assertFailsWith<IllegalStateException> { AsrJob(listOf(FakeTrack(900_000)), FakeRecognizer(failOn = 25), checkpoint("resumed")).run() }
        val recognizer = FakeRecognizer()
        assertFailsWith<BooksDontMatch> { AsrJob(listOf(FakeTrack(900_000)), recognizer, checkpoint("resumed"), bookWords = otherBook()).run() }
        assertEquals(1, recognizer.calls)
    }

    /** Hears "hello" in two tokens, 200 ms apart, at 2 s of every window. */
    private class TwoTokenRecognizer(val failOn: Int = -1) : WindowRecognizer {
        var calls = 0
        override fun recognize(samples: FloatArray): List<AsrToken> {
            if (++calls == failOn) error("killed")
            return listOf(AsrToken(2_000L, "\u2581he"), AsrToken(2_200L, "llo"))
        }
    }

    @Test
    fun `a word ends where its last token was heard`() = runTest {
        val result = AsrJob(listOf(FakeTrack(20_000)), TwoTokenRecognizer(), checkpoint("e")).run()
        assertEquals(listOf("hello" to 2_200L), result.words.map { it.text to it.endMs })
    }

    @Test
    fun `the loudness of every file is kept with the windows and survives a resume`() = runTest {
        val whole = AsrJob(listOf(FakeTrack(100_000), FakeTrack(40_000)), TwoTokenRecognizer(), checkpoint("lw")).run()
        assertEquals(listOf(10_000, 4_000), whole.loudness.map { it?.size })
        // FakeTrack's samples grow with time: 1 s in is 0.001 (-60 dB), 90 s in is 0.09 (-21 dB).
        assertEquals(listOf(-60, -21), listOf(100, 9_000).map { whole.loudness[0]!![it].toInt() })
        runCatching { AsrJob(listOf(FakeTrack(100_000), FakeTrack(40_000)), TwoTokenRecognizer(failOn = 3), checkpoint("lr")).run() }
        val resumed = AsrJob(listOf(FakeTrack(100_000), FakeTrack(40_000)), TwoTokenRecognizer(), checkpoint("lr")).run()
        assertEquals(whole.loudness.map { it?.toList() }, resumed.loudness.map { it?.toList() })
    }

    @Test
    fun `a checkpoint of a build that kept no loudness gives none for that file`() = runTest {
        val path = checkpoint("old")
        path.toFile().writeText("{\"track\":0,\"window\":0,\"ms\":[2000],\"tok\":[\"\u2581a\"]}\n")
        val result = AsrJob(listOf(FakeTrack(40_000), FakeTrack(20_000)), TwoTokenRecognizer(), path).run()
        assertEquals(listOf(null, 2_000), result.loudness.map { it?.size })
    }
}
