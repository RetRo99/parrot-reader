package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import com.retro99.reader.domain.cast.SpokenPiece
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Sink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The file a joined cast sentence is played from: one name per sentence, voices, rate and pitch; never written in place. */
class CastJoinedFileTest {
    private val pieces = listOf(SpokenPiece("“Hello,”", "voice-anne"), SpokenPiece("said Anne.", "narr"))

    @Test fun `another rate or another pitch is another file`() {
        val base = castJoinedFileName(pieces, rate = 1f, pitch = 1f)
        assertNotEquals(base, castJoinedFileName(pieces, rate = 1.5f, pitch = 1f), "the pieces were made at another rate")
        assertNotEquals(base, castJoinedFileName(pieces, rate = 1f, pitch = 0.8f), "the pieces were made at another pitch")
        assertEquals(base, castJoinedFileName(pieces, rate = 1f, pitch = 1f))
    }

    @Test fun `where one piece ends and the next begins is part of the name`() {
        val a = listOf(SpokenPiece("bc", "a"), SpokenPiece("x", "n"))
        val b = listOf(SpokenPiece("c", "ab"), SpokenPiece("x", "n"))
        assertNotEquals(castJoinedFileName(a, 1f, 1f), castJoinedFileName(b, 1f, 1f))
    }

    @Test fun `the name carries at least 64 bits of hash`() {
        val hash = castJoinedFileName(pieces, 1f, 1f).removePrefix("cast-").removeSuffix(".wav")
        assertTrue(hash.length >= 16 && hash.all { it in "0123456789abcdef" }, hash)
    }

    @Test fun `a joined file is written beside its name and moved in so a file being played is never rewritten`() {
        val fake = systemFileSystem
        val written = ArrayList<Path>()
        val recording = object : ForwardingFileSystem(fake) {
            override fun sink(file: Path, mustCreate: Boolean): Sink = super.sink(file, mustCreate).also { written += file }
        }
        val dir = createTestDirectory("cast-joined")
        val one = dir / "one.wav"; val two = dir / "two.wav"
        writePcm16Wav(one, FloatArray(100) { 0.1f }, 1000, recording)
        writePcm16Wav(two, FloatArray(100) { 0.2f }, 1000, recording)
        val target = dir / "joined.wav"
        fake.write(target) { writeUtf8("being played") }
        written.clear()

        WavJoiner.joinFiles(listOf(one, two), listOf("a", "b"), target, 0, recording)

        assertTrue(target !in written, "written in place: $written")
        assertTrue(fake.exists(target) && fake.metadata(target).size!! > 12, "the joined wav replaced the old file")
        assertEquals(listOf(one, two, target).toSet(), fake.list(dir).toSet(), "no temporary file is left behind")
    }
}
