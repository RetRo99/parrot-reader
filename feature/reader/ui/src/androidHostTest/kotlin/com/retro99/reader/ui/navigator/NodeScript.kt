package com.retro99.reader.ui.navigator

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import kotlin.test.fail

/**
 * Runs [program] in node and returns what it printed. Skipped where node is missing, except on CI (`CI` set): there a
 * missing node fails, so the page scripts never go untested without a word. Today no CI job runs the host tests.
 */
internal fun runInNode(program: String): String {
    val node = (System.getenv("PATH").orEmpty().split(File.pathSeparator).map { "$it/node" } +
        listOf("/opt/homebrew/bin/node", "/usr/local/bin/node", "/usr/bin/node"))
        .firstOrNull { File(it).canExecute() }
    if (node == null && !System.getenv("CI").isNullOrEmpty()) fail("node is not installed on CI: the page script tests cannot run")
    assumeTrue("node is not installed", node != null)
    val process = ProcessBuilder(node, "-").redirectErrorStream(true).start()
    process.outputStream.bufferedWriter().use { it.write(program) }
    val output = process.inputStream.bufferedReader().readText().trim()
    process.waitFor(30, TimeUnit.SECONDS)
    output.lineSequence().firstOrNull { "Error" in it }?.let { return "script failed: $it" }
    return output
}
