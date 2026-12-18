package com.retro99.base

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** QA-BUG-1200: Kotlin/Native rejects a comma in a backticked name, which breaks the iPhone test compile. */
class CommonTestNamesTest {
    // Only a declaration at the start of a line (modifiers allowed), so comments and strings that mention one are not flagged.
    private val backticked = Regex("""^\s*(?:[a-z]+\s+)*fun\s+`([^`]*)`""")
    private val skipped = setOf("build", ".git", ".claude", "node_modules")

    @Test
    fun `no commonTest function name has a comma`() {
        // Host tests run in the module's folder; the repository root is the nearest parent with settings.gradle.kts.
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").exists() }
        val bad = root.walkTopDown()
            .onEnter { it == root || it.name !in skipped }
            .filter { it.isFile && it.extension == "kt" && it.invariantSeparatorsPath.contains("/src/commonTest/") }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    backticked.find(line)?.takeIf { ',' in it.groupValues[1] }
                        ?.let { "${file.relativeTo(root).path}:${index + 1}: ${it.groupValues[1]}" }
                }
            }.toList()
        assertTrue(bad.isEmpty(), "commonTest names with a comma:\n" + bad.joinToString("\n"))
    }
}
