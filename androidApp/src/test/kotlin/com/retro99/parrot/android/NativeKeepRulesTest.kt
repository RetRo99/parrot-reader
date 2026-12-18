package com.retro99.parrot.android

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Native libraries look Java classes up by name, so R8 must keep them (QA-BUG-0356:
 * PdfiumAndroid's PdfPasswordException was removed and every PDF import failed in release).
 * The complete check is `scripts/check-jni-keep.py` on a release build; this pins the rules it led to.
 */
class NativeKeepRulesTest {
    private val rules = File("proguard-rules.pro").readText().lines().map { it.trim() }

    @Test
    fun `PdfiumAndroid classes and members are kept`() {
        assertTrue("-keep class com.shockwave.pdfium.** { *; }" in rules)
    }

    @Test
    fun `onnxruntime classes are kept by its consumer rules in reader ui`() {
        val consumer = File("../feature/reader/ui/consumer-rules.pro").readText()
        assertTrue("-keep class ai.onnxruntime.** { *; }" in consumer.lines().map { it.trim() })
    }

    @Test
    fun `the onnxruntime start-up telemetry provider is removed from the manifest`() {
        val manifest = File("src/main/AndroidManifest.xml").readText().replace(Regex("\\s+"), " ")
        assertTrue(
            "android:name=\"ai.onnxruntime.TelemetryInitializer\" tools:node=\"remove\"" in manifest,
            "onnxruntime's TelemetryInitializer loads the native library and starts telemetry at every launch",
        )
    }

    @Test
    fun `exception class names survive R8 so error tracking reads them without a mapping`() {
        // PostHog showed handled failures as mwb and vxa: SanitizedDiagnosticException and every library exception was renamed.
        assertTrue("-keepnames class * extends java.lang.Throwable" in rules)
    }

    @Test
    fun `pdfbox-android's optional JPEG 2000 decoder is not a missing class in the release build`() {
        // R8 stopped the release build: "Missing class com.gemalto.jp2.JP2Decoder (referenced from JPXFilter.readJPX)". The decoder is an optional
        // add-on we do not ship; the setup book card's first lines (QA-BUG-2877) are the only pdfbox use. Its reflection rules come in its own consumer file.
        assertTrue("-dontwarn com.gemalto.jp2.JP2Decoder" in rules)
        assertTrue("-dontwarn com.gemalto.jp2.JP2Decoder\$Options" in rules)
    }
}
