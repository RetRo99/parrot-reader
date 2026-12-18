package com.retro99.books.data.audio

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioTagsTest {

    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4, 5)

    @Test
    fun `an mp3 gives title album artists narrator series track and disc from its ID3 tag`() = runTest {
        // Given
        val file = id3(
            "TIT2" to "Chapter 3", "TALB" to "The Story of Pocahontas", "TPE1" to "Reader One", "TPE2" to "Charles Dudley Warner",
            "TCOM" to "A Narrator", "TRCK" to "3/12", "TPOS" to "2/2",
            raw = listOf(txxx("SERIES", "Colonial Tales"), txxx("SERIES-PART", "4"), apic(jpeg)),
        )

        // When
        val tags = readAudioTags(BytesSource(file))

        // Then
        assertEquals("Chapter 3", tags.title)
        assertEquals("The Story of Pocahontas", tags.album)
        assertEquals("Reader One", tags.artist)
        assertEquals("Charles Dudley Warner", tags.albumArtist)
        assertEquals("A Narrator", tags.composer)
        assertEquals("A Narrator", tags.narratorOrComposer)
        assertEquals(3, tags.track)
        assertEquals(12, tags.trackTotal)
        assertEquals(2, tags.disc)
        assertEquals("Colonial Tales", tags.series)
        assertEquals("4", tags.seriesPart)
        assertContentEquals(jpeg, tags.cover)
    }

    @Test
    fun `a track written as Track 1 of 12 reads as track 1 of 12`() = runTest {
        assertEquals(1 to 12, readAudioTags(BytesSource(id3("TRCK" to "Track 1 of 12"))).let { it.track to it.trackTotal })
    }

    @Test
    fun `the narrator tag wins over the composer`() = runTest {
        val tags = readAudioTags(BytesSource(id3("TCOM" to "Composer", raw = listOf(txxx("NARRATOR", "The Reader")))))
        assertEquals("The Reader", tags.narratorOrComposer)
    }

    @Test
    fun `an ID3v2 point 4 tag with synchsafe frame sizes reads the same`() = runTest {
        val tags = readAudioTags(BytesSource(id3("TIT2" to "Title", "TALB" to "Album", version = 4)))
        assertEquals("Title" to "Album", tags.title to tags.album)
    }

    @Test
    fun `a file with no tag gives empty tags and a damaged tag does not throw`() = runTest {
        assertEquals(AudioTags(), readAudioTags(BytesSource(ByteArray(100) { 0x11 })))
        val damaged = id3("TIT2" to "A title").copyOf(20)
        assertNull(readAudioTags(BytesSource(damaged)).title)
        assertEquals(AudioTags(), readAudioTags(BytesSource(ByteArray(0))))
    }

    @Test
    fun `an m4b reads its tags from a moov after a large mdat`() = runTest {
        // Given
        val file = mp4(
            mp4Text("©nam", "The Whole Book"), mp4Text("©alb", "The Album"), mp4Text("©ART", "Author Name"),
            mp4Text("aART", "Album Author"), mp4Text("©wrt", "Composer Name"), mp4Text("©nrt", "Narrator Name"),
            mp4Text("©mvn", "A Series"), mp4Text("©mvi", "2"), mp4Pair("trkn", 5, 9), mp4Pair("disk", 2, 3),
            mp4Cover(jpeg), mp4Free("SERIES-PART", "7"), mdat = 200_000,
        )

        // When
        val tags = readAudioTags(BytesSource(file))

        // Then
        assertEquals("The Whole Book", tags.title)
        assertEquals("The Album", tags.album)
        assertEquals("Author Name", tags.artist)
        assertEquals("Album Author", tags.albumArtist)
        assertEquals("Narrator Name", tags.narrator)
        assertEquals("A Series", tags.series)
        assertEquals("2", tags.seriesPart)
        assertEquals(5, tags.track)
        assertEquals(9, tags.trackTotal)
        assertEquals(2, tags.disc)
        assertContentEquals(jpeg, tags.cover)
    }

    @Test
    fun `an mp4 reads only the head and the moov and never the audio`() = runTest {
        // Given a source that fails the test if it is asked for the whole mdat
        val file = mp4(mp4Text("©nam", "Big"), mdat = 3_000_000)
        val source = object : RangeSource {
            override val size = file.size.toLong()
            var largest = 0
            override suspend fun read(offset: Long, length: Int): ByteArray {
                largest = maxOf(largest, length)
                return BytesSource(file).read(offset, length)
            }
        }

        // When
        val tags = readAudioTags(source)

        // Then
        assertEquals("Big", tags.title)
        assertEquals(true, source.largest < 1_000_000, "asked for ${source.largest} bytes")
    }

    @Test
    fun `flac and opus comments give title album series and track`() = runTest {
        val flac = readAudioTags(BytesSource(flac("TITLE=Part 2", "ALBUM=Book", "ARTIST=Writer", "TRACKNUMBER=2/10", "DISCNUMBER=1", "SERIES=Saga", picture = jpeg)))
        assertEquals(listOf<Any?>("Part 2", "Book", "Writer", 2, 10, 1, "Saga"), listOf(flac.title, flac.album, flac.artist, flac.track, flac.trackTotal, flac.disc, flac.series))
        assertContentEquals(jpeg, flac.cover)
        val opus = readAudioTags(BytesSource(opus("TITLE=Opus One", "ALBUM=Opus Book", "NARRATOR=Voice")))
        assertEquals(listOf<Any?>("Opus One", "Opus Book", "Voice"), listOf(opus.title, opus.album, opus.narrator))
    }
}
