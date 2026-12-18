package com.retro99.home.ui.appsettings

import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import resources.translations.app_settings_no_logs
import resources.translations.diagnostics_intro
import resources.translations.diagnostics_intro_web
import resources.translations.diagnostics_no_logs_logging_off

class DiagnosticsTextTest {
    @Test
    fun shareWithLoggingOffSaysHowToTurnItOn() {
        assertEquals(StringRes.diagnostics_no_logs_logging_off, noLogsMessage(isLoggingEnabled = false))
        assertEquals(StringRes.app_settings_no_logs, noLogsMessage(isLoggingEnabled = true))
    }

    @Test
    fun theWebSaysItsLogsLastOnlyUntilThePageCloses() {
        assertEquals(StringRes.diagnostics_intro_web, diagnosticsIntro(isWeb = true))
        assertEquals(StringRes.diagnostics_intro, diagnosticsIntro(isWeb = false))
    }
}
