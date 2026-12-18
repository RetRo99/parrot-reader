package com.retro99.parrot.android.qa

import android.content.ContextWrapper
import com.retro99.parrot.android.QA_FIXTURE_CLASSES
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Runs on the release variant's classes: the QA fault switch must not exist there. */
class QaFaultFixtureReleaseTest {
    @Test
    fun `release carries no QA fault fixture and installs no modules`() {
        QA_FIXTURE_CLASSES.forEach { name ->
            assertFailsWith<ClassNotFoundException>(name) { Class.forName(name) }
        }
        assertEquals(emptyList(), qaFaultModules(ContextWrapper(null)))
    }
}
