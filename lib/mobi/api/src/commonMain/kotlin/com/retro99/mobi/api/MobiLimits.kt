package com.retro99.mobi.api

/**
 * Stated limits of [MobiConverter], against hostile files as much as big ones. Past any of them
 * the file is refused with [MobiFailure.TooLarge] (sizes) or [MobiFailure.Corrupt] (nesting).
 * The largest real files seen: Pride and Prejudice 26 MB in, Gibbon 10 MB of text out of 9.5 MB,
 * Pro Git 13 fonts of at most 1 MB.
 */
object MobiLimits {
    /** Five times the largest book seen; the converter holds the input and the EPUB in memory at once. */
    const val MAX_INPUT_BYTES: Int = 128 * 1024 * 1024

    /** A Palm database can name 65,535. At 4 KiB of text each, this many already passes [MAX_TEXT_BYTES]. */
    const val MAX_RECORDS: Int = 50_000

    /** Six times Gibbon, about ten thousand pages. Also caps a HUFF dictionary as it unfolds. */
    const val MAX_TEXT_BYTES: Int = 64 * 1024 * 1024

    /** One picture or font after unpacking. A full Chinese font is about 20 MiB. */
    const val MAX_RESOURCE_BYTES: Int = 32 * 1024 * 1024

    /** All unpacked fonts of a book together: sixteen of the largest would be silly already. */
    const val MAX_INFLATED_BYTES: Int = 128 * 1024 * 1024

    /** Text moved while putting KF8 fragments together; each insertion copies its chapter. */
    const val MAX_ASSEMBLY_COPY_BYTES: Long = 4L * 1024 * 1024 * 1024

    /** Stored HUFF entries, each charged its text and 32 bytes. The one real HUFF book seen comes to 200 KiB. */
    const val MAX_HUFF_DICTIONARY_BYTES: Int = 16 * 1024 * 1024

    /** Entries of one INDX table. All tables of the largest real book, Shakespeare, hold 2,958 together. */
    const val MAX_INDEX_ENTRIES: Int = 200_000

    /** Tag values and strings of one INDX table, boxed in memory. Shakespeare again: 17,642, all tables. */
    const val MAX_INDEX_VALUES: Int = 2_000_000

    /** Rows of a TAGX table. Real ones have 9. */
    const val MAX_INDEX_TAGS: Int = 1024

    /** Sections and resources of an EPUB. A plain ZIP counts 65,535 entries, a few are the EPUB's own. Largest real book: 1,582 sections. */
    const val MAX_EPUB_FILES: Int = 65_000

    /**
     * Tags and possible attributes of one piece of HTML, counted before it is parsed: a DOM costs
     * about 70 times its smallest markup, so 60 MiB of `<p>` filled a 512 MiB heap in seconds.
     * Twelve times the most in any real section seen, 82,967 in 444 books.
     */
    const val MAX_SECTION_MARKUP: Long = 1_000_000

    /** The same counted over a whole book: each section's XHTML stays in memory until the ZIP. Six times the most seen, 852,309. */
    const val MAX_BOOK_MARKUP: Long = 5_000_000

    /** EXTH records of one header. The most in 444 real books is 44. */
    const val MAX_EXTH_RECORDS: Long = 1_000

    /** Different filepos link targets of a book, each boxed and given an anchor. The most in 444 real books is 3,098. */
    const val MAX_FILEPOS_TARGETS: Int = 100_000

    /** A title kept to this many characters, as every section repeats it. Longest real title: 120 bytes. */
    const val MAX_TITLE_CHARS: Int = 1024

    /** Open formatting tags the parser keeps, which it searches on every end tag. The most in a real book is 8. */
    const val MAX_OPEN_FORMATTING: Int = 4096

    /** html and body tags of one piece of HTML; the parser adds each one's attributes to the first. The most in a real book is 4. */
    const val MAX_ROOT_TAGS: Int = 64

    /**
     * One section as text and as XHTML, held in several copies while it is parsed and written.
     * Ten times the largest seen, 2.97 MiB.
     */
    const val MAX_SECTION_BYTES: Int = 32 * 1024 * 1024

    /**
     * Bytes copied out of the file's records over a whole conversion, however often a file sends the
     * reader back over them. Two passes of the largest input; the most in a real book is 8.3 MiB.
     */
    const val MAX_READ_BYTES: Long = 256L * 1024 * 1024

    /**
     * Everything the EPUB will hold, charged before it is held: text at two bytes a character, as a
     * Wasm string holds it, and resources at their size. Eight times the most in a real book, 30.3 MiB.
     */
    const val MAX_OUTPUT_BYTES: Long = 256L * 1024 * 1024

    /**
     * Steps that are not one per byte of the file: nodes moved in a DOM, text searched again, list
     * searches in the parser. Keeps a hostile file to seconds. Eighteen times the most in a real
     * book, 55.8 million.
     */
    const val MAX_WORK: Long = 1_000_000_000

    /** HUFF dictionary entries inside entries, KF8 flows naming flows, levels of a table of contents. */
    const val MAX_NESTING: Int = 32
}
