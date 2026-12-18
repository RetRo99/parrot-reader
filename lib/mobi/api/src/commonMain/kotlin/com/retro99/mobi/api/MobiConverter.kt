package com.retro99.mobi.api

/**
 * Turns a MOBI6, KF8 (AZW3) or dual file into an EPUB; so are FB2 (also zipped), TXT, HTML and DOCX
 * files, told by their content and, for TXT and HTML, by [fileName] (see [DocumentFile]). The same
 * input gives the same bytes on every platform. Everything the file might do wrong comes back as
 * [MobiConversion.Failed]; a truncated file is refused whole, never read as far as it goes.
 */
interface MobiConverter {
    suspend fun convert(input: ByteArray, fileName: String? = null): MobiConversion
}

sealed interface MobiConversion {
    class Converted(val epub: ByteArray, val metadata: MobiMetadata) : MobiConversion

    /** [detail] is for logs, in English; what to tell the reader follows from [failure]. */
    data class Failed(val failure: MobiFailure, val detail: String) : MobiConversion
}

enum class MobiFailure {
    /** The file is not a MOBI, or is so short that nothing says it is. */
    NotMobi,

    /** Encrypted, or a format that only exists protected (Topaz, KFX DRMION). */
    Drm,

    /** Real Kindle or Palm formats Parrot does not read: KFX, TEXtREAd, AZW4, fixed layout, dictionaries. */
    Unsupported,

    /** Truncated or damaged. */
    Corrupt,

    /** Over one of [MobiLimits]. */
    TooLarge,

    /** A ZIP with no FB2, DOCX, EPUB or comic pictures in it: nothing Parrot can read. */
    NoBookInZip,
}

class MobiMetadata(
    /** `urn:mobi:...`, derived from the input's bytes. */
    val identifier: String,
    val title: String,
    val creators: List<String>,
    val language: String,
    val publisher: String?,
    val description: String?,
    val subjects: List<String>,
    val date: String?,
    val rights: String?,
    val format: MobiFormat,
    val hasCover: Boolean,
)

enum class MobiFormat {
    Mobi6,
    Kf8,

    /** MOBI6 and KF8 in one file; the KF8 part is used unless it cannot be read. */
    Dual,

    /** FictionBook 2, plain or zipped. */
    Fb2,

    /** A plain text file. */
    Text,

    /** One HTML file. */
    Html,

    /** A Word document, text only. */
    Docx,
}
