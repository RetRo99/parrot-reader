package com.retro99.base.ui.checks

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EmberOnlySourceTest {

    @Test
    fun `a material3 button import in a fixture file is found`() {
        val found = EmberOnly.bannedImports("package x\nimport androidx.compose.material3.Button\nimport androidx.compose.material3.Text\n")
        assertEquals(listOf("Button"), found)
    }

    @Test
    fun `a wildcard material3 import counts the mapped components used`() {
        val src = "import androidx.compose.material3.*\nfun f() { Button(onClick = {}) {}\n EmberButton()\n Card {}\n IconButton({}) {} }"
        assertEquals(listOf("Button", "Card"), EmberOnly.bannedImports(src))
    }

    @Test
    fun `the baseline covers today's tree`() {
        val offenders = EmberOnly.newUses(EmberOnly.repoRoot())
        assertTrue(offenders.isEmpty(), offenders.joinToString("\n"))
    }

    @Test
    fun `a file below its baseline count asks for the baseline to be lowered`() {
        val offenders = EmberOnly.compare(emptyMap(), mapOf("feature/x/ui/src/commonMain/A.kt" to 2))
        assertTrue(offenders.single().contains("lower its line"), offenders.toString())
    }

    @Test
    fun `a file above its baseline count fails with the Ember name`() {
        val offenders = EmberOnly.compare(mapOf("feature/x/ui/src/commonMain/A.kt" to listOf("Button")), emptyMap())
        assertTrue(offenders.single().contains("EmberButton"), offenders.toString())
    }
}

/**
 * Feature screens use Ember components (base-ui/.../compose/Ember*.kt), not the Material ones they replace.
 * Today's uses are in ember-only-baseline.txt ("count path" per file): only a file above its count fails.
 * Fixing a use? Lower or delete its line (the test also fails when the baseline is higher than the file).
 */
object EmberOnly {
    private val ember = mapOf(
        "Button" to "EmberButton", "TextButton" to "EmberButton", "OutlinedButton" to "EmberButton",
        "FilledTonalButton" to "EmberButton", "ElevatedButton" to "EmberButton",
        "Switch" to "EmberSwitch or EmberSwitchRow", "Checkbox" to "EmberCheckboxBox or EmberCheckboxRow",
        "Card" to "EmberCard or EmberGroupCard", "ElevatedCard" to "EmberCard", "OutlinedCard" to "EmberCard",
        "AlertDialog" to "EmberDialog", "ModalBottomSheet" to "EmberBottomSheet or EmberFormSheet",
        "TopAppBar" to "EmberTopBar", "TextField" to "EmberTextField", "OutlinedTextField" to "EmberTextField",
        "OutlinedSecureTextField" to "EmberTextField", "DropdownMenu" to "EmberDropdownMenu",
        "DropdownMenuItem" to "EmberDropdownMenu", "LinearProgressIndicator" to "EmberProgress",
        "HorizontalDivider" to "EmberRowDivider",
    )
    private val wildcard = Regex("""^import androidx\.compose\.material3\.\*""", RegexOption.MULTILINE)
    private val import = Regex("""^import androidx\.compose\.material3\.(\w+)""", RegexOption.MULTILINE)

    /** The Material components this source imports that have an Ember equivalent. */
    fun bannedImports(text: String): List<String> {
        val named = import.findAll(text).map { it.groupValues[1] }.filter { it in ember }.toList()
        if (!wildcard.containsMatchIn(text)) return named
        // A wildcard import hides the names: count calls of the mapped ones (EmberButton and IconButton do not match).
        val used = Regex("""(?<![\w.])(${ember.keys.joinToString("|")})(?=\s*[({])""").findAll(text.replace(Regex("(?m)^import .*"), "")).map { it.groupValues[1] }.toList()
        return named + used
    }

    fun repoRoot(): File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    private fun baseline(root: File): Map<String, Int> =
        File(root, "base-ui/src/androidHostTest/ember-only-baseline.txt").readLines().filter { it.isNotBlank() }
            .associate { line -> line.substringAfter(' ') to line.substringBefore(' ').toInt() }

    private fun scan(root: File): Map<String, List<String>> =
        File(root, "feature").walkTopDown().onEnter { it.name != "build" }
            .filter { it.extension == "kt" && "/ui/src/commonMain/" in it.path }
            .associate { it.relativeTo(root).path to bannedImports(it.readText()) }
            .filterValues { it.isNotEmpty() }

    /** Baseline lines for today's tree, to regenerate the file: `count path`. */
    fun render(root: File): String = scan(root).toSortedMap().entries.joinToString("\n", postfix = "\n") { "${it.value.size} ${it.key}" }

    fun newUses(root: File): List<String> = compare(scan(root), baseline(root))

    fun compare(found: Map<String, List<String>>, baseline: Map<String, Int>): List<String> {
        val over = found.filter { (path, uses) -> uses.size > (baseline[path] ?: 0) }.map { (path, uses) ->
            "$path imports Material ${uses.distinct().joinToString()}: use " + uses.distinct().joinToString(" / ") { ember.getValue(it) } +
                " (base-ui/src/commonMain/kotlin/com/retro99/base/ui/compose/)"
        }
        val stale = baseline.filter { (path, n) -> (found[path]?.size ?: 0) < n }.map { (path, n) ->
            "$path now has ${found[path]?.size ?: 0} Material uses, baseline says $n: lower its line in ember-only-baseline.txt"
        }
        return over + stale
    }
}
