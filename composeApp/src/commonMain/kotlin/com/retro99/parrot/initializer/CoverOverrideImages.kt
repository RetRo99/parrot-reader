package com.retro99.parrot.initializer

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.retro99.base.CoverOverrideUrl
import com.retro99.database.api.overrides.BookOverridesDatabase
import okio.Buffer

/** A cover the reader picked (WP6): its bytes are in the open profile's database. */
internal class CoverOverrideFetcher(
    private val url: String,
    private val options: Options,
    private val overrides: BookOverridesDatabase,
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val key = CoverOverrideUrl.parse(url) ?: throw IllegalStateException("Not an edited cover")
        val cover = overrides.getCover(key) ?: throw IllegalStateException("Edited cover not available")
        return SourceFetchResult(
            source = ImageSource(Buffer().write(cover.bytes), options.fileSystem),
            mimeType = cover.mediaType,
            dataSource = DataSource.DISK,
        )
    }

    class Factory(private val overrides: BookOverridesDatabase) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            data.toString().takeIf(CoverOverrideUrl::isOverride)?.let { CoverOverrideFetcher(it, options, overrides) }
    }
}
