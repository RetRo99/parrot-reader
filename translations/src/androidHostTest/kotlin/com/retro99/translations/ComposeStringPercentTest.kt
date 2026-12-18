package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Compose resources replace only %1$d and %1$s; unlike Android's String.format they leave
 * %% as written, so a percent sign is a single % in these strings.
 */
class ComposeStringPercentTest {
    @Test
    fun noStringShowsADoubledPercentSign() {
        val faults = File("src/commonMain/composeResources").walkTopDown()
            .filter { it.isFile && it.extension == "xml" }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    if ("%%" in line) "${file.parentFile.name}/${file.name}:${index + 1}: ${line.trim()}" else null
                }
            }
            .toList()
        assertEquals(emptyList(), faults, "Strings that show %% on screen")
    }
}
