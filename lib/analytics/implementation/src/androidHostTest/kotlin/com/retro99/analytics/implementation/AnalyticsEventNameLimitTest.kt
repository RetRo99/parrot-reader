package com.retro99.analytics.implementation

import com.retro99.analytics.api.UsageOperation
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AnalyticsEventNameLimitTest {
    @Test
    fun everyDeclaredEventNameFitsFirebaseLimit() {
        val declared = File("../api/src/commonMain/kotlin").walkTopDown()
            .filter { it.extension == "kt" }
            .flatMap { file -> EVENT_NAME_DECLARATION.findAll(file.readText()).map { it.groupValues[1] } }
            .toList()
        assertTrue(declared.isNotEmpty(), "No event names found; the declarations moved or changed shape")

        val names = declared + UsageOperation.entries.map { it.eventName }
        assertEquals(emptyList(), names.filter { it.length > FIREBASE_EVENT_NAME_MAX_LENGTH })
    }
}

// The same declaration shapes website/scripts/analytics-inventory.mjs reads.
private val EVENT_NAME_DECLARATION = Regex(
    """(?:override val name(?:\s*:\s*String)?|(?:attempted|failed|cancelled)EventName)\s*=\s*"([a-z0-9_]+)"""",
)

// Firebase drops an event with a longer name and the app gets no error.
private const val FIREBASE_EVENT_NAME_MAX_LENGTH = 40
