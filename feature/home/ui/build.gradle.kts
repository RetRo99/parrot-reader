plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.koinCompilerPlugin)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.roborazzi)
}

version = "1.0"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.feature.home.ui"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        // Screenshot tests (Roborazzi on Robolectric) need the Android resources.
        withHostTest { isIncludeAndroidResources = true }
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.koin.core)
            api(libs.koin.annotations)
            implementation(libs.koin.compose.viewmodel)
            implementation(libs.coroutines)
            implementation(libs.serialization)
            implementation(libs.datetime)
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.navigation3.ui)
            implementation(libs.navigation3.viewmodel)
            implementation(libs.navigationevent.compose)
            implementation(projects.base)
            implementation(projects.baseUi)
            implementation(projects.translations)
            implementation(projects.feature.home.domain)
            implementation(projects.feature.books.ui)
            implementation(projects.feature.books.domain)
            implementation(projects.feature.reader.ui)
            implementation(projects.feature.reader.domain)
            implementation(projects.feature.saved.ui)
            implementation(projects.feature.saved.domain)
            implementation(projects.feature.sync.domain)
            implementation(projects.feature.catalogue.ui)
            implementation(projects.feature.catalogue.domain)
            implementation(projects.feature.onboarding.ui)
            implementation(projects.feature.onboarding.domain)
            implementation(projects.feature.dropbox.ui)
            implementation(projects.feature.onboarding.ui)
            implementation(projects.feature.settings.ui)
            implementation(projects.feature.auth.domain)
            implementation(projects.feature.cloudAccount.ui)
            implementation(projects.feature.cloudAccount.domain)
            implementation(projects.feature.statistics.ui)
            implementation(projects.feature.statistics.domain)
            implementation(projects.lib.analytics.api)
            implementation(projects.lib.hardcover)
            implementation(projects.lib.preferences.api)
            implementation(projects.lib.preferences.implementation)
            implementation(projects.lib.user.api)
            implementation(projects.lib.server.api)
        }

        commonTest.dependencies {

            implementation(projects.lib.analytics.testing)
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
        }
        named("androidHostTest") {
            dependencies {
                implementation(projects.baseUi.testing)
                implementation(libs.junit)
                // HomeNavigationViewModelInitTest builds the real view model on relaxed mocks.
                implementation(libs.mockk)
                implementation(libs.robolectric)
                implementation(libs.roborazzi)
                implementation(libs.roborazzi.compose)
                implementation(libs.compose.uiTestJunit4)
            }
        }
    }
}

// Reference images are test inputs, so a changed image re-runs the comparison (not a cache hit).
tasks.withType<Test>().configureEach {
    // mockk attaches byte-buddy's agent at run time, which timed out in parallel runs (see feature/reader/ui): load it at JVM start.
    doFirst {
        val agent = classpath.files.firstOrNull { it.name.startsWith("byte-buddy-agent") }
            ?: throw GradleException("No byte-buddy-agent jar on the test classpath of $path: mockk would attach it at run time and time out in parallel runs")
        jvmArgs("-javaagent:${agent.absolutePath}")
    }
    inputs.dir("src/androidHostTest/screenshots").withPathSensitivity(PathSensitivity.RELATIVE)
}
