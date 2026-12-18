package com.retro99.dictionary

import app.cash.sqldelight.db.SqlDriver
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import com.retro99.packs.PackManifest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The service, with the network held in the test's hand: what a check answers after the page was left. */
class DictionaryServiceCheckTest {
    private val gate = CompletableDeferred<Boolean>()

    private val platform = object : DictionaryPlatform {
        override val packRoot = java.nio.file.Files.createTempDirectory("dict-check").toString()
        override fun availableBytes() = Long.MAX_VALUE
        override fun open(path: String): SqlDriver = error("not needed")
    }

    private var manifest = ENGLISH_PACK

    private val engine = object : HttpClientEngineFactory<MockEngineConfig> {
        override fun create(block: MockEngineConfig.() -> Unit) = MockEngine(MockEngineConfig().apply(block).apply {
            addHandler {
                if (!gate.await()) respond("", HttpStatusCode.InternalServerError)
                else respond(Json.encodeToString(PackManifest.serializer(), manifest))
            }
        })
    }

    private fun service() = DictionaryService(platform, engine)

    private fun DictionaryService.settled() = runBlocking { withTimeout(10_000) { state.first { !it.checking } } }

    @Test
    fun aResultThatArrivesWhileNoPageIsOpenIsNotUpToDate() {
        val s = service()
        s.pageOpened()
        s.checkForUpdates()
        s.pageClosed()
        gate.complete(true)
        val done = s.settled()
        assertFalse(done.upToDate)
        assertFalse(done.checking)
    }

    @Test
    fun aResultThatArrivesOnANewVisitShowsNormally() {
        val s = service()
        s.pageOpened()
        s.checkForUpdates()
        s.pageClosed()
        s.pageOpened()
        gate.complete(true)
        assertTrue(s.settled().upToDate)
    }

    @Test
    fun aFailureThatArrivesWhileNoPageIsOpenLeavesNoErrorLine() {
        val s = service()
        s.pageOpened()
        s.checkForUpdates()
        s.pageClosed()
        gate.complete(false)
        val done = s.settled()
        assertNull(done.error)
        assertEquals(false, done.upToDate)
    }

    @Test
    fun aFailureOnAnOpenPageShowsItsError() {
        val s = service()
        s.pageOpened()
        s.checkForUpdates()
        gate.complete(false)
        assertEquals(UPDATE_CHECK_FAILED, s.settled().error)
    }

    @Test
    fun oneOfTwoPagesClosingKeepsTheAnswerForTheOther() {
        val s = service()
        s.pageOpened()
        s.pageOpened()
        s.checkForUpdates()
        gate.complete(true)
        assertTrue(s.settled().upToDate)
        s.pageClosed()
        assertTrue(s.state.value.upToDate)
        s.pageClosed()
        assertFalse(s.state.value.upToDate)
    }

    @Test
    fun readerUpgradeReclaimsObsoleteDownloadsAndKeepsCurrentAndPendingEditions() = runBlocking {
        val root = File(platform.packRoot)
        val packs = File(root, ENGLISH_PACK.id)
        fun stored(version: String, filename: String) = File(packs, "$version/$filename").apply {
            parentFile.mkdirs()
            writeText("test")
        }
        try {
            val old = stored("oewn-2025-2", "english.sqlite")
            val olderPartial = stored("oewn-2025-1", "english.sqlite.part")
            val current = stored(ENGLISH_PACK.version, "english.sqlite")
            val newerPartial = stored("oewn-2025-4", "english.sqlite.part")
            val other = stored("other-edition", "english.sqlite")
            val marker = File(packs, ".active").apply { writeText(old.parentFile.name) }
            val s = DictionaryService(object : DictionaryPlatform by platform {
                override suspend fun installBundled(path: String, size: Long, sha256: String) = true
            }, engine)
            assertTrue(s.state.value.bundled)
            s.acquire()
            s.release()
            assertFalse(old.exists(), "Superseded active download remains")
            assertFalse(olderPartial.exists(), "Interrupted obsolete download remains")
            assertFalse(marker.exists(), "Marker points to a superseded download")
            for (kept in listOf(current, newerPartial, other)) assertEquals("test", kept.readText())

            marker.writeText(ENGLISH_PACK.version)
            val restarted = service()
            restarted.acquire()
            restarted.release()
            assertFalse(restarted.state.value.bundled)
            assertEquals(ENGLISH_PACK.version, marker.readText())
            assertEquals("test", current.readText())
        } finally { root.deleteRecursively() }
    }

    @Test
    fun oldDownloadAndPublishedManifestYieldToTheBundledNamePack() {
        manifest = ENGLISH_PACK.copy(version = "oewn-2025-2")
        val dir = java.io.File(platform.packRoot, manifest.id)
        val old = java.io.File(dir, manifest.version).apply { mkdirs() }
        java.io.File(old, "english.sqlite").writeText("previous pack")
        java.io.File(dir, ".active").writeText(manifest.version)
        val s = service()
        assertTrue(s.state.value.bundled)
        s.pageOpened()
        s.checkForUpdates()
        gate.complete(true)
        assertFalse(s.settled().updateAvailable)
        assertTrue(s.state.value.upToDate)
    }
}
