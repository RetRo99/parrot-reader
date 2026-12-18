package com.retro99.parrot.di

import android.content.Context
import com.retro99.server.kosync.KosyncPositionOutboxMirror
import com.retro99.server.kosync.KosyncProgressSyncAdapter
import com.retro99.sync.data.SyncDestination
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * KOReader sync is wired by the generated graph: its adapter takes seven `@Provided` dependencies the compiler does not check
 * (locator, converter, identity, engine, pass, databases, registries). A missing one only fails when the adapter is first built.
 * Asking for the adapter here builds it with all of them, on the app's own Android graph (only the Android Context is a stand-in).
 *
 * The iPhone and web graphs are not built in a test: this is the only graph the host can create, because the others need their
 * platform edges (the iPhone's native SQLite driver and Firebase pods, the web's browser storage and wasm runtime), so a
 * resolution test for them would run on a simulator or in a browser with the whole application linked. What is checked for
 * them instead is that every dependency of the adapter is bound in common code (see the NOTES of this run).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KosyncAdapterWiringTest {

    @Test
    fun `the KOReader sync adapter and everything it is provided with resolve in the app graph`() {
        RealAppGraph().use { graph ->
            graph.koin.loadModules(listOf(module { single<Context> { RuntimeEnvironment.getApplication() } }), allowOverride = true)

            val adapter = graph.koin.get<KosyncProgressSyncAdapter>()

            assertTrue(graph.koin.getAll<SyncDestination>().any { it === adapter }, "the adapter is one of the sync destinations")
            graph.koin.get<KosyncPositionOutboxMirror>()
        }
    }
}
