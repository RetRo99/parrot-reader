plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.koinCompilerPlugin)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinxSerialization)
    alias(libs.plugins.roborazzi)
}

version = "1.0"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.feature.books.ui"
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
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.navigation3.ui)
            implementation(libs.navigation3.viewmodel)
            implementation(libs.markdown)
            implementation(libs.filekit.compose)
            implementation(libs.navigationevent.compose)
            implementation(projects.base)
            implementation(projects.baseUi)
            implementation(projects.translations)
            implementation(projects.feature.books.domain)
            implementation(projects.feature.catalogue.domain)
            implementation(projects.feature.cloudAccount.domain)
            implementation(projects.feature.reader.domain)
            implementation(projects.feature.saved.domain)
            implementation(projects.feature.sync.domain)
            implementation(projects.lib.analytics.api)
            implementation(projects.lib.hardcover)
            implementation(projects.lib.server.api)
            implementation(projects.lib.serverDropbox)
            implementation(projects.lib.preferences.api)
            implementation(projects.lib.preferences.implementation)
            implementation(projects.lib.user.api)
        }

        commonTest.dependencies {

            implementation(projects.lib.analytics.testing)
            implementation(projects.lib.preferences.testing)
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
            implementation(libs.serialization)
            // FinishedAgreesEverywhereTest: the yearly goal counts what the screens show.
            implementation(projects.feature.statistics.domain)
            implementation(libs.datetime)
        }
        named("androidHostTest") {
            dependencies {
                implementation(projects.baseUi.testing)
                implementation(projects.lib.database.api)
                implementation(projects.lib.epub.api)
                implementation(projects.lib.network.implementation)
                implementation(libs.ktor.client.core)
                implementation(libs.junit)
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
    inputs.dir("src/androidHostTest/screenshots").withPathSensitivity(PathSensitivity.RELATIVE)
    // FileKit (the Library screen) is Java 21 bytecode; compilation stays on the project target.
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
}
