package com.retro99.mobi.api

/**
 * The document formats [MobiConverter] turns into an EPUB besides the Kindle family. Plain text has
 * no signature, so the file's name decides which of these to try; the converter still checks the
 * content and refuses what is not that format. "zip" is here for FB2, which usually travels as
 * `book.fb2.zip`: an EPUB or comic ZIP is [MobiFailure.NotMobi], and the web
 * keeps it as it was; any other ZIP is refused as [MobiFailure.NoBookInZip].
 */
object DocumentFile {
    val EXTENSIONS: List<String> = listOf("fb2", "fbz", "zip", "txt", "html", "htm", "xhtml", "docx")

    fun extensionOf(fileName: String?): String = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()

    /** Whether [fileName] says a format of this family. */
    fun isNamed(fileName: String?): Boolean = extensionOf(fileName) in EXTENSIONS
}
