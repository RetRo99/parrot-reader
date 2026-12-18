plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.koinCompilerPlugin)
    alias(libs.plugins.roborazzi)
}

version = "1.0"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.feature.settings.ui"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        // Compose UI tests (and Roborazzi screenshots) on Robolectric need the Android resources.
        withHostTest { isIncludeAndroidResources = true }
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(projects.lib.dictionary)
            implementation(projects.feature.saved.ui)
            implementation(projects.feature.catalogue.ui)
            implementation(projects.feature.dropbox.ui)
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
            implementation(libs.navigationevent.compose)
            implementation(libs.navigation3.viewmodel)
            implementation(libs.colorpicker.compose)
            implementation(libs.filekit.compose)
            implementation(projects.base)
            implementation(projects.baseUi)
            implementation(projects.translations)
            implementation(projects.feature.auth.domain)
            implementation(projects.feature.reader.domain)
            implementation(projects.lib.analytics.api)
            implementation(projects.lib.hardcover)
            implementation(projects.feature.sync.domain)
            implementation(projects.feature.cloudAccount.domain)
            implementation(projects.lib.server.api)
            implementation(projects.lib.preferences.api)
        }

        commonTest.dependencies {

            implementation(projects.lib.analytics.testing)
            implementation(projects.lib.preferences.api)
            implementation(projects.lib.preferences.testing)
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
            implementation(projects.feature.books.domain)
            implementation(projects.lib.database.api)
        }
        named("androidHostTest") {
            dependencies {
                implementation(projects.baseUi.testing)
                implementation(libs.junit)
                implementation(libs.robolectric)
                implementation(libs.roborazzi)
                implementation(libs.roborazzi.compose)
                implementation(libs.compose.uiTestJunit4)
                implementation(libs.kotlin.testJunit)
            }
        }
    }
}

// Reference images are test inputs, so a changed image re-runs the comparison (not a cache hit).
tasks.withType<Test>().configureEach {
    inputs.dir("src/androidHostTest/screenshots").withPathSensitivity(PathSensitivity.RELATIVE)
}
