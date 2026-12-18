package com.retro99.onboarding.domain

import java.io.File
import java.nio.ByteBuffer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Reads the committed clips and timings (translations/.../files/audio) and checks them against each other. */
class ListenAssetsTest {
    private val root = File("../../../translations/src/commonMain/composeResources/files")

    private fun file(path: String) = File(root, path).also { assertTrue(it.isFile, "missing $path") }

    /** Duration from the mp4 `mvhd` box, in seconds. */
    private fun durationSec(m4a: File): Double {
        val b = m4a.readBytes()
        val at = String(b, Charsets.ISO_8859_1).indexOf("mvhd")
        assertTrue(at > 0, "no mvhd in ${m4a.name}")
        val bb = ByteBuffer.wrap(b)
        val version = b[at + 4].toInt()
        val p = at + 8 + if (version == 1) 16 else 8
        return if (version == 1) bb.getLong(p + 4).toDouble() / bb.getInt(p) else bb.getInt(p + 4).toDouble() / bb.getInt(p)
    }

    private val passage = StarterBooks.of(Variant.Fr).text

    @Test
    fun `every voice has a clip and timings that read the on screen passage and fit the clip`() {
        assertEquals(2, passage.size)
        val voices = SetupVoiceCatalog.all.map { it.id }
        assertEquals(38, voices.size)
        for (voice in voices) {
            val clip = file(voice.sampleAudioPath)
            val timings = file(voice.sampleTimingsPath).readText()
            val spans = assertNotNull(parseTimings(timings), voice.readerId)
            assertEquals(passage.size, spans.size, "${voice.readerId} sentence count")
            val timed = Json.parseToJsonElement(timings).jsonObject.getValue("sentences").jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content }
            assertEquals(passage, timed, "${voice.readerId} timed sentences are not the passage on screen")
            val duration = durationSec(clip)
            assertTrue(spans.last().end <= duration + 0.05, "${clip.name}: last end ${spans.last().end} after duration $duration")
            assertTrue(duration - spans.last().end < 0.5, "${clip.name}: trailing audio ${duration - spans.last().end}s")
            assertTrue(clip.length() in 10_000..200_000, "${clip.name} is ${clip.length()} bytes")
        }
        assertEquals(voices.size, voices.map { file(it.sampleAudioPath).readBytes().contentHashCode() }.toSet().size, "two voices share one clip")
    }

    @Test
    fun `the old per book onboarding clips are gone and the audio bundle stays under 5 MB`() {
        assertTrue(!File(root, "audio/onboarding").exists(), "audio/onboarding is no longer used")
        val all = File(root, "audio").walkTopDown().filter { it.isFile }.sumOf { it.length() }
        assertTrue(all in 1_000_000..5_000_000, "bundle is $all bytes")
    }
}
