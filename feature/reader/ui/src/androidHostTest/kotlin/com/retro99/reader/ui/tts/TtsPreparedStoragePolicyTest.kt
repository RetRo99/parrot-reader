package com.retro99.reader.ui.tts

import com.retro99.reader.domain.tts.PreparedAudioStorageBreakdown
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TtsPreparedStoragePolicyTest {
    private val root = Files.createTempDirectory("prepared-policy").toFile()
    private val audio = File(root.parentFile, "${root.name}.wav").apply { writeBytes(ByteArray(2_000)) }
    private var clock = 1_000L
    private val store = TtsPreparedStore(root, { clock })
    private val settings = PreparedVoiceSettings("voice", null, 1f, 1f)
    private val key = "a".repeat(64)
    private val checkpoint = "checkpoint.xhtml"

    @AfterTest fun cleanup() { root.deleteRecursively(); audio.delete() }

    @Test fun `automatic partial payload counts toward the 256 MiB budget`() {
        val automatic = id("partial")
        store.beginAutomatic(automatic, settings, listOf(key))
        assertTrue(store.addAutomatically(automatic, key, audio, 500, automatic, checkpoint))

        assertTrue(store.isPreparedAutomatically(automatic))
        assertTrue(store.automaticSize() >= audio.length())
        assertFalse(store.admitAutomaticBytes(256L * 1024 * 1024 + 1, automatic, null, checkpoint))
    }

    @Test fun `eviction order is fully heard then furthest future with oldest creation tie break`() {
        val heard = prepare("heard", automatic = true, href = "heard.xhtml")
        val farthestOld = prepare("far-old", automatic = true, href = "far-old.xhtml", distance = 3)
        val farthestNew = prepare("far-new", automatic = true, href = "far-new.xhtml", distance = 3)
        val nearer = prepare("near", automatic = true, href = "near.xhtml", distance = 1)
        store.markFullyHeard(heard)
        clock += 1_000
        val budget = store.automaticSize() - chapterBytes(heard) - chapterBytes(farthestOld) + 1
        store.admitAutomaticBytes(1, id("incoming"), null, checkpoint, automaticBudget = budget)

        assertEquals(PreparedChapterState.NotPrepared, store.state(heard, settings))
        assertEquals(PreparedChapterState.NotPrepared, store.state(farthestOld, settings))
        assertTrue(store.state(farthestNew, settings) !is PreparedChapterState.NotPrepared)
        assertTrue(store.state(nearer, settings) !is PreparedChapterState.NotPrepared)
    }

    @Test fun `chapter prepared by hand is never removed`() {
        val manual = prepare("manual", automatic = false)
        prepare("automatic", automatic = true)
        store.admitAutomaticBytes(1, id("incoming"), null, checkpoint, automaticBudget = 0)
        assertTrue(store.state(manual, settings) !is PreparedChapterState.NotPrepared)
    }

    @Test fun `chapter being played is never removed`() {
        val playing = prepare("playing", automatic = true)
        store.admitAutomaticBytes(1, id("incoming"), playing, checkpoint, automaticBudget = 0)
        assertTrue(store.state(playing, settings) !is PreparedChapterState.NotPrepared)
    }

    @Test fun `automatic admission stops at the 256 MiB budget`() {
        val automatic = prepare("automatic", automatic = true)
        assertFalse(store.admitAutomaticBytes(256L * 1024 * 1024 + 1, automatic, null, checkpoint))
    }

    @Test fun `automatic sentence is not committed when usable disk space is insufficient`() {
        val diskBound = TtsPreparedStore(root, { clock }, usableBytes = { 0L })
        val automatic = id("disk-bound")
        diskBound.beginAutomatic(automatic, settings, listOf(key))

        assertFalse(diskBound.addAutomatically(automatic, key, audio, 500, automatic, checkpoint))
        assertEquals(PreparedChapterState.Partial(0, 1), diskBound.state(automatic, settings))
    }

    @Test fun `storage breakdown classifies empty manual automatic both and over-budget stores`() {
        assertEquals(PreparedAudioStorageBreakdown(0, 0, 0), store.storageBreakdown())
        val manual = prepare("manual", automatic = false)
        assertTrue(store.storageBreakdown().manualBytes > 0)
        val automatic = prepare("automatic", automatic = true)
        assertTrue(store.storageBreakdown().automaticBytes > 0)
        assertEquals(store.storageBreakdown().totalBytes,
            store.storageBreakdown().manualBytes + store.storageBreakdown().automaticBytes)
        val overBudget = TtsPreparedStore(root, { clock }, automaticBudgetBytes = 1).storageBreakdown()
        assertTrue(overBudget.automaticBytes > 1)
        assertTrue(overBudget.overAutomaticBudget)
        assertTrue(store.state(manual, settings) !is PreparedChapterState.NotPrepared)
        assertTrue(store.state(automatic, settings) !is PreparedChapterState.NotPrepared)
    }

    private fun prepare(name: String, automatic: Boolean, href: String = "$name.xhtml", distance: Int = 0): PreparedChapterId {
        val chapter = id(name, href)
        if (automatic) store.beginAutomatic(chapter, settings, listOf(key), distance) else store.begin(chapter, settings, listOf(key))
        store.add(chapter, key, audio, 500)
        store.markComplete(chapter)
        clock += 1_000
        return chapter
    }

    private fun id(name: String, href: String = "$name.xhtml") = PreparedChapterId(name, "local", href)

    private fun chapterBytes(chapter: PreparedChapterId): Long =
        store.state(chapter, settings).let { store.chapterFolder(chapter).walkTopDown().filter { file -> file.isFile }.sumOf(File::length) }
}
