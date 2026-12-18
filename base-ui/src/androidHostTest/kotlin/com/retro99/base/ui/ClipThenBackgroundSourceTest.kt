package com.retro99.base.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

// On the web, a fill drawn as clip(shape).background(color) can paint only its rim on the app's
// first run (docs/web-night-fills-report.txt). Use clipFill(color, shape), or background(color, shape).clip(shape).
class ClipThenBackgroundSourceTest {

    private val nested = """(?:[^()]|\((?:[^()]|\((?:[^()]|\([^()]*\))*\))*\))*"""
    private val pair = Regex("""\.clip\(($nested)\)\s*\.background\(($nested)\)""")

    // A second argument (or a named shape) means the background already fills by shape.
    private fun hasShape(args: String): Boolean {
        var depth = 0
        args.trim().trimEnd(',').forEach { c ->
            when (c) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
                ',' -> if (depth == 0) return true
            }
        }
        return false
    }

    @Test
    fun uiCodeNeverFillsAClipWithAShapelessBackground() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").exists() }
        val offenders = listOf("base-ui", "feature", "web").flatMap { top ->
            File(root, top).walkTopDown()
                .onEnter { it.name != "build" }
                .filter { it.extension == "kt" && ("/src/commonMain/" in it.path || "/src/wasmJsMain/" in it.path) }
                .flatMap { file ->
                    val text = file.readText()
                    pair.findAll(text)
                        .filterNot { hasShape(it.groupValues[2]) }
                        .map { "${file.relativeTo(root)}:${text.take(it.range.first).count { c -> c == '\n' } + 1}" }
                }
                .toList()
        }
        assertTrue(offenders.isEmpty(), "Use clipFill(color, shape) (base-ui ClipFill.kt) instead of clip(shape).background(color):\n" + offenders.joinToString("\n"))
    }
}
