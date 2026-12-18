package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Compose resources turn only \n, \t, \uXXXX and \\ into characters; any other backslash,
 * such as Android's \' or \", is shown on screen as written.
 */
class ComposeStringEscapesTest {
    @Test
    fun noStringShowsABackslash() {
        val shown = Regex("""\\(?![nt\\]|u[0-9a-fA-F]{4})""")
        val faults = File("src/commonMain/composeResources").walkTopDown()
            .filter { it.isFile && it.extension == "xml" }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    val text = line.replace("""\\""", "")
                    if (shown.containsMatchIn(text)) "${file.parentFile.name}/${file.name}:${index + 1}: ${line.trim()}" else null
                }
            }
            .toList()
        assertEquals(emptyList(), faults, "Strings that show a backslash on screen")
    }
}
