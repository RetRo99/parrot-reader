package com.retro99.reader.ui.reader

import com.github.michaelbull.result.onFailure
import com.github.michaelbull.result.onSuccess
import com.retro99.analytics.api.Analytics
import com.retro99.analytics.api.DiagnosticContext
import com.retro99.base.result.AppError
import com.retro99.base.result.CompletableResult
import com.retro99.base.result.log
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Persists a Reader-owned settings update and reports returned failures at this caller boundary.
 * The shared data layer suppresses its generic report so SettingsViewModel can attach its own
 * context; this keeps the separate ReaderViewModel caller from silently discarding an [Err].
 * [onStored] runs only when the update changed the settings and the change was stored, never on
 * an attempt: that is where a `setting_changed` belongs.
 */
@OptIn(ExperimentalUuidApi::class)
internal suspend fun persistReaderSettingsUpdateFromReader(
    currentSettings: ReaderSettingsDomainModel,
    update: (ReaderSettingsDomainModel) -> ReaderSettingsDomainModel,
    saveSettings: suspend (ReaderSettingsDomainModel) -> CompletableResult,
    analytics: Analytics,
    onStored: () -> Unit = {},
): CompletableResult? {
    val updatedSettings = update(currentSettings)
    if (updatedSettings == currentSettings) return null

    return saveSettings(updatedSettings).onSuccess { onStored() }.onFailure { error ->
        val isCancellation = error is AppError.AuthError && error.isCancellation
        val diagnosticContext = DiagnosticContext(
            screen = "reader",
            sourceScreen = "reader",
            entryPoint = "reader_settings_control",
            action = "save_reader_setting",
            operation = "reader_settings_save",
            stage = "terminal",
            outcome = if (isCancellation) "cancelled" else "failed",
            reasonCode = error.reasonCode(),
            correlationId = Uuid.random().toString(),
        )
        analytics.logBreadcrumb(diagnosticContext)
        error.log(analytics, diagnosticContext)
    }
}
