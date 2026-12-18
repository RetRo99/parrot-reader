package com.retro99.parrot.di

import com.retro99.base.buildconfig.BuildConfig
import com.retro99.login.ui.navigation.LoginNavigationArgs
import com.retro99.login.ui.navigation.LoginNavigationViewModel
import org.koin.core.parameter.parametersOf
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The login flow gets what it was opened with from the generated graph. Koin skipped the
 * defaulted Boolean and handed both Strings the first String (koin-defaults-sweep).
 */
class LoginNavigationWiringTest {
    // The real BuildConfig reads the Android Context, which a host test does not have.
    private fun RealAppGraph.withBuildConfig() = apply {
        koin.loadModules(
            listOf(
                module {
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

    private fun RealAppGraph.resolve(args: LoginNavigationArgs) =
        koin.get<LoginNavigationViewModel> { parametersOf(args) }.args

    @Test
    fun `an existing server login keeps its source and entry point`() = RealAppGraph().withBuildConfig().use { graph ->
        val args = LoginNavigationArgs(false, true, "server_list", "server_card")
        assertEquals(args, graph.resolve(args))
    }

    @Test
    fun `an entry point without a source screen stays the entry point`() = RealAppGraph().withBuildConfig().use { graph ->
        val args = LoginNavigationArgs(true, false, null, "add_server_button")
        assertEquals(args, graph.resolve(args))
    }
}
