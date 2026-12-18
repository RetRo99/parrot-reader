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
        namespace = "com.retro99.feature.dropbox.ui"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()

        // Compose UI tests (Robolectric) need the Android resources.
        withHostTest { isIncludeAndroidResources = true }
        androidResources {
            enable = true
        }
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
            implementation(libs.androidx.lifecycle.runtimeCompose)
            implementation(compose.components.resources)
            implementation(libs.serialization)
            implementation(libs.navigationevent.compose)
            implementation(projects.base)
            implementation(projects.baseUi)
            implementation(projects.translations)
            implementation(projects.feature.books.domain)
            implementation(projects.lib.serverDropbox)
            implementation(projects.lib.server.api)
            implementation(projects.lib.database.api)
            implementation(projects.lib.user.api)
            implementation(projects.lib.analytics.api)
            implementation(projects.lib.preferences.api)
            implementation(libs.kotlin.result)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.mock)
            implementation(libs.ktor.http)
            implementation(projects.lib.preferences.testing)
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

compose.resources {
    publicResClass = true
    generateResClass = always
    packageOfResClass = "resources.dropbox.ui"
}

// Reference images are test inputs, so a changed image re-runs the comparison (not a cache hit).
tasks.withType<Test>().configureEach {
    inputs.dir("src/androidHostTest/screenshots").withPathSensitivity(PathSensitivity.RELATIVE)
}
