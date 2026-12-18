package com.retro99.base.buildconfig.di

import com.retro99.base.buildconfig.BuildConfig
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module
actual class PlatformBuildConfigModule {
    @Single
    fun providesBuildConfig(): BuildConfig = object : BuildConfig {
        // False only in a release build (-Pweb.release; cloud-config.js sets parrotRelease).
        override val isDebug = !jsIsRelease()
        // gradle.properties, written into cloud-config.js by the web build (web/app/build.gradle.kts).
        override val versionName = jsVersionName()
        override val versionCode = jsVersionCode()
    }
}

private fun jsIsRelease(): Boolean = js("globalThis.parrotRelease === true")
private fun jsVersionName(): String = js("String(globalThis.parrotVersion?.name ?? 'unset')")
private fun jsVersionCode(): Int = js("globalThis.parrotVersion?.code ?? 0")
