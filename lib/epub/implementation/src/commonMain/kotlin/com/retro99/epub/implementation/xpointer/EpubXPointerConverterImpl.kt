package com.retro99.epub.implementation.xpointer

import com.github.michaelbull.result.get
import com.github.michaelbull.result.map
import com.retro99.base.result.AppResult
import com.retro99.epub.api.EpubPointerToParrot
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubXPointerConverter
import com.retro99.epub.api.ParrotToXPointer
import com.retro99.epub.api.TextQuote
import org.koin.core.annotation.Single

/**
 * [EpubXPointerConverter] over [EpubSpineReader]: the spine is `readSpineHrefs` (every itemref that is in the manifest, `linear="no"`
 * ones too, as KOReader numbers DocFragments), a chapter is read with `readChapterSource`. Each call reads only what it needs.
 */
@Single(binds = [EpubXPointerConverter::class])
class EpubXPointerConverterImpl(private val spineReader: EpubSpineReader) : EpubXPointerConverter {

    override suspend fun toParrot(filePath: String, progress: String?, percentage: Double?): AppResult<EpubPointerToParrot> =
        spineReader.readSpineHrefs(filePath).map { spine -> engine(filePath, spine).toParrot(progress, percentage) }

    override suspend fun fromParrot(
        filePath: String,
        href: String,
        progression: Double?,
        quote: TextQuote?,
    ): AppResult<ParrotToXPointer?> =
        spineReader.readSpineHrefs(filePath).map { spine -> engine(filePath, spine).fromParrot(href, progression, quote) }

    private fun engine(filePath: String, spine: List<String>) =
        XPointerEngine(spine) { href -> spineReader.readChapterSource(filePath, href).get() }
}
