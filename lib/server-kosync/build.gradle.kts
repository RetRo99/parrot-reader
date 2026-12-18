plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.koinCompilerPlugin)
    alias(libs.plugins.kotlinxSerialization)
}

version = "1.0"

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.server.kosync"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()

        withHostTest {}
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.koin.core)
            api(libs.koin.annotations)
            implementation(libs.serialization)
            implementation(libs.coroutines)
            implementation(libs.datetime)
            implementation(libs.ktor.client.core)
            implementation("com.squareup.okio:okio:3.16.2")
            implementation(projects.base)
            implementation(projects.lib.server.api)
            implementation(projects.lib.network.implementation)
            implementation(projects.lib.epub.api)
            implementation(projects.feature.sync.domain)
            implementation(projects.feature.sync.data)
            implementation(projects.lib.database.api)
            implementation(projects.lib.user.api)
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
            implementation(libs.ktor.client.mock)
        }

        named("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.testJunit)
                // The opt-in integration test talks to a real local server over HTTP.
                implementation(libs.ktor.client.okhttp)
            }
        }
    }
}
