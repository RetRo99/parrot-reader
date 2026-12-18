package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Strings shown on every platform must not name one: the web has no "phone", and its menu says
 * "Add books > From a server", not "Get books" (QA-BUG-0139, QA-BUG-0141); a password PDF is not DRM (QA-BUG-0152).
 */
class PlatformNeutralCopyTest {
    private val strings = File("src/commonMain/composeResources/values/strings.xml").readLines()

    private fun value(name: String) = strings.first { "name=\"$name\"" in it }

    @Test
    fun copyDoneLeavesTheCheckMarkToTheStatusIconInEveryLanguage() {
        val root = File("src/commonMain/composeResources")
        for (dir in root.listFiles()!!.filter { it.name == "values" || it.name.startsWith("values-") }) {
            val line = File(dir, "strings.xml").readLines().first { "name=\"copy_done\"" in it }
            assertEquals(false, "✓" in line, dir.name)
        }
    }

    @Test
    fun theNamedSavedUnavailableNoticeIsTranslatedInEveryLanguage() {
        val root = File("src/commonMain/composeResources")
        for (dir in root.listFiles()!!.filter { it.name == "values" || it.name.startsWith("values-") }) {
            val line = File(dir, "strings.xml").readLines().firstOrNull { "name=\"saved_named_book_unavailable\"" in it }
            assertNotNull(line, "${dir.name} lacks the named Saved unavailable notice")
            assertEquals(true, "%1\$s" in line, "${dir.name} needs the book title placeholder")
        }
    }

    @Test
    fun theDeletePackDialogDoesNotSayPhone() {
        assertEquals(false, "phone" in value("reader_voices_delete_using"), value("reader_voices_delete_using"))
    }

    @Test
    fun theCatalogueRemovalDialogDoesNotPointAtGetBooks() {
        val faults = strings.withIndex().filter { (_, line) ->
            "Get books" in line && ("catalogue_remove_body" in line || "no longer appear in Get books" in line || "catalogue_add_error_duplicate" in line)
        }.map { "${it.index + 1}: ${it.value.trim()}" }
        assertEquals(emptyList(), faults)
    }

    @Test
    fun aPasswordPdfHasItsOwnMessage() {
        assertEquals(true, "password" in value("books_import_failure_password"))
        assertEquals(false, "DRM" in value("books_import_failure_password"))
    }

    /** QA-BUG-0646: a WebDAV source's settings page, remove dialog and TalkBack card say server and WebDAV, never catalogue or OPDS. */
    @Test
    fun theWebdavSettingsCopyNamesAServerInEveryLanguage() {
        val keys = listOf("webdav_settings_header_time", "webdav_settings_group_server", "webdav_use_this_server", "webdav_remove_server_row", "webdav_remove_server", "webdav_remove_body", "webdav_a11y_card")
        val root = File("src/commonMain/composeResources")
        for (dir in root.listFiles()!!.filter { it.name == "values" || it.name.startsWith("values-") }) {
            val lines = File(dir, "strings.xml").readLines()
            for (key in keys) {
                val line = lines.firstOrNull { "name=\"$key\"" in it }
                assertEquals(true, line != null, "${dir.name} lacks $key")
                assertEquals(false, "OPDS" in line!! || Regex("cat[aá]log|katalog", RegexOption.IGNORE_CASE).containsMatchIn(line), "${dir.name}: $line")
            }
        }
    }
}
