plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.koinCompilerPlugin)
}

// A WebDAV server (Nextcloud, ownCloud, any other) as a catalogue source: a folder is a page, a book file is a download.
version = "1.0"
kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())
    androidLibrary {
        namespace = "com.retro99.server.webdav"
        compileSdk = libs.versions.compileSdk.get().toInt()
        minSdk = libs.versions.minSdk.get().toInt()
        withHostTest {}
    }
    iosArm64()
    iosSimulatorArm64()
    sourceSets {
        commonMain.dependencies {
            implementation(projects.base)
            implementation(projects.lib.server.api)
            implementation(projects.lib.opds.api)
            implementation(projects.lib.opds.implementation)
            implementation(projects.feature.books.domain)
            implementation(projects.lib.preferences.api)
            implementation(projects.lib.user.api)
            implementation(libs.coroutines)
            implementation(libs.xmlutil.serialization)
            implementation(libs.ktor.client.core)
            implementation(libs.koin.core)
            api(libs.koin.annotations)
        }
        commonTest.dependencies {
            implementation(projects.lib.preferences.testing)
            implementation(projects.lib.server.implementation)
            implementation(projects.lib.user.implementation)
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
            implementation(libs.ktor.client.mock)
        }
        named("androidHostTest") { dependencies { implementation(libs.kotlin.testJunit) } }
    }
}
