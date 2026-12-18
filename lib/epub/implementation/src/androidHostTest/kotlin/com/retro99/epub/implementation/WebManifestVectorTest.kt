package com.retro99.epub.implementation

import com.retro99.epub.implementation.zip.ZipArchive
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Known vectors: the web manifest lib/epub makes for real books equals what book-import.mjs made
 * before it moved here (captured in the browser on 2026-10-25, resources/web-manifest). Positions
 * and saved places carry these hrefs, so they must not move.
 */
class WebManifestVectorTest {

    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    private fun check(book: String, fixture: String) = runTest {
        val made = ZipArchive.open(RecordingSource(File(root, book).path)).use { archive ->
            WebManifest.read(archive) { null }
        }["manifest"]!!.jsonObject
        val before = Json.parseToJsonElement(javaClass.classLoader.getResource("web-manifest/$fixture.json")!!.readText())
        assertEquals(before, made)
    }

    private val starter = "feature/catalogue/ui/src/commonMain/composeResources/files/starter-library"

    @Test
    fun `Frankenstein from the starter library`() = check("$starter/frankenstein.epub", "frankenstein")

    @Test
    fun `Pride and Prejudice from the starter library`() = check("$starter/pride-and-prejudice.epub", "pride-and-prejudice")

    @Test
    fun `Sherlock Holmes from the starter library`() = check("$starter/the-adventures-of-sherlock-holmes.epub", "the-adventures-of-sherlock-holmes")

    @Test
    fun `the EPUB 2 sample with an NCX only and a linear no spine item`() =
        check("iosApp/iosApp/sample-books/PrideAndPrejudice.epub", "PrideAndPrejudice")
}
