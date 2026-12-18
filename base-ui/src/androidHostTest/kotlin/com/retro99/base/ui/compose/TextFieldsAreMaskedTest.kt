package com.retro99.base.ui.compose

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A Compose text field has no mask of its own in a session recording (a screenshot), and the SDK's "mask all text inputs"
 * switch is off because it blanks every Text. So every field drawn in the shared code carries `noSessionReplay()` itself:
 * a new BasicTextField, OutlinedTextField or TextField without it (60 lines above to 20 below the call) fails here. (Web-only sources have no recording.)
 */
class TextFieldsAreMaskedTest {
    private val call = Regex("""(?<![\w.])(BasicTextField|BasicSecureTextField|OutlinedTextField|TextField)\(""")

    @Test
    fun everyTextFieldInTheSharedCodeIsMasked() {
        val root = File("..")
        val unmasked = listOf("base-ui", "feature").flatMap { dir ->
            File(root, dir).walkTopDown()
                .filter { it.extension == "kt" && "/src/commonMain/" in it.path && "/build/" !in it.path }
                .flatMap { file ->
                    val lines = file.readLines()
                    lines.indices.filter { call.containsMatchIn(lines[it]) && !lines[it].trimStart().startsWith("fun ") && !lines[it].trimStart().startsWith("//") }
                        .filter { start -> lines.subList(maxOf(start - 60, 0), minOf(start + 20, lines.size)).none { "noSessionReplay()" in it } }
                        .map { "${file.path}:${it + 1}" }
                }.toList()
        }
        assertEquals(emptyList(), unmasked, "text fields drawn without noSessionReplay()")
    }
}
