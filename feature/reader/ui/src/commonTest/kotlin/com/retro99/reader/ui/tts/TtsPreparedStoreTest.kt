package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.FileSystem
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class TtsPreparedStoreTest {
    private val root = createTestDirectory("prepared-store")
    private val source = (root.parent!! / (root.name + "-source.wav")).apply { writeBytes(ByteArray(2_000) { 1 }) }
    private var clock = 1_000_000L
    private val store = testPreparedStore(root, { clock })
    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val settings = PreparedVoiceSettings("system", null, 1f, 1f)
    private val key = TtsAudioCacheStore(root).key("system", null, 1f, 1f, "A sentence.")
    private val second = TtsAudioCacheStore(root).key("system", null, 1f, 1f, "Another sentence.")

    @AfterTest fun cleanup() { root.deleteRecursively(); source.deleteQuietly() }

    @Test fun `partial resume and completion persist with duration and privacy safe names`() {
        store.begin(id, settings, listOf(key, second))
        store.add(id, key, source, 500)
        assertEquals(PreparedChapterState.Partial(1, 2), store.state(id, settings))
        val resumed = testPreparedStore(root, { clock })
        resumed.begin(id, settings, listOf(key, second))
        assertEquals(500L, assertNotNull(resumed.lookup(key)).durationMs)
        assertEquals(PreparedChapterState.Partial(1, 2), resumed.state(id, settings))
        resumed.add(id, second, source, 750)
        resumed.markComplete(id)
        assertEquals(PreparedChapterState.Ready(4_000), resumed.state(id, settings))
        val manifest = (resumed.chapterDirectory(id) / "manifest.json").readText()
        assertFalse(manifest.contains("A sentence."))
        assertFalse(manifest.contains("Another sentence."))
        assertTrue(systemFileSystem.listRecursively(root).filter { it.isFile() }.all { it.name == "manifest.json" || it.name.matches(Regex("[a-f0-9]{64}\\.m4a")) })
    }

    @Test fun `a live save keeps the encoder and priming`() {
        store.begin(id, settings, listOf(key))
        assertTrue(store.addLiveEncoded(id, key, PreparedAudioEncoding.Success(source, 500, "c2.android.aac.encoder", 85_333L), null, id.chapterHref))
        val saved = assertNotNull(store.findAudio(id, key))
        assertEquals("c2.android.aac.encoder", saved.encoder)
        assertEquals(85_333L, saved.primingUs)
    }

    @Test fun `the keys that have audio are read in one go and only those`() {
        assertEquals(emptySet(), store.preparedKeys(id))
        store.begin(id, settings, listOf(key, second))
        assertEquals(emptySet(), store.preparedKeys(id))

        store.add(id, key, source, 1_000)

        assertEquals(setOf(key), store.preparedKeys(id))
    }

    @Test fun `automatic provenance persists outside the chapter and can be cleared by manual preparation`() {
        store.begin(id, settings, listOf(key))
        store.add(id, key, source, 500)
        store.markComplete(id)
        store.markPreparedAutomatically(id)

        val reopened = testPreparedStore(root, { clock })
        assertTrue(reopened.isPreparedAutomatically(id))
        reopened.clearAutomaticProvenance(id)
        assertFalse(reopened.isPreparedAutomatically(id))
        assertEquals(PreparedChapterState.Ready(2_000), reopened.state(id, settings))
    }

    @Test fun `charging provenance and completion time persist beside automatic audio`() {
        store.beginAutomatic(id, settings, listOf(key), distanceFromCheckpoint = 2, whileCharging = true)
        store.add(id, key, source, 500)
        store.markComplete(id)
        clock += 5_000
        store.markPreparedAutomatically(id, distance = 2, whileCharging = true)

        val reopened = testPreparedStore(root, { clock })
        assertTrue(reopened.isPreparedWhileCharging(id))
        assertEquals(clock, reopened.automaticCompletionTimeMs(id))
        assertEquals(2, reopened.automaticDistance(id))
    }

    @Test fun `automatic work resumes a manual partial without making it evictable`() {
        store.begin(id, settings, listOf(key, second))
        store.add(id, key, source, 500)
        store.beginAutomatic(id, settings, listOf(key, second), distanceFromCheckpoint = 4, whileCharging = true)

        assertTrue(store.addAutomatically(id, second, source, 500, null, "current.xhtml"))
        store.markComplete(id)
        store.markWhileChargingComplete(id, distanceFromCheckpoint = 4)

        assertFalse(store.isPreparedAutomatically(id))
        assertTrue(store.isPreparedWhileCharging(id))
        assertTrue(store.automaticSize() > 0L)
        val breakdown = store.storageBreakdown()
        assertEquals(breakdown.totalBytes, breakdown.manualBytes + breakdown.automaticBytes)
    }

    @Test fun `clearing automatic provenance keeps prepared audio`() {
        store.begin(id, settings, listOf(key))
        store.clearAutomaticProvenance(id)
        store.add(id, key, source, 500)
        store.markComplete(id)
        store.markPreparedAutomatically(id)

        store.begin(id, settings, listOf(key))

        assertFalse(store.isPreparedAutomatically(id))
        assertNotNull(store.lookup(key))
        assertEquals(PreparedChapterState.Ready(2_000), store.state(id, settings))
    }

    @Test fun `cloud install clears automatic provenance`() {
        store.begin(id, settings, listOf(key))
        store.add(id, key, source, 500)
        store.markComplete(id)
        store.markPreparedAutomatically(id)
        val staged = (root.parent!! / "cloud-install-${kotlin.random.Random.nextLong().toULong()}").also { systemFileSystem.createDirectories(it) }
        val manifest = PreparedChapterManifest(
            bookId = id.bookId,
            serverId = id.serverId,
            chapterHref = id.chapterHref,
            voiceId = settings.voiceId,
            modelVersion = settings.modelVersion,
            rate = settings.rate,
            pitch = settings.pitch,
            createdTimeMs = clock,
            sentences = listOf(PreparedSentenceEntry(key, 500, source.length())),
            complete = true,
            totalBytes = source.length(),
        )
        (staged / "$key.$PREPARED_AUDIO_EXTENSION").writeBytes(source.readBytes())
        (staged / "manifest.json").writeText(Json { encodeDefaults = true }.encodeToString(manifest))

        store.installVerified(id, settings, listOf(key), manifest, staged)

        assertFalse(store.isPreparedAutomatically(id))
        assertEquals(PreparedChapterState.Ready(source.length()), store.state(id, settings))
    }

    @Test fun `voice model rate and pitch changes show the old settings without destroying audio`() {
        store.begin(id, settings, listOf(key)); store.add(id, key, source, 500); store.markComplete(id)
        for (other in listOf(settings.copy(voiceId = "other"), settings.copy(modelVersion = "v2"), settings.copy(rate = 1.1f), settings.copy(pitch = 1.2f))) {
            assertEquals(PreparedChapterState.OtherSettings(settings, true, 1, 1), store.state(id, other))
            assertNotNull(store.lookup(key))
        }
    }

    @Test fun `atomic file publication failure leaves valid partial manifest and no half audio`() {
        store.begin(id, settings, listOf(key))
        val failing = testPreparedStore(root, { clock }, publish = { staging, destination ->
            assertTrue(staging.name.endsWith(".part")); assertEquals(2_000L, staging.length())
            assertFalse(destination.exists()); throw IllegalStateException("injected crash before rename")
        })
        assertFailsWith<IllegalStateException> { failing.add(id, key, source, 500) }
        assertEquals(PreparedChapterState.Partial(0, 1), store.state(id, settings))
        assertNull(store.lookup(key))
        assertEquals(listOf("manifest.json"), store.chapterDirectory(id).listNames().toList())
    }

    @Test fun `corrupt and unknown manifests are not prepared and are cleaned without crashing`() {
        for (content in listOf("not JSON", Json.encodeToString(manifest().copy(formatVersion = 999)))) {
            val directory = store.chapterDirectory(id).apply { mkdirs() }
            (directory / "manifest.json").writeText(content)
            (directory / "$key.m4a").writeBytes(byteArrayOf(1))
            assertEquals(PreparedChapterState.NotPrepared, store.state(id, settings))
            assertFalse(directory.exists())
        }
    }

    @Test fun `a manifest missing its required version is rejected rather than assumed current`() {
        val directory = store.chapterDirectory(id).apply { mkdirs() }
        val json = Json { encodeDefaults = true }.encodeToString(manifest())
        (directory / "manifest.json").writeText(json.replace("\"formatVersion\":$PREPARED_MANIFEST_VERSION,", ""))
        assertEquals(PreparedChapterState.NotPrepared, store.state(id, settings))
        assertFalse(directory.exists())
    }

    @Test fun `a chapter prepared under format version 2 chopped AAC RA-18 counts as not prepared`() {
        store.begin(id, settings, listOf(key))
        store.add(id, key, source, 500)
        store.markComplete(id)
        val directory = store.chapterDirectory(id)
        val manifest = directory / "manifest.json"
        manifest.writeText(manifest.readText().replace(Regex("\"formatVersion\":\\d+"), "\"formatVersion\":2"))
        assertEquals(PreparedChapterState.NotPrepared, testPreparedStore(root, { clock }).state(id, settings))
        assertFalse(directory.exists())
    }

    @Test fun `unlisted and staging files are removed but partial entries survive restart`() {
        store.begin(id, settings, listOf(key, second)); store.add(id, key, source, 500)
        val directory = store.chapterDirectory(id)
        (directory / "unlisted.m4a").writeText("orphan")
        (directory / "interrupted.part").writeText("half")
        assertEquals(PreparedChapterState.Partial(1, 2), testPreparedStore(root).state(id, settings))
        assertEquals(setOf("manifest.json", "$key.m4a"), directory.listNames().toSet())
    }

    @Test fun `missing or truncated listed audio cannot be served or remain complete`() {
        store.begin(id, settings, listOf(key)); store.add(id, key, source, 500); store.markComplete(id)
        (store.chapterDirectory(id) / "$key.m4a").writeText("short")
        assertNull(store.lookup(key))
        assertEquals(PreparedChapterState.Partial(0, 1), store.state(id, settings))
    }

    @Test fun `cold lookup rejects a linked clip and keeps the valid copy of its key`() {
        val otherChapter = id.copy(chapterHref = "other.xhtml")
        for (chapter in listOf(id, otherChapter)) {
            store.begin(chapter, settings, listOf(key))
            val encoded = PreparedAudioEncoding.Success(source, 500, "encoder", 25_000L)
            assertTrue(store.addLiveEncoded(chapter, key, encoded, null, chapter.chapterHref))
        }
        val linked = store.chapterDirectory(id) / "$key.m4a"
        systemFileSystem.delete(linked)
        systemFileSystem.createSymlink(linked, source)

        val reopened = testPreparedStore(root)
        val audio = assertNotNull(reopened.lookup(key, markUsed = false))

        assertEquals(store.chapterDirectory(otherChapter) / "$key.m4a", audio.file)
        assertEquals(500L, audio.durationMs)
        assertEquals("encoder", audio.encoder)
        assertEquals(25_000L, audio.primingUs)
        assertFalse(linked.exists())
        assertTrue(source.isFile())
        assertEquals(2_000L, source.length())
    }

    @Test fun `prepared keys use exactly 64 lowercase ASCII hex digits`() {
        val valid = "0123456789abcdef".repeat(4)
        assertTrue(isPreparedSentenceKey(valid))
        for (invalid in listOf(valid.drop(1), "$valid\n", valid.uppercase(), "é${valid.drop(1)}", "/${valid.drop(1)}")) {
            assertFalse(isPreparedSentenceKey(invalid))
        }
    }

    @Test fun `hostile identifiers and sentence keys never escape root`() {
        val hostile = PreparedChapterId("../../outside", "../server", "/absolute/../../outside")
        store.begin(hostile, settings, listOf(key))
        store.add(hostile, key, source, 500)
        assertTrue(store.chapterDirectory(hostile).canonicalOrMissing().toString().startsWith(root.canonicalOrMissing().toString() + Path.DIRECTORY_SEPARATOR))
        assertFailsWith<IllegalArgumentException> { store.begin(id, settings, listOf("../escape")) }
        assertFailsWith<IllegalArgumentException> { store.add(hostile, "../escape", source, 500) }
        assertNull(store.lookup("../escape"))
    }

    @Test fun `symlink chapter directory is refused without altering the outside target`() {
        val outside = createTestDirectory("prepared-outside")
        try {
            val folder = store.chapterDirectory(id)
            folder.parent!!.mkdirs()
            systemFileSystem.createSymlink(folder, outside)
            assertFailsWith<IllegalArgumentException> { store.begin(id, settings, listOf(key)) }
            assertTrue(outside.listFiles()!!.isEmpty())
        } finally { outside.deleteRecursively() }
    }

    @Test fun `legacy unmarked chapters stay protected from automatic eviction`() {
        val oldest = id.copy(chapterHref = "oldest")
        val active = id.copy(chapterHref = "active")
        val recent = id.copy(chapterHref = "recent")
        val partial = id.copy(chapterHref = "partial")
        for (chapter in listOf(oldest, id, active, recent, partial)) {
            store.begin(chapter, settings, listOf(key)); store.add(chapter, key, source, 500)
            if (chapter != partial) store.markComplete(chapter)
            clock += 1_000
        }
        // The lookup touches every chapter containing this key, so use a distinct recent key.
        val recentKey = "a".repeat(64)
        store.begin(recent, settings, listOf(recentKey)); store.add(recent, recentKey, source, 500); store.markComplete(recent)
        clock += 600_001
        store.lookup(recentKey)
        val before = store.totalSize()
        store.enforceLimit(active, before - 1)
        assertIs<PreparedChapterState.Ready>(store.state(oldest, settings))
        assertIs<PreparedChapterState.Ready>(store.state(id, settings))
        store.enforceLimit(active, 0)
        assertIs<PreparedChapterState.Ready>(store.state(active, settings))
        assertIs<PreparedChapterState.Ready>(store.state(recent, settings))
        assertIs<PreparedChapterState.Partial>(store.state(partial, settings))
    }

    @Test fun `delete chapter and all update total including manifest bytes`() {
        store.begin(id, settings, listOf(key)); store.add(id, key, source, 500)
        assertTrue(store.totalSize() > 2_000)
        store.delete(id)
        assertEquals(0L, store.totalSize())
        store.begin(id, settings, listOf(key)); store.add(id, key, source, 500)
        store.deleteAll()
        assertEquals(0L, store.totalSize())
        assertNull(store.lookup(key))
    }

    @Test fun `completion refuses missing entries and repeated keys count positions but store bytes once`() {
        store.begin(id, settings, listOf(key, key, second))
        store.add(id, key, source, 500)
        assertEquals(PreparedChapterState.Partial(2, 3), store.state(id, settings))
        assertFailsWith<IllegalStateException> { store.markComplete(id) }
        store.add(id, second, source, 500); store.markComplete(id)
        assertEquals(PreparedChapterState.Ready(4_000), store.state(id, settings))
    }

    @Test fun `complete chapters are listed with the identity and settings the sweep needs`() {
        // Given: one finished chapter, and one still being prepared.
        store.begin(id, settings, listOf(key, second))
        store.add(id, key, source, 500)
        store.add(id, second, source, 750)
        store.markComplete(id)
        clock += 1_000
        val other = PreparedChapterId("other-book", null, "two.xhtml")
        val otherSettings = PreparedVoiceSettings("other-voice", "v2", 1.25f, 0.9f)
        store.begin(other, otherSettings, listOf(key))
        store.add(other, key, source, 500)
        store.markComplete(other)
        val unfinished = PreparedChapterId("book", "server", "three.xhtml")
        store.begin(unfinished, settings, listOf(key, second))
        store.add(unfinished, key, source, 500)

        // When
        val listed = store.completeChapters()

        // Then: the hashed folder names cannot be read backwards, so the
        // identity has to come out of the manifests, and it does.
        assertEquals(listOf(id, other), listed.map { it.id })
        assertEquals(listOf(settings, otherSettings), listed.map { it.settings })
        assertEquals(store.chapterDirectory(id), listed.first().folder)
        assertEquals(4_000L, listed.first().totalBytes)
        assertTrue(listed.none { it.id == unfinished }, "a partly prepared chapter is never listed")
    }

    @Test fun `nothing prepared lists nothing`() {
        assertEquals(emptyList(), store.completeChapters())
    }

    private fun manifest() = PreparedChapterManifest(bookId = id.bookId, serverId = id.serverId,
        chapterHref = id.chapterHref, voiceId = settings.voiceId, modelVersion = null, rate = 1f,
        pitch = 1f, createdTimeMs = clock, sentences = listOf(PreparedSentenceEntry(key)))

    // F5d A: main's store decodes manifest.json with Json { encodeDefaults = true } and no
    // ignoreUnknownKeys, and deletes a chapter it cannot read; so this branch's manifests must stay main's shape.

    private fun primedChapter(): Path {
        store.begin(id, settings, listOf(key, second))
        store.add(id, key, source, 500, "c2.android.aac.encoder", 85_333L)
        assertTrue(store.addLiveEncoded(id, second, PreparedAudioEncoding.Success(source, 600, "c2.android.aac.encoder", 85_333L), null, id.chapterHref))
        return store.chapterDirectory(id)
    }

    @Test fun `F5d A1 - a manifest this branch writes is read by main's code`() {
        val text = (primedChapter() / "manifest.json").readText()
        val decoded = runCatching { MainCopy.json.decodeFromString<MainCopy.Manifest>(text) }
        assertTrue(decoded.isSuccess, "main's Json must decode it, got ${decoded.exceptionOrNull()}")
        assertTrue(MainCopy.passesRead(decoded.getOrThrow()), "and it passes main's checks in read()")
    }

    @Test fun `F5d A2 - a chapter whose priming record is missing plays unclipped`() = assertPlaysWhole { it.deleteQuietly() }

    @Test fun `F5d A2 - a chapter whose priming record is unreadable plays unclipped`() = assertPlaysWhole { it.writeText("{not json") }

    private fun assertPlaysWhole(damage: (Path) -> Unit) {
        damage(primedChapter() / "priming.json")
        val audio = assertNotNull(testPreparedStore(root, { clock }).findAudio(id, key))
        assertNull(audio.primingUs)
        assertEquals(500L, audio.playbackResult().durationMs, "its full length")
    }

    @Test fun `F5d A3 - prepared and live-saved priming is recorded beside the manifest - not in it`() {
        val folder = primedChapter()
        assertFalse((folder / "manifest.json").readText().contains("priming"))
        val reopened = testPreparedStore(root, { clock })
        assertEquals(85_333L, assertNotNull(reopened.findAudio(id, key)).primingUs, "prepared write")
        assertEquals(85_333L, assertNotNull(reopened.findAudio(id, second)).primingUs, "live save")
        assertEquals("c2.android.aac.encoder", assertNotNull(reopened.findAudio(id, second)).encoder)
    }

    @Test fun `F5d A - a manifest written with the priming keys keeps its priming and is rewritten without them`() {
        val folder = primedChapter()
        val manifestFile = folder / "manifest.json"
        val tree = Json.parseToJsonElement(manifestFile.readText()).jsonObject
        val legacy = JsonObject(tree + ("sentences" to JsonArray(tree.getValue("sentences").jsonArray.map { entry ->
            JsonObject(entry.jsonObject + mapOf("encoder" to JsonPrimitive("c2.android.aac.encoder"), "primingUs" to JsonPrimitive(85_333L)))
        })))
        manifestFile.writeText(legacy.toString())
        (folder / "priming.json").deleteQuietly()

        val audio = assertNotNull(testPreparedStore(root, { clock }).findAudio(id, key))

        assertEquals(85_333L, audio.primingUs)
        assertFalse(manifestFile.readText().contains("primingUs"), "rewritten in main's shape")
        assertTrue(MainCopy.passesRead(MainCopy.json.decodeFromString<MainCopy.Manifest>(manifestFile.readText())))
    }

    @Test fun `RA-60 - a priming record left behind by a failed or interrupted write never clips a newer file`() {
        val folder = primedChapter()
        val oldRecord = (folder / "priming.json").readText()
        // The sentence is lost and made again by an encoder that adds no priming.
        (folder / "$key.$PREPARED_AUDIO_EXTENSION").deleteQuietly()
        assertNull(testPreparedStore(root, { clock }).findAudio(id, key))
        val remade = (root.parent!! / (root.name + "-remade.m4a")).apply { writeBytes(ByteArray(3_000) { 2 }) }
        try {
            testPreparedStore(root, { clock }).add(id, key, remade, 500, null, null)
        } finally { remade.deleteQuietly() }
        // A crash or I/O error kept the old record beside the new manifest.
        (folder / "priming.json").writeText(oldRecord)

        val audio = assertNotNull(testPreparedStore(root, { clock }).findAudio(id, key))

        assertNull(audio.primingUs, "the old record must not clip the newer file")
        assertEquals(500L, audio.playbackResult().durationMs)
        assertEquals(85_333L, assertNotNull(testPreparedStore(root, { clock }).findAudio(id, second)).primingUs, "the untouched sentence keeps its record")
    }

    @Test fun `RA-60 - a voice id holding the word encoder is not rewritten on read`() {
        val voice = PreparedVoiceSettings("encoder", null, 1f, 1f)
        store.begin(id, voice, listOf(key))
        store.add(id, key, source, 500)
        store.markComplete(id)
        val manifestFile = store.chapterDirectory(id) / "manifest.json"
        val marked = " " + manifestFile.readText() // the same JSON; a rewrite would drop the space

        manifestFile.writeText(marked)
        assertEquals(PreparedChapterState.Ready(2_000), testPreparedStore(root, { clock }).state(id, voice))

        assertEquals(marked, manifestFile.readText())
    }

    @Test fun `F5d B - a Parrot Cloud copy carries no priming - so an iPhone times it whole`() {
        primedChapter()
        store.markComplete(id)
        val archive = TtsPreparedChapterArchive()
        val zip = assertIs<PreparedArchiveResult.Packed>(archive.pack(store.chapterDirectory(id), root / "out" / "c.zip")).file
        val otherRoot = createTestDirectory("prepared-store-receiver")
        try {
            val staged = otherRoot / "staged"
            val installed = assertIs<PreparedArchiveResult.Installed>(archive.unpack(zip, id, staged))
            val receiver = testPreparedStore(otherRoot / "store", { clock })
            receiver.installVerified(id, settings, listOf(key, second), installed.manifest, staged)
            val audio = assertNotNull(receiver.findAudio(id, key))
            assertNull(audio.primingUs)
            assertEquals(500L, audio.playbackResult().durationMs)
        } finally { otherRoot.deleteRecursively() }
    }

    /** A test copy of main's (bc93cec11) manifest classes, Json and read() checks. */
    private object MainCopy {
        val json = Json { encodeDefaults = true }

        @Serializable data class Entry(val key: String, val durationMs: Long? = null, val bytes: Long = 0)

        @Serializable data class Manifest(
            @Required val formatVersion: Int = 3,
            val bookId: String, val serverId: String?, val chapterHref: String,
            val voiceId: String?, val modelVersion: String?, val rate: Float, val pitch: Float,
            val createdTimeMs: Long, val sentences: List<Entry>,
            val complete: Boolean = false, val totalBytes: Long = 0, val lastUsedTimeMs: Long? = null,
        )

        fun passesRead(parsed: Manifest): Boolean = runCatching {
            require(parsed.formatVersion == 3 && parsed.sentences.isNotEmpty())
            require(parsed.rate.isFinite() && parsed.pitch.isFinite() && parsed.rate > 0 && parsed.pitch > 0)
            require(parsed.totalBytes >= 0 && parsed.sentences.all {
                it.key.matches(Regex("[a-f0-9]{64}")) &&
                    (it.durationMs == null && it.bytes == 0L || it.durationMs != null && it.durationMs > 0 && it.bytes > 0)
            })
            require(parsed.totalBytes == parsed.sentences.distinctBy { it.key }.sumOf { it.bytes })
            require(parsed.sentences.groupBy { it.key }.values.all { entries -> entries.distinct().size == 1 })
        }.isSuccess
    }
}
