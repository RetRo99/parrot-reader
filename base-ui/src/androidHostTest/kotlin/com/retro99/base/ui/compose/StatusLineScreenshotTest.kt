package com.retro99.base.ui.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.testing.captureWindow
import com.retro99.translations.StringRes
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import resources.translations.book_detail_retry
import resources.translations.cloud_backup_progress
import resources.translations.cloud_backup_reason_quota_exceeded
import resources.translations.copy_cant_reach
import resources.translations.copy_done
import resources.translations.copy_failed_title
import resources.translations.copy_progress_getting
import resources.translations.copy_progress_title
import resources.translations.general_cancel
import resources.translations.home_cloud_note_sign_in
import resources.translations.status_sign_in

/** Every kind of [StatusLine] on a phone, Night, Day and E-ink: a running job, a problem with its fix, a result, a boxed note. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StatusLineScreenshotTest(private val mode: EmberMode) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun modes() = EmberMode.entries.map { arrayOf<Any>(it) }
    }

    @Test
    fun statusLines() = captureWindow("StatusLine", "phone", "w411dp-h891dp-port-xxhdpi", mode) {
        val cancel = StatusButton(StatusText(StringRes.general_cancel), Unit)
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            StatusLine(
                StatusLineSpec<Unit>(
                    StatusKind.Working, Icons.Outlined.ContentCopy, StatusText(StringRes.copy_progress_title, listOf("Parrot Cloud")),
                    listOf(StatusText(StringRes.cloud_backup_progress, listOf(40))), StatusBar.Fraction(0.4f), second = cancel,
                ),
                {},
            )
            StatusLine(
                StatusLineSpec<Unit>(
                    StatusKind.Working, Icons.Outlined.ContentCopy, StatusText(StringRes.copy_progress_title, listOf("Parrot Cloud")),
                    listOf(StatusText(StringRes.copy_progress_getting, listOf("Storyteller"))), StatusBar.Running, second = cancel,
                ),
                {},
            )
            StatusLine(
                StatusLineSpec<Unit>(
                    StatusKind.Problem, Icons.Outlined.ErrorOutline, StatusText(StringRes.copy_failed_title, listOf("Parrot Cloud")),
                    listOf(StatusText(StringRes.copy_cant_reach, listOf("Storyteller"))),
                    fix = StatusButton(StatusText(StringRes.book_detail_retry), Unit), second = cancel,
                ),
                {},
            )
            StatusLine(
                StatusLineSpec<Unit>(StatusKind.Done, Icons.Outlined.CheckCircleOutline, StatusText(StringRes.copy_done)),
                {},
            )
            StatusLine(
                StatusLineSpec<Unit>(
                    StatusKind.Note, Icons.Outlined.CloudOff, StatusText(StringRes.home_cloud_note_sign_in),
                    fix = StatusButton(StatusText(StringRes.status_sign_in), Unit),
                ),
                {}, boxed = true,
            )
        }
    }
}
