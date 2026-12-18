package com.retro99.parrot.di

import android.content.Context
import com.retro99.base.buildconfig.BuildConfig
import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.audiobook.AudiobookPlayerViewModel
import com.retro99.reader.ui.reader.ReaderCloseSource
import com.retro99.reader.ui.reader.ReaderOpenTrace
import com.retro99.reader.ui.reader.ReaderViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.koin.core.parameter.parametersOf
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The reader and the audiobook player get every value their screen passes, from the generated
 * graph. Koin matches parametersOf values by type at a moving index, and a null does not move
 * it: every later value went to the first one of its type, so "Compare positions" opened
 * Settings when the reader was opened without an entry point (koin-defaults-sweep round 2).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderOpenWiringTest {
    // The real BuildConfig reads the app's package info; the playback host needs a Context.
    private fun RealAppGraph.withBuildConfig() = apply {
        koin.loadModules(
            listOf(
                module {
                    single<Context> { RuntimeEnvironment.getApplication() }
                    single<BuildConfig> {
                        object : BuildConfig {
                            override val isDebug = true
                            override val versionName = "test"
                            override val versionCode = 1
                        }
                    }
                },
            ),
            allowOverride = true,
        )
    }

    private fun checkReader(
        isLastBookOnLaunch: Boolean,
        linkedResumeResolved: Boolean,
        entryPoint: String?,
        correlationId: String?,
    ) = RealAppGraph().withBuildConfig().use { graph ->
        val onClose: (ReaderCloseSource) -> Unit = {}
        val onSettingsClick: () -> Unit = {}
        val onManageCloudStorage: () -> Unit = {}
        val onComparePositions: () -> Unit = {}
        val onOpenCloudUploadConsent: () -> Unit = {}
        val onOpenDropbox: (String?) -> Unit = {}
        val names = mapOf<Any, String>(
            onClose to "onClose",
            onSettingsClick to "onSettingsClick",
            onManageCloudStorage to "onManageCloudStorage",
            onComparePositions to "onComparePositions",
            onOpenCloudUploadConsent to "onOpenCloudUploadConsent",
            onOpenDropbox to "onOpenDropbox",
        )
        val viewModel = graph.koin.get<ReaderViewModel> {
            parametersOf(
                "server-1",
                "book-1",
                BookType.EBOOK,
                isLastBookOnLaunch,
                onClose,
                onSettingsClick,
                onManageCloudStorage,
                ReaderOpenTrace(entryPoint, correlationId),
                linkedResumeResolved,
                onComparePositions,
                onOpenCloudUploadConsent,
                onOpenDropbox,
            )
        }
        val expected = mapOf(
            "serverId" to "server-1",
            "bookUuid" to "book-1",
            "bookType" to BookType.EBOOK,
            "isLastBookOnLaunch" to isLastBookOnLaunch,
            "onClose" to "onClose",
            "onSettingsClick" to "onSettingsClick",
            "onManageCloudStorage" to "onManageCloudStorage",
            "readerOpenTrace" to ReaderOpenTrace(entryPoint, correlationId),
            "linkedResumeResolved" to linkedResumeResolved,
            "onComparePositions" to "onComparePositions",
            "onOpenCloudUploadConsent" to "onOpenCloudUploadConsent",
            "onOpenDropbox" to "onOpenDropbox",
        )
        assertEquals(expected, expected.keys.associateWith { viewModel.injected(it, names) })
    }

    private fun checkAudiobook(entryPoint: String?, correlationId: String?, startPlaying: Boolean) =
        RealAppGraph().withBuildConfig().use { graph ->
            val onClose: () -> Unit = {}
            val viewModel = graph.koin.get<AudiobookPlayerViewModel> {
                parametersOf("server-1", "book-1", ReaderOpenTrace(entryPoint, correlationId), onClose, startPlaying)
            }
            val expected = mapOf(
                "serverId" to "server-1",
                "bookUuid" to "book-1",
                "readerOpenTrace" to ReaderOpenTrace(entryPoint, correlationId),
                "onClose" to "onClose",
                "startPlaying" to startPlaying,
            )
            assertEquals(expected, expected.keys.associateWith { viewModel.injected(it, mapOf(onClose to "onClose")) })
        }

    /** A lambda shows as the name it was passed as, so a mix-up reads plainly. */
    private fun Any.injected(field: String, names: Map<Any, String>): Any? =
        privateField(field).let { value -> names[value] ?: value }

    @Test
    fun `a reader opened without an entry point gets every value its screen passed`() =
        checkReader(isLastBookOnLaunch = true, linkedResumeResolved = false, entryPoint = null, correlationId = null)

    @Test
    fun `a reader opened with an entry point but no correlation id gets every value`() =
        checkReader(isLastBookOnLaunch = false, linkedResumeResolved = true, entryPoint = "library", correlationId = null)

    @Test
    fun `a reader opened with an entry point and a correlation id gets every value`() =
        checkReader(isLastBookOnLaunch = false, linkedResumeResolved = true, entryPoint = "library", correlationId = "open-1")

    @Test
    fun `an audiobook opened without an entry point gets every value its screen passed`() =
        checkAudiobook(entryPoint = null, correlationId = null, startPlaying = false)

    @Test
    fun `an audiobook opened with an entry point and a correlation id gets every value`() =
        checkAudiobook(entryPoint = "library", correlationId = "open-1", startPlaying = true)
}
