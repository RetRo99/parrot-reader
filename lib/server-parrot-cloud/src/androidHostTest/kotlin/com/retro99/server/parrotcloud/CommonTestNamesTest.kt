package com.retro99.server.parrotcloud

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * commonTest also compiles for iPhone: Kotlin/Native refuses a backtick test name with a comma or a parenthesis
 * ("Name contains illegal characters") and java.* does not exist there (AGENTS.md; QA-BUG-0561 review).
 */
class CommonTestNamesTest {
    private val commonTest = File("src/commonTest").walkTopDown().filter { it.extension == "kt" }.toList()

    @Test
    fun `no commonTest name holds a comma or a parenthesis`() {
        val bad = commonTest.flatMap { file ->
            Regex("fun `([^`]*)`").findAll(file.readText()).map { it.groupValues[1] }.filter { name -> name.any { it in ",()" } }
                .map { "${file.name}: $it" }
        }
        assertEquals(emptyList(), bad)
    }

    @Test
    fun `no commonTest file imports java`() {
        assertEquals(emptyList(), commonTest.filter { file -> file.readLines().any { it.startsWith("import java.") } }.map { it.name })
    }
}
