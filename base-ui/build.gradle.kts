plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.koinCompilerPlugin)
    alias(libs.plugins.roborazzi)
}

version = "1.0"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.base.ui"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        // Screenshot tests (Roborazzi on Robolectric) need the Android resources.
        withHostTest { isIncludeAndroidResources = true }

        androidResources {
            enable = true
        }
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(projects.lib.analytics.api)
            implementation(projects.base)
            implementation(libs.koin.core)
            api(libs.koin.annotations)
            implementation(libs.koin.compose)
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(libs.navigationevent.compose)
            api(compose.components.resources)
            api(libs.androidx.lifecycle.viewmodelCompose)
            api(libs.androidx.lifecycle.runtimeCompose)
            implementation(libs.datetime)
            api(libs.coil.compose)
            implementation(libs.coil.network.ktor)
            api(projects.translations)
            api(compose.materialIconsExtended)
        }

        androidMain.dependencies {
            // Modifier.postHogMask for session replay (Modifier.noSessionReplay).
            implementation(libs.posthog.android)
            // The save dialog's result (ActivityResultRegistry) in AndroidFileSharer.
            implementation(libs.androidx.activity.compose)
            implementation(libs.mlkit.translate)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        findByName("wasmJsTest")?.dependencies {
            implementation(libs.coroutines.test)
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
            }
        }
    }
}

compose.resources {
    publicResClass = true
    generateResClass = always
    packageOfResClass = "resources.icons"
}

// Reference images are test inputs, so a changed image re-runs the comparison (not a cache hit).
tasks.withType<Test>().configureEach {
    inputs.dir("src/androidHostTest/screenshots").withPathSensitivity(PathSensitivity.RELATIVE)
}
