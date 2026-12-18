package com.retro99.dictionary

import com.retro99.packs.PackManifest
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * tools/dictionary/english-manifest.json is the file published as the update check's
 * dictionary/english-manifest.json: it must pass the app's own checks and name the bundled pack.
 */
class PublishedManifestTest {
    @Test fun publishedManifestIsTheBundledPack() {
        val manifest = Json.decodeFromString<PackManifest>(File("../../tools/dictionary/english-manifest.json").readText())
        manifest.validate()
        assertEquals(ENGLISH_PACK, manifest)
    }
}
