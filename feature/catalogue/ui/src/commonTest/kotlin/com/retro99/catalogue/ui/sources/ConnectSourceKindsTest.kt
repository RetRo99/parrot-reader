package com.retro99.catalogue.ui.sources

import kotlin.test.Test
import kotlin.test.assertEquals

class ConnectSourceKindsTest {
    @Test fun every_source_is_offered_where_the_platform_has_it() = assertEquals(
        listOf(ConnectSourceKind.Audiobookshelf, ConnectSourceKind.Storyteller, ConnectSourceKind.Webdav, ConnectSourceKind.Dropbox),
        connectSourceKinds(webdav = true, dropbox = true),
    )

    @Test fun the_web_has_no_webdav_and_a_dropbox_already_connected_is_not_offered_again() = assertEquals(
        listOf(ConnectSourceKind.Audiobookshelf, ConnectSourceKind.Storyteller),
        connectSourceKinds(webdav = false, dropbox = false),
    )
}
