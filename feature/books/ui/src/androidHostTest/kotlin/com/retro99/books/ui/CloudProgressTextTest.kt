package com.retro99.books.ui

import com.retro99.translations.StringRes
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import resources.translations.cloud_backup_progress
import resources.translations.cloud_download_progress

/** The transfer rows' progress text as Compose resources format it (it was "0%%" on 2026-10-15). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudProgressTextTest {
    @Test
    fun uploadProgressShowsOnePercentSign() = runBlocking {
        assertEquals("Uploading to Parrot Cloud · 0%", getString(StringRes.cloud_backup_progress, 0))
    }

    @Test
    fun downloadProgressShowsOnePercentSign() = runBlocking {
        assertEquals("Restoring · 42%", getString(StringRes.cloud_download_progress, 42))
    }
}
