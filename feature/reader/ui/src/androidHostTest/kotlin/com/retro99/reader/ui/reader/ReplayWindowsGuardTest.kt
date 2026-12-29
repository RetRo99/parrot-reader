package com.retro99.reader.ui.reader

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A menu, dialog or popup is a window of its own, and PostHog records it. A raw Material or Compose window in any feature UI
 * module is a hole until someone has judged it. This counts the raw window calls per file, whatever the import style (explicit,
 * wildcard, alias or fully qualified), and compares them with the list below: a file that is not here must use EmberDialog,
 * EmberBottomSheet or EmberDropdownMenu (they mask themselves under the reader), and a new file or a second window in a listed
 * file needs its reason and its own test (QA-BUG-1181).
 */
class ReplayWindowsGuardTest {
    private val root = File("../../..")

    private val judged = mapOf(
        "feature/reader/ui/src/commonMain/kotlin/com/retro99/reader/ui/recap/RecapSettingsSheet.kt" to
            (1 to "full-window popup from the recap banner; masks its own root (RecapSettingsReplayMaskTest)"),
        "feature/saved/ui/src/commonMain/kotlin/com/retro99/saved/ui/selection/SelectionMenuEditor.kt" to
            (1 to "full-screen selection menu editor from the reader or settings; masks its own root in the reader (SavedWindowsReplayMaskTest)"),
        "feature/saved/ui/src/commonMain/kotlin/com/retro99/saved/ui/readwise/ReadwiseSending.kt" to
            (1 to "Readwise connect dialog from the reader's export sheet; masks its own root (SavedWindowsReplayMaskTest)"),
        "feature/reader/ui/src/commonMain/kotlin/com/retro99/reader/ui/reader/ChapterAudioExportDialog.kt" to
            (1 to "chapter audio export dialog, opened only from the reader; masks its whole root (ChapterAudioExportReplayMaskTest)"),
        "feature/reader/ui/src/commonMain/kotlin/com/retro99/reader/ui/reader/ScrubberBubble.kt" to
            (1 to "the drag bubble above the held slider thumb; ScrubBubble masks itself with noSessionReplay"),
        "feature/books/ui/src/commonMain/kotlin/com/retro99/books/ui/components/BookSortMenu.kt" to
            (1 to "the library's sort menu; the reader never opens it"),
        "feature/books/ui/src/commonMain/kotlin/com/retro99/books/ui/list/BulkActions.kt" to
            (1 to "the library's bulk-action menu; the reader never opens it"),
        "feature/books/ui/src/commonMain/kotlin/com/retro99/books/ui/list/SmartShelfViews.kt" to
            (1 to "the library's smart-shelf dialog; the reader never opens it"),
        "feature/home/ui/src/commonMain/kotlin/com/retro99/home/ui/navigation/BottomSheetSceneStrategy.kt" to
            (1 to "the home navigation's sheet scene; masks its sheet under the reader (BottomSheetSceneReplayMaskTest, QA-BUG-1196)"),
    )

    @Test
    fun everyRawWindowInAFeatureUiModuleIsJudgedAndCounted() {
        val found = File(root, "feature").listFiles().orEmpty().map { File(it, "ui/src") }.filter { it.isDirectory }.flatMap { src ->
            src.walkTopDown()
                // androidHostTest, commonTest, iosTest...: a source set whose name ends in Test is not shipped
                .filter { it.isFile && it.extension == "kt" && !it.relativeTo(src).path.substringBefore('/').endsWith("Test") }
                .mapNotNull { file -> rawWindowCount(file.readText()).takeIf { it > 0 }?.let { file.relativeTo(root).path to it } }
                .toList()
        }.sortedBy { it.first }
        assertEquals(judged.map { it.key to it.value.first }.sortedBy { it.first }, found)
    }

    @Test
    fun theCounterSeesARawWindowWhateverTheImportStyle() {
        val windows = listOf(
            "import androidx.compose.material3.*\nAlertDialog(onDismissRequest = {}) {}",
            "androidx.compose.ui.window.Dialog(onDismissRequest = {}) {}",
            "androidx.compose.ui.window.Popup(alignment = a) {}",
            "DropdownMenu(expanded = true, onDismissRequest = {}) {}",
            "BasicAlertDialog(onDismissRequest = {}) {}",
            "ModalBottomSheet(onDismissRequest = {}) {}",
            "DatePickerDialog(onDismissRequest = {}, confirmButton = {}) {}",
            "TimePickerDialog(onDismissRequest = {}, confirmButton = {}) {}",
            "androidx.compose.material.AlertDialog(onDismissRequest = {}) {}",
            "androidx.compose.material.ModalBottomSheetLayout(sheetContent = {}) {}",
            "androidx.compose.material.DropdownMenu(expanded = true, onDismissRequest = {}) {}",
            "val d = android.app.Dialog(context)",
            "object : Dialog (context) {}",
            "android.app.AlertDialog.Builder(context).show()",
            "import androidx.compose.ui.window.Dialog as RawDialog\nRawDialog(onDismissRequest = {}) {}",
        )
        windows.forEach { assertEquals(true, rawWindowCount(it) >= 1, "not seen: $it") }
    }

    @Test
    fun theCounterCountsEachWindowAndIgnoresWhatIsNotOne() {
        assertEquals(2, rawWindowCount("AlertDialog(a) {}\nDropdownMenu(b) {}"))
        assertEquals(0, rawWindowCount("EmberDialog(a) {}\nEmberBottomSheet(b) {}\nEmberDropdownMenu(c) {}\nDropdownMenuItem(d)"))
        assertEquals(0, rawWindowCount("// AlertDialog(a) is not used\n/* Popup(b) either */\nval x = 1"))
        assertEquals(0, rawWindowCount("import androidx.compose.material3.AlertDialog"))
    }

    private val callNames = "DropdownMenu|AlertDialog|BasicAlertDialog|ModalBottomSheet|ModalBottomSheetLayout|DatePickerDialog|TimePickerDialog|Popup|Dialog"
    private val rawWindow = Regex("""\b($callNames)\s*\(|\bAlertDialog\.Builder\b""")

    private fun rawWindowCount(source: String): Int {
        val code = source.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "").replace(Regex("""//[^\n]*"""), "")
        val aliases = Regex("""\bimport\s+[\w.]+\.($callNames)\s+as\s+(\w+)""").findAll(code).map { it.groupValues[2] }.toList()
        val calls = rawWindow.findAll(code).count()
        val aliasCalls = aliases.sumOf { alias -> Regex("""(?<![\w.])$alias\s*\(""").findAll(code).count() }
        return calls + aliasCalls
    }
}
