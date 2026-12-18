package com.retro99.preferences.implementation

import com.retro99.preferences.api.SettingsWriteException
import com.russhwolf.settings.MapSettings
import com.russhwolf.settings.Settings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Kotlin/Wasm surfaces a throwing localStorage as JsException, a Throwable that is not an Exception. */
class FailureSafeSettingsTest {
    private class JsLikeError : Throwable("Secure storage is unavailable")

    private class RefusingSettings(private val failure: Throwable = JsLikeError()) : Settings by MapSettings() {
        override fun putString(key: String, value: String): Unit = throw failure
    }

    @Test
    fun `a refused write reaches callers as an Exception they already catch`() {
        val settings = FailureSafeSettings(RefusingSettings())

        val failure = assertFailsWith<Exception> { settings.putString("key", "secret") }

        assertEquals("Secure storage is unavailable", failure.cause?.message)
        assertNull(settings.getStringOrNull("key"))
    }

    @Test
    fun `a regular exception is not reported as a refused write`() {
        val bug = IllegalArgumentException("not storage")
        val failure = assertFailsWith<IllegalArgumentException> { FailureSafeSettings(RefusingSettings(bug)).putString("key", "secret") }
        assertSame(bug, failure)
    }

    @Test
    fun `an error is not reported as a refused write`() {
        val error = Error("heap")
        assertSame(error, assertFailsWith<Error> { FailureSafeSettings(RefusingSettings(error)).putString("key", "secret") })
    }

    @Test
    fun `the throwable that is not an exception becomes a SettingsWriteException`() {
        assertFailsWith<SettingsWriteException> { FailureSafeSettings(RefusingSettings()).putString("key", "secret") }
    }
}
