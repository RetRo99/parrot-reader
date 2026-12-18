package com.retro99.parrot.di

import android.content.Context
import com.retro99.parrot.AnalyticsIdentityInitializer
import kotlin.test.Test
import kotlin.test.assertNotNull
import org.junit.runner.RunWith
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The analytics identity and traits sync resolves from the generated graph. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AnalyticsIdentityWiringTest {

    @Test
    fun `the analytics identity sync resolves`() {
        RealAppGraph().use { graph ->
            // The reader settings come through the reader's repository, which needs a Context.
            graph.koin.loadModules(
                listOf(module { single<Context> { RuntimeEnvironment.getApplication() } }),
                allowOverride = true,
            )
            assertNotNull(graph.koin.get<AnalyticsIdentityInitializer>())
        }
    }
}
