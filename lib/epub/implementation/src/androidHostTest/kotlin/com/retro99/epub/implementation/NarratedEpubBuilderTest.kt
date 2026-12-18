package com.retro99.epub.implementation

import com.github.michaelbull.result.get
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.epub.api.isNarratedEpub
import com.retro99.epub.implementation.di.EpubModule
import com.retro99.epub.implementation.narration.NarrationTrack
import com.retro99.epub.implementation.narration.UnitTime
import com.retro99.epub.implementation.narration.buildNarratedEpub
import com.retro99.epub.implementation.narration.narrationBookLanguage
import com.retro99.epub.implementation.narration.narrationBookWords
import com.retro99.epub.implementation.narration.testSplit
import com.retro99.epub.implementation.smil.SmilClockParser
import com.retro99.epub.implementation.smil.SmilParser
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NarratedEpubBuilderTest {

    private val directory: File = Files.createTempDirectory("narrated-build").toFile()
    private val reader = ReadaloudTimingReaderImpl(
        smilParser = SmilParser(
            xml = EpubModule().provideXml(),
            clockParser = SmilClockParser(RecordingAnalytics()),
            analytics = RecordingAnalytics(),
        ),
        analytics = RecordingAnalytics(),
    )

    @AfterTest
    fun tearDown() {
        directory.deleteRecursively()
    }

    private val chapter1 = """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>One</title></head><body><p>First &amp; best. Second one.</p></body></html>"""
    private val chapter2 = """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Third here. Fourth there.</p></body></html>"""

    private fun plainEpub(language: String? = null): File {
        val file = File(directory, "plain.epub")
        ZipOutputStream(file.outputStream()).use { out ->
            fun stored(name: String, bytes: ByteArray) {
                val crc = java.util.zip.CRC32().apply { update(bytes) }
                out.putNextEntry(ZipEntry(name).apply { method = ZipEntry.STORED; size = bytes.size.toLong(); compressedSize = size; this.crc = crc.value })
                out.write(bytes)
                out.closeEntry()
            }
            fun deflated(name: String, text: String) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray())
                out.closeEntry()
            }
            stored("mimetype", "application/epub+zip".toByteArray())
            deflated("META-INF/container.xml", """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            deflated(
                "OEBPS/content.opf",
                """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">x</dc:identifier><dc:title>T</dc:title>${language?.let { "<dc:language>$it</dc:language>" } ?: ""}</metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="c1" href="text/chapter%201.xhtml" media-type="application/xhtml+xml"/><item id="c2" href="text/c2.xhtml" media-type="application/xhtml+xml"/></manifest>
<spine><itemref idref="nav" linear="no"/><itemref idref="c1"/><itemref idref="c2"/></spine></package>""",
            )
            deflated("OEBPS/nav.xhtml", "<html><body><nav>Contents. Here.</nav></body></html>")
            deflated("OEBPS/text/chapter 1.xhtml", chapter1)
            deflated("OEBPS/text/c2.xhtml", chapter2)
        }
        return file
    }

    private fun tracks() = listOf(
        NarrationTrack(File(directory, "01.mp3").apply { writeBytes(ByteArray(1000) { it.toByte() }) }, "audio/01.mp3", "audio/mpeg", 10_000),
        NarrationTrack(File(directory, "02.mp3").apply { writeBytes(ByteArray(1000) { 3 }) }, "audio/02.mp3", "audio/mpeg", 8_000),
    )

    /** Units one second apart in track 0; the second unit of chapter 2 is untimed. */
    private val fakeTiming: (List<List<com.retro99.epub.implementation.narration.NarrationUnit>>) -> List<List<UnitTime?>> = { chapters ->
        var t = 0L
        chapters.mapIndexed { c, units ->
            units.mapIndexed { u, _ ->
                if (c == 1 && u == 1) null else UnitTime(0, t, t + 1000).also { t += 1000 }
            }
        }
    }

    @Test
    fun `built book reads back with clips fragments and offsets`() = runTest {
        val output = File(directory, "out.epub")
        val result = buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, fakeTiming)

        assertEquals(4, result.unitsTotal)
        assertEquals(3, result.unitsTimed)
        val timing = assertNotNull(reader.readTiming(output.path).get())
        assertEquals(
            listOf("pa-1", "pa-2", "pa-3"),
            timing.clips.map { it.fragmentId },
        )
        assertEquals(listOf("OEBPS/text/chapter 1.xhtml", "OEBPS/text/chapter 1.xhtml", "OEBPS/text/c2.xhtml"), timing.clips.map { it.textHref })
        assertEquals(setOf("OEBPS/audio/01.mp3"), timing.clips.map { it.audioSrc }.toSet())
        assertEquals(listOf(0L, 1000L, 2000L), timing.clips.map { it.clipBeginMs })
        // the last clip of the track runs to the end of the track
        assertEquals(listOf(1000L, 2000L, 10_000L), timing.clips.map { it.clipEndMs })
        assertEquals(mapOf("OEBPS/audio/01.mp3" to 0L), timing.audioFileOffsetsMs)
        assertEquals(10_000L, timing.totalDurationMs)
    }

    @Test
    fun `package is narrated and archive layout is valid`() {
        val output = File(directory, "out.epub")
        buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, fakeTiming)

        ZipFile(output).use { zip ->
            val names = zip.entries().toList()
            assertEquals("mimetype", names.first().name)
            assertEquals(ZipEntry.STORED, names.first().method)
            assertEquals("application/epub+zip", zip.getInputStream(names.first()).readBytes().decodeToString())
            listOf("OEBPS/audio/01.mp3", "OEBPS/audio/02.mp3").forEach { name ->
                assertEquals(ZipEntry.STORED, zip.getEntry(name).method, name)
                assertEquals(1000L, zip.getEntry(name).size)
            }
            assertTrue(names.map { it.name }.toSet().size == names.size, "no duplicate entries")
            val pkg = EpubPackage.parse(zip.getInputStream(zip.getEntry("OEBPS/content.opf")).readBytes().decodeToString(), "OEBPS/content.opf")
            assertTrue(
                isNarratedEpub(
                    pkg.mediaDurationText?.let { 1.0 },
                    pkg.items.map { it.mediaType },
                    pkg.items.map { it.path },
                ),
            )
            assertEquals("pa-smil-1", pkg.manifest["c1"]?.mediaOverlayId)
            assertEquals("pa-smil-2", pkg.manifest["c2"]?.mediaOverlayId)
            assertEquals(null, pkg.manifest["nav"]?.mediaOverlayId)
        }
    }

    @Test
    fun `chapter text with spans stripped equals the original and the nav is untouched`() {
        val output = File(directory, "out.epub")
        buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, fakeTiming)

        ZipFile(output).use { zip ->
            fun read(name: String) = zip.getInputStream(zip.getEntry(name)).readBytes().decodeToString()
            fun strip(s: String) = s.replace(Regex("""<span id="pa-\d+">"""), "").replace("</span>", "")
            assertTrue("""<span id="pa-1">First &amp; best.</span>""" in read("OEBPS/text/chapter 1.xhtml"))
            assertEquals(chapter1, strip(read("OEBPS/text/chapter 1.xhtml")))
            assertEquals(chapter2, strip(read("OEBPS/text/c2.xhtml")))
            assertEquals("<html><body><nav>Contents. Here.</nav></body></html>", read("OEBPS/nav.xhtml"))
        }
    }

    @Test
    fun `a chapter with no timed unit keeps its text and gets no overlay`() {
        val output = File(directory, "out.epub")
        val result = buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, timing = { chapters ->
            chapters.mapIndexed { c, units -> units.map { if (c == 0) UnitTime(1, 0, 500) else null } }
        })
        assertEquals(listOf(2, 0), result.chapters.map { it.timed })
        ZipFile(output).use { zip ->
            assertEquals(chapter2, zip.getInputStream(zip.getEntry("OEBPS/text/c2.xhtml")).readBytes().decodeToString())
            assertEquals(null, zip.getEntry("OEBPS/smil/pa-2.smil"))
        }
    }

    @Test
    fun `a title given to the build is the narrated book's dc title`() {
        val output = File(directory, "titled.epub")
        buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, fakeTiming, title = "T (narrated)")
        val opf = ZipFile(output).use { it.getInputStream(it.getEntry("OEBPS/content.opf")).readBytes().decodeToString() }
        assertTrue("<dc:title>T (narrated)</dc:title>" in opf, opf)
        val plain = File(directory, "untitled.epub")
        buildNarratedEpub(plainEpub(), plain, tracks(), ::testSplit, fakeTiming)
        assertTrue("<dc:title>T</dc:title>" in ZipFile(plain).use { it.getInputStream(it.getEntry("OEBPS/content.opf")).readBytes().decodeToString() })
    }

    @Test
    fun `book words are the reading order text split on whitespace with entities decoded and the nav left out`() {
        assertEquals(listOf("First", "&", "best.", "Second", "one.", "Third", "here.", "Fourth", "there."), narrationBookWords(plainEpub(), ::testSplit))
    }

    @Test
    fun `the book language is the first dc language or null`() {
        assertEquals("en-GB", narrationBookLanguage(plainEpub("en-GB")))
        assertEquals(null, narrationBookLanguage(plainEpub()))
    }

    @Test
    fun `a write that fails midway leaves no output and no temp file`() {
        val output = File(directory, "failed.epub")
        val before = directory.list().orEmpty().toSet()
        val failing = { file: File ->
            val real = file.outputStream()
            object : java.io.OutputStream() {
                var written = 0
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    written += len
                    if (written > 1500) throw java.io.IOException("No space left on device")
                    real.write(b, off, len)
                }
                override fun close() = real.close()
            }
        }
        val tracks = tracks()
        val error = runCatching { buildNarratedEpub(plainEpub(), output, tracks, ::testSplit, fakeTiming, openOutput = failing) }.exceptionOrNull()
        assertTrue(error is java.io.IOException, "the failure comes out: $error")
        assertEquals(false, output.exists())
        assertEquals(before + setOf("plain.epub", "01.mp3", "02.mp3"), directory.list().orEmpty().toSet(), "no .tmp left")
    }

    @Test
    fun `a failure after a good earlier build leaves the earlier output alone`() {
        val output = File(directory, "kept.epub")
        buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, fakeTiming)
        val good = output.readBytes()
        val error = runCatching { buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, fakeTiming, openOutput = { throw java.io.IOException("No space left on device") }) }.exceptionOrNull()
        assertTrue(error is java.io.IOException)
        assertTrue(good.contentEquals(output.readBytes()))
        assertEquals(false, File(output.path + ".tmp").exists())
    }

    @Test
    fun `a move that fails leaves the earlier output in place`() {
        val output = File(directory, "kept2.epub")
        buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, fakeTiming)
        val good = output.readBytes()
        val error = runCatching {
            buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, fakeTiming, move = { _, _ -> throw java.io.IOException("rename failed") })
        }.exceptionOrNull()
        assertTrue(error is java.io.IOException)
        assertTrue(output.exists(), "the old output survives a failed move")
        assertTrue(good.contentEquals(output.readBytes()))
        assertEquals(false, File(output.path + ".tmp").exists())
    }

    @Test
    fun `a sentence read across two files has a clip in each with the same text fragment`() = runTest {
        val output = File(directory, "split.epub")
        val result = buildNarratedEpub(plainEpub(), output, tracks(), ::testSplit, timing = { chapters ->
            chapters.mapIndexed { c, units ->
                units.mapIndexed { u, _ ->
                    when {
                        c == 0 && u == 0 -> UnitTime(0, 7_000, 10_000, tail = UnitTime(1, 0, 3_000))
                        c == 0 && u == 1 -> UnitTime(1, 3_000, 8_000)
                        else -> null
                    }
                }
            }
        })
        assertEquals(2, result.unitsTimed)
        val timing = assertNotNull(reader.readTiming(output.path).get())
        assertEquals(listOf("pa-1", "pa-1", "pa-2"), timing.clips.map { it.fragmentId })
        assertEquals(listOf("OEBPS/audio/01.mp3", "OEBPS/audio/02.mp3", "OEBPS/audio/02.mp3"), timing.clips.map { it.audioSrc })
        assertEquals(listOf(7_000L, 0L, 3_000L), timing.clips.map { it.clipBeginMs })
        assertEquals(listOf(10_000L, 3_000L, 8_000L), timing.clips.map { it.clipEndMs })
        val smil = ZipFile(output).use { it.getInputStream(it.getEntry("OEBPS/smil/pa-1.smil")).readBytes().decodeToString() }
        assertEquals(2, Regex("""text src="[^"]*#pa-1"""").findAll(smil).count(), smil)
    }
}
