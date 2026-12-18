package com.retro99.analytics.implementation

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A release build renames its classes (PostHog showed `iw`, `jw`, `sw`), so a class name must never be
 * the value of an analytics `error_type` or `reason_code`: use a word written in the code.
 * This reads the sources, so it fails the day someone writes `errorType = e::class.simpleName` again.
 */
class NoClassNamesInAnalyticsTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
    private val classNameUse = Regex("""(::class|javaClass)\b.*\b(simpleName|qualifiedName|name)\b|\b(simpleName|qualifiedName)\b""")
    private val analyticsValue = Regex("""\b(errorType|reasonCode|failureReasonCode|error_type|reason_code)\s*=""")

    @Test
    fun noErrorTypeOrReasonCodeComesFromAClassName() {
        val offenders = root.walkTopDown()
            .onEnter { it.name !in setOf("build", ".git", ".claude", "node_modules", "kotlin-js-store") }
            .filter { it.isFile && it.extension == "kt" && "/src/" in it.path && "Test" !in it.path && "/src/debug/" !in it.path }
            .flatMap { file ->
                file.readLines().withIndex()
                    .filter { (_, line) -> analyticsValue.containsMatchIn(line) && classNameUse.containsMatchIn(line) }
                    .map { (index, line) -> "${file.relativeTo(root)}:${index + 1}: ${line.trim()}" }
            }
            .toList()
        assertEquals(emptyList(), offenders)
    }
}
