package com.retro99.base

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** QA-BUG-1212: shared code reaches files through `systemFileSystem` (base), not okio's `FileSystem.SYSTEM`, which wasmJs lacks. */
class OneFileSystemTest {
    private val skipped = setOf("build", ".git", ".claude", "node_modules")
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").exists() }
    private val kotlinFiles = root.walkTopDown()
        .onEnter { it == root || it.name !in skipped }
        .filter { it.isFile && it.extension == "kt" }.toList()

    @Test
    fun `no shared or wasmJs file uses FileSystem SYSTEM`() {
        val bad = kotlinFiles
            .filter { f -> f.invariantSeparatorsPath.let { "/src/commonMain/" in it || "/src/commonTest/" in it || "/src/wasmJsMain/" in it } }
            .filter { Regex("""\bFileSystem\.SYSTEM\b""").containsMatchIn(it.readText()) }
        assertTrue(bad.isEmpty(), "use systemFileSystem (com.retro99.base.file):\n" + bad.joinToString("\n") { it.relativeTo(root).path })
    }

    @Test
    fun `no per-package SYSTEM shim for the browser`() {
        val bad = kotlinFiles.filter { "Companion" + ".SYSTEM" in it.readText() }
        assertTrue(bad.isEmpty(), "per-package shims came back:\n" + bad.joinToString("\n") { it.relativeTo(root).path })
    }
}
