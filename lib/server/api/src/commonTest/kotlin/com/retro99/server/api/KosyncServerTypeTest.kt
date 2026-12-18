package com.retro99.server.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KosyncServerTypeTest {
    @Test fun kosync_holds_no_books_and_is_in_no_library_source_list() {
        val capabilities = ServerType.Kosync.getCapabilities()
        assertFalse(capabilities.contributesToLibrary)
        assertFalse(capabilities.supportsReaderRepository)
        assertFalse(capabilities.supportsEbooks)
        assertFalse(capabilities.supportsAudiobooks)
        assertFalse(capabilities.supportsReadAloud)
        assertFalse(capabilities.supportsCollections)
        assertFalse(capabilities.supportsSeries)
        assertFalse(capabilities.supportsSearch)
        assertFalse(capabilities.supportsUserLibrary)
        assertFalse(capabilities.supportsBookUpload)
        assertFalse(capabilities.supportsBookDownload)
        assertFalse(capabilities.supportsBookDeletion)
        assertFalse(capabilities.supportsCatalogueBrowsing)
        assertFalse(capabilities.supportsAutomaticSync)
        assertFalse(capabilities.supportsOfflineMutationQueue)
        assertFalse(capabilities.supportsCloudFileStatus)
        assertTrue(capabilities.supportsReadingProgress)
        assertFalse(ServerType.Kosync.isManaged())
    }

    @Test fun only_catalogue_sources_and_kosync_stay_out_of_the_library() {
        val outOfLibrary = ServerType.entries.filter { type -> !type.getCapabilities().contributesToLibrary }.toSet()
        assertEquals(setOf(ServerType.Opds, ServerType.Webdav, ServerType.Kosync), outOfLibrary)
    }

    @Test fun kosync_type_is_stored_by_its_identifier() {
        val config = ServerConfig("k", "KOReader sync", ServerType.Kosync, "http://nas.home:17200", 0L)
        val text = kotlinx.serialization.json.Json.encodeToString(config)
        assertTrue(text.contains("\"type\":\"kosync\""), text)
        assertEquals(config, kotlinx.serialization.json.Json.decodeFromString<ServerConfig>(text))
        assertEquals(ServerType.Kosync, ServerType.fromIdentifier("kosync"))
        assertEquals("KOReader sync", ServerType.Kosync.displayName)
    }
}
