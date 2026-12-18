package com.retro99.preferences.implementation

import com.retro99.preferences.api.SettingsWriteException
import com.russhwolf.settings.Settings

/**
 * Kotlin/Wasm raises a throwing localStorage as JsException, a Throwable that is not an Exception,
 * so the `catch (_: Exception)` around every save would miss it and the user would see nothing.
 * Those are rethrown as a SettingsWriteException (an IllegalStateException) with the cause kept. A regular
 * Exception or an Error is not a storage refusal: it passes through unchanged, so a bug is never reported as "storage is full".
 */
class FailureSafeSettings(private val delegate: Settings) : Settings by delegate {
    private inline fun write(block: () -> Unit) = try {
        block()
    } catch (failure: Throwable) {
        if (failure is SettingsWriteException || failure is Exception || failure is Error) throw failure
        throw SettingsWriteException(failure.message ?: "Settings write failed", failure)
    }

    override fun putInt(key: String, value: Int) = write { delegate.putInt(key, value) }
    override fun putLong(key: String, value: Long) = write { delegate.putLong(key, value) }
    override fun putString(key: String, value: String) = write { delegate.putString(key, value) }
    override fun putFloat(key: String, value: Float) = write { delegate.putFloat(key, value) }
    override fun putDouble(key: String, value: Double) = write { delegate.putDouble(key, value) }
    override fun putBoolean(key: String, value: Boolean) = write { delegate.putBoolean(key, value) }
}
