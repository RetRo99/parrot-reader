package com.retro99.reader.ui.tts

import java.io.File
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * RA-61: prepared audio counts the chunker's pieces, and a long sentence is several of them, while the
 * reader's "Sentence N of M" counts sentences as the page shows them. A count of pieces must say so and
 * never look like the reader's counter (the Listen sheet, the queue, the preparing notification).
 */
class PreparedCountWordsTest {
    private val translations = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "translations/src") }.first { it.isDirectory }

    private fun strings(path: String): Map<String, String> =
        Regex("""<string name="([^"]+)"[^>]*>([^<]*)</string>""").findAll(File(translations, path).readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

    private val all = strings("commonMain/composeResources/values/strings.xml") + strings("androidMain/res/values/strings.xml")

    @Test fun `every prepared-audio count names audio parts - not sentences`() {
        val prepared = all.filterKeys { name ->
            listOf("reader_tts_prepared_", "reader_tts_queue_", "tts_chapter_preparation_notification_").any(name::startsWith)
        }
        val sentenceCounts = Regex("""(?i)sentences? %\d\${'$'}d|%\d\${'$'}d (of %\d\${'$'}d )?sentences""")
        assertEquals(emptyMap(), prepared.filterValues { sentenceCounts.containsMatchIn(it) }, "counted as sentences")
        val ofCounts = prepared.filterValues { Regex("""%\d\${'$'}d of %\d\${'$'}d""").containsMatchIn(it) && !it.endsWith(" MB") }
        assertTrue(ofCounts.size >= 18, "found ${ofCounts.keys}")
        assertEquals(emptyMap(), ofCounts.filterValues { !it.contains("audio part") && !it.contains("chapter") }, "a count that does not say what it counts (audio parts, or chapters of a Dropbox book)")
    }

    @Test fun `the reader's counter alone counts sentences`() {
        assertEquals("Sentence %1\$d of %2\$d", all["reader_audio_sentence_of"])
        assertEquals("3 of 12 audio parts", PreparationTaskWords.ENGLISH.progress(3, 12))
    }
}
