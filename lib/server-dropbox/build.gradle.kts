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
        namespace = "com.retro99.server.dropbox"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()

        withHostTest {}
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.serialization)
            implementation(libs.coroutines)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.http)
            implementation("com.squareup.okio:okio:3.16.2")
            implementation(libs.koin.core)
            api(libs.koin.annotations)
            implementation(projects.base)
            implementation(projects.lib.server.api)
            implementation(projects.lib.network.api)
            implementation(projects.lib.network.implementation)
            implementation(projects.lib.database.api)
            implementation(projects.lib.epub.api)
            implementation(projects.lib.epub.implementation)
            implementation(libs.kermit)
            implementation(projects.lib.preferences.api)
            implementation(projects.lib.user.api)
            implementation(projects.lib.serverStoryteller)
            implementation(projects.lib.serverLocal)
        }

        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.ktor.client.auth)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(projects.lib.analytics.api)
            implementation(projects.lib.preferences.testing)
        }

        named("androidHostTest") {
            dependencies {
                implementation(libs.kotlin.testJunit)
            }
        }
    }
}
