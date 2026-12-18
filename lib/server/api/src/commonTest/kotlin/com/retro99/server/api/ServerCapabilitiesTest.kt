package com.retro99.server.api

import kotlin.test.*

class ServerCapabilitiesTest {
    @Test fun existing_types_keep_library_and_reader_routing_including_local() {
        for (type in listOf(ServerType.Storyteller, ServerType.Audiobookshelf, ServerType.ParrotCloud, ServerType.Local)) {
            val capabilities = type.getCapabilities()
            assertTrue(capabilities.contributesToLibrary, type.identifier)
            assertTrue(capabilities.supportsReaderRepository, type.identifier)
            assertFalse(capabilities.supportsCatalogueBrowsing, type.identifier)
        }
        assertFalse(ServerType.Local.getCapabilities().supportsUserLibrary)
    }

    @Test fun opds_is_catalogue_only_without_remote_mutation_or_sync() {
        val capabilities = ServerType.Opds.getCapabilities()
        assertTrue(capabilities.supportsCatalogueBrowsing)
        assertFalse(capabilities.contributesToLibrary)
        assertFalse(capabilities.supportsReaderRepository)
        assertFalse(capabilities.supportsSeries)
        assertFalse(capabilities.supportsReadingProgress)
        assertFalse(capabilities.supportsBookUpload)
        assertFalse(capabilities.supportsBookDeletion)
        assertFalse(capabilities.supportsAutomaticSync)
        assertFalse(capabilities.supportsOfflineMutationQueue)
    }

    @Test fun dropbox_is_a_read_only_ebook_library_without_cloud_features() {
        val capabilities = ServerType.Dropbox.getCapabilities()
        assertTrue(capabilities.supportsEbooks)
        assertFalse(capabilities.supportsAudiobooks)
        assertFalse(capabilities.supportsReadAloud)
        assertTrue(capabilities.supportsReadingProgress)
        assertTrue(capabilities.contributesToLibrary)
        assertTrue(capabilities.supportsReaderRepository)
        assertFalse(capabilities.supportsUserLibrary)
        assertFalse(capabilities.supportsBookUpload)
        assertFalse(capabilities.supportsBookDownload)
        assertFalse(capabilities.supportsBookDeletion)
        assertFalse(capabilities.supportsAutomaticSync)
        assertFalse(capabilities.supportsOfflineMutationQueue)
        assertFalse(capabilities.supportsCloudFileStatus)
        assertFalse(capabilities.supportsCatalogueBrowsing)
        assertFalse(ServerType.Dropbox.isManaged())
    }

    @Test fun dropbox_type_is_stored_by_its_identifier() {
        val config = ServerConfig("d", "Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", 0L)
        val text = kotlinx.serialization.json.Json.encodeToString(config)
        assertTrue(text.contains("\"type\":\"dropbox\""), text)
        assertEquals(config, kotlinx.serialization.json.Json.decodeFromString<ServerConfig>(text))
        assertEquals(ServerType.Dropbox, ServerType.fromIdentifier("dropbox"))
    }
}
