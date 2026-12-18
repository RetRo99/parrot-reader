package com.retro99.parrot.di

import com.retro99.base.AppInitializer
import com.retro99.parrot.CopyJobsStartup
import com.retro99.user.implementation.DefaultUserInitializer
import org.koin.core.KoinApplication
import org.koin.core.module.Module
import org.koin.plugin.module.dsl.startKoin

/**
 * Initialize Koin with all application modules.
 *
 * Uses KSP-generated startKoin extension from @KoinApplication annotation
 * which automatically includes all @Configuration annotated modules.
 *
 * @param additionalModules Additional modules to include
 * @param platformConfiguration Lambda for platform-specific configuration (e.g., androidContext, androidLogger)
 */
fun initKoin(
    additionalModules: List<Module> = emptyList(),
    platformConfiguration: KoinApplication.() -> Unit = {},
): KoinApplication {
    return startKoin<ParrotKoinApp> {
        platformConfiguration()
        modules(additionalModules)
    }.also { koinApp -> runInitializers(koinApp.koin.getAll()) }
}

/** The default profile first: the others start work on the active profile's database. */
internal fun runInitializers(initializers: List<AppInitializer>) {
    orderInitializers(initializers).forEach {
        try {
            it.initialize()
        } catch (e: Exception) {
            // One broken initializer must not silently disable the rest.
            println("RECAPDBG initializer_failed ${it::class.simpleName}: ${e::class.simpleName}")
        }
    }
}

/** Copy recovery last: it needs the profile's database, Parrot Cloud registered and the links. */
internal fun orderInitializers(initializers: List<AppInitializer>): List<AppInitializer> =
    initializers.sortedBy { initializer ->
        when (initializer) {
            is DefaultUserInitializer -> 0
            is CopyJobsStartup -> 2
            else -> 1
        }
    }
