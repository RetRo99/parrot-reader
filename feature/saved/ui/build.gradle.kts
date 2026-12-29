plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.koinCompilerPlugin)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.roborazzi)
}

version = "1.0"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.feature.saved.ui"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()

        // Compose UI and screenshot tests (Robolectric, Roborazzi) need the Android resources.
        withHostTest { isIncludeAndroidResources = true }
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(projects.lib.dictionary)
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
            implementation(projects.base)
            implementation(projects.baseUi)
            implementation(projects.translations)
            implementation(projects.lib.epub.api)
            implementation(projects.feature.saved.domain)
            implementation(projects.feature.books.domain)
            implementation(projects.feature.reader.domain)
            implementation(projects.feature.sync.domain)
            implementation(projects.lib.analytics.api)
            implementation(projects.lib.preferences.api)
            implementation(libs.kotlin.result)
            implementation(libs.datetime)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(projects.lib.preferences.testing)
            implementation(libs.kotlin.result)
            implementation(libs.coroutines.test)
            implementation(projects.feature.cloudAccount.domain)
        }
        named("androidHostTest") {
            dependencies {
                implementation(projects.baseUi.testing)
                implementation(projects.lib.analytics.testing)
                implementation(libs.junit)
                implementation(libs.robolectric)
                implementation(libs.roborazzi)
                implementation(libs.roborazzi.compose)
                implementation(libs.compose.uiTestJunit4)
                implementation(libs.kotlin.testJunit)
                implementation(libs.kotlin.result)
            }
        }
    }
}
