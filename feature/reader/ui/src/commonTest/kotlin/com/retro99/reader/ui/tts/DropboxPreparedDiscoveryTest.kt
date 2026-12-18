package com.retro99.reader.ui.tts

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DropboxPreparedDiscoveryTest {
    private val archive = TtsPreparedChapterArchive()
    private val book = DropboxPreparedLayout.bookKey("cd".repeat(32))
    private val heart = PreparedVoiceSettings("af_heart", "v1", 1f, 1f)
    private val george = PreparedVoiceSettings("bm_george", "v1", 1f, 1f)
    private val georgeFast = george.copy(rate = 1.5f)
    private val href1 = "ch1.xhtml"
    private val href2 = "ch2.xhtml"
    private val keys1 = listOf("One.", "Two.")
    private val keys2 = listOf("Three.", "Four.")
    private val other = listOf("Something else.")
    private val local = listOf(LocalChapterText(href1, chapterTextHash(keys1)), LocalChapterText(href2, chapterTextHash(keys2)))

    private class FakeListing : DropboxPreparedListing {
        var result: DropboxPreparedFolder? = null
        val files = mutableMapOf<String, DropboxListedFile>()
        val texts = mutableMapOf<String, ByteArray>()
        val unavailable = mutableSetOf<String>()
        var listedFolder: String? = null
        override suspend fun list(folder: String): DropboxPreparedFolder {
            listedFolder = folder
            return result ?: DropboxPreparedFolder.Found(files.values.toList())
        }
        override suspend fun readSidecar(path: String): DropboxSidecarRead =
            if (path in unavailable) DropboxSidecarRead.Unavailable
            else texts[path]?.let(DropboxSidecarRead::Read) ?: DropboxSidecarRead.Absent
    }

    /** Puts a chapter variant into the fake Dropbox: archive and (unless [withSidecar] is false) sidecar. */
    private fun FakeListing.put(
        href: String, keys: List<String>, settings: PreparedVoiceSettings, voice: String? = settings.voiceId,
        withArchive: Boolean = true, withSidecar: Boolean = true, size: Long = 1_000, sidecarSize: Long = size,
        version: Int = DROPBOX_SIDECAR_VERSION, nameSettings: PreparedVoiceSettings = settings,
    ) {
        val c = archive.chapterHash(href)
        val s = archive.settingsHash(nameSettings)
        if (withArchive) DropboxPreparedLayout.archivePath(book, c, s).let { files[it] = DropboxListedFile(it, size) }
        if (withSidecar) {
            val path = DropboxPreparedLayout.sidecarPath(book, c, s)
            files[path] = DropboxListedFile(path, 300)
            texts[path] = DropboxPreparedSidecar(version, chapterTextHash(keys), settings, voice, sidecarSize, "e".repeat(64)).encode()
        }
    }

    private suspend fun FakeListing.discover() = DropboxPreparedDiscovery(this, archive).discover(book, local)

    @Test fun `it lists the one book folder`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart) }
        listing.discover()
        assertEquals(DropboxPreparedLayout.bookFolder(book), listing.listedFolder)
    }

    @Test fun `chapters are grouped by voice and speed`() = runTest {
        val listing = FakeListing().apply {
            put(href1, keys1, heart); put(href2, keys2, heart)
            put(href1, keys1, george); put(href1, keys1, georgeFast)
        }
        val found = assertIs<DropboxPreparedOffer.Found>(listing.discover())
        assertEquals(3, found.voices.size)
        val byVoice = found.voices.associateBy { it.settings }
        assertEquals(listOf(href1, href2), byVoice.getValue(heart).chapters.map { it.chapterHref })
        assertEquals(listOf(href1), byVoice.getValue(george).chapters.map { it.chapterHref })
        assertEquals(listOf(href1), byVoice.getValue(georgeFast).chapters.map { it.chapterHref })
        assertEquals(2_000L, byVoice.getValue(heart).totalBytes)
        assertEquals(0, found.mismatched)
    }

    @Test fun `a chapter whose text differs is filtered out and counted`() = runTest {
        val listing = FakeListing().apply {
            put(href1, keys1, heart)
            put(href2, other, heart)
        }
        val found = assertIs<DropboxPreparedOffer.Found>(listing.discover())
        assertEquals(listOf(href1), found.voices.single().chapters.map { it.chapterHref })
        assertEquals(1, found.mismatched)
    }

    @Test fun `only mismatching chapters is no offer`() = runTest {
        val listing = FakeListing().apply { put(href1, other, heart) }
        assertEquals(DropboxPreparedOffer.None, listing.discover())
    }

    @Test fun `a chapter the book does not have is not offered`() = runTest {
        val listing = FakeListing().apply { put("other.xhtml", keys1, heart) }
        assertEquals(DropboxPreparedOffer.None, listing.discover())
    }

    @Test fun `a sidecar with a newer format version is ignored`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart, version = DROPBOX_SIDECAR_VERSION + 1) }
        assertEquals(DropboxPreparedOffer.None, listing.discover())
    }

    @Test fun `a sidecar without its archive is ignored`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart, withArchive = false) }
        assertEquals(DropboxPreparedOffer.None, listing.discover())
    }

    @Test fun `an archive without its sidecar is ignored`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart, withSidecar = false) }
        assertEquals(DropboxPreparedOffer.None, listing.discover())
    }

    @Test fun `an archive whose size differs from the sidecar is ignored`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart, size = 1_000, sidecarSize = 999) }
        assertEquals(DropboxPreparedOffer.None, listing.discover())
    }

    @Test fun `a sidecar filed under another settings hash is ignored`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart, nameSettings = george) }
        assertEquals(DropboxPreparedOffer.None, listing.discover())
    }

    @Test fun `an unreadable sidecar and stray files are ignored`() = runTest {
        val listing = FakeListing().apply {
            put(href1, keys1, heart)
            put(href2, keys2, heart)
            texts[DropboxPreparedLayout.sidecarPath(book, archive.chapterHash(href2), archive.settingsHash(heart))] = "junk".encodeToByteArray()
            files["/Parrot/Prepared audio/$book/book.json"] = DropboxListedFile("/Parrot/Prepared audio/$book/book.json", 10)
            files["/Parrot/Prepared audio/$book/readme.txt"] = DropboxListedFile("/Parrot/Prepared audio/$book/readme.txt", 10)
        }
        val found = assertIs<DropboxPreparedOffer.Found>(listing.discover())
        assertEquals(listOf(href1), found.voices.single().chapters.map { it.chapterHref })
    }

    @Test fun `an absent folder is none and an unavailable listing is not none`() = runTest {
        val absent = FakeListing().apply { result = DropboxPreparedFolder.Absent }
        assertEquals(DropboxPreparedOffer.None, absent.discover())
        val down = FakeListing().apply { result = DropboxPreparedFolder.Unavailable }
        assertEquals(DropboxPreparedOffer.Unavailable, down.discover())
        assertTrue(DropboxPreparedOffer.Unavailable != DropboxPreparedOffer.None)
    }

    @Test fun `a chapter that matches in one voice is not counted as mismatched for another`() = runTest {
        val listing = FakeListing().apply {
            put(href1, keys1, heart)
            put(href1, other, george)
        }
        assertEquals(0, assertIs<DropboxPreparedOffer.Found>(listing.discover()).mismatched)
    }

    @Test fun `the same text in two voices and speeds matches as separate voices`() = runTest {
        // Playback keys carry the voice; the text identity must not.
        val listing = FakeListing().apply { put(href1, keys1, heart); put(href1, keys1, georgeFast) }
        val found = assertIs<DropboxPreparedOffer.Found>(listing.discover())
        assertEquals(setOf(heart, georgeFast), found.voices.map { it.settings }.toSet())
        assertEquals(0, found.mismatched)
    }

    @Test fun `a failed sidecar read after a good listing is unavailable not none`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart) }
        listing.unavailable += DropboxPreparedLayout.sidecarPath(book, archive.chapterHash(href1), archive.settingsHash(heart))
        assertEquals(DropboxPreparedOffer.Unavailable, listing.discover())
    }

    @Test fun `a failed read next to a match still offers what matched`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart); put(href2, keys2, heart) }
        listing.unavailable += DropboxPreparedLayout.sidecarPath(book, archive.chapterHash(href2), archive.settingsHash(heart))
        val found = assertIs<DropboxPreparedOffer.Found>(listing.discover())
        assertEquals(listOf(href1), found.voices.single().chapters.map { it.chapterHref })
    }

    @Test fun `a listing in lower case still matches`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart) }
        val lowered = listing.files.values.map { DropboxListedFile(it.path.lowercase(), it.size) }
        listing.files.clear(); lowered.forEach { listing.files[it.path] = it }
        // Pairs, not map entries: on Kotlin/Native an entry read after its map changed throws ConcurrentModificationException.
        listing.texts.toList().forEach { (key, value) -> listing.texts.remove(key); listing.texts[key.lowercase()] = value }
        assertIs<DropboxPreparedOffer.Found>(listing.discover())
    }

    @Test fun `a partial result says it is incomplete and a full one does not`() = runTest {
        val listing = FakeListing().apply { put(href1, keys1, heart); put(href2, keys2, heart) }
        assertEquals(false, assertIs<DropboxPreparedOffer.Found>(listing.discover()).incomplete)
        listing.unavailable += DropboxPreparedLayout.sidecarPath(book, archive.chapterHash(href2), archive.settingsHash(heart))
        assertEquals(true, assertIs<DropboxPreparedOffer.Found>(listing.discover()).incomplete)
    }

    @Test fun `another books sidecar in the listing is not used`() = runTest {
        val otherBook = DropboxPreparedLayout.bookKey("ab".repeat(32))
        val listing = FakeListing().apply { put(href1, keys1, heart, withSidecar = false) }
        val c = archive.chapterHash(href1)
        val s = archive.settingsHash(heart)
        val foreign = DropboxPreparedLayout.sidecarPath(otherBook, c, s)
        listing.files[foreign] = DropboxListedFile(foreign, 300)
        listing.texts[foreign] = DropboxPreparedSidecar(DROPBOX_SIDECAR_VERSION, chapterTextHash(keys1), heart, "af_heart", 1_000, "e".repeat(64)).encode()
        assertEquals(DropboxPreparedOffer.None, listing.discover())
    }
}
