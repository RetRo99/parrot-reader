package com.retro99.analytics.implementation

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** web/analytics compiles this module's shared code, so its generator must write every constant ours does (1.0.2 web deploy broke on APP_VERSION). */
class WebBuildValuesMatchTest {
    @Test
    fun theWebGeneratorWritesTheSameBuildConstants() {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile
        fun constants(path: String) = Regex("""internal const val (\w+)""").findAll(File(dir, path).readText()).map { it.groupValues[1] }.toSet()
        assertEquals(constants("lib/analytics/implementation/build.gradle.kts"), constants("web/analytics/build.gradle.kts"))
    }
}
