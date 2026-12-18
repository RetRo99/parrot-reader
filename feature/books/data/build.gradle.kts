plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.koinCompilerPlugin)
    alias(libs.plugins.kotlinxSerialization)
}

version = "1.0"

// Where ContentHashFileTest finds the starter library's real books, on the host and in the iPhone simulator.
val starterLibraryTestPath by tasks.registering {
    val out = layout.buildDirectory.dir("generated/starterLibraryTestPath")
    val dir = rootProject.file("feature/catalogue/ui/src/commonMain/composeResources/files/starter-library").absolutePath
    val fixtures = rootProject.file("docs/release-1.0/kosync-fixtures").absolutePath
    inputs.property("dir", dir)
    inputs.property("fixtures", fixtures)
    outputs.dir(out)
    doLast {
        out.get().file("StarterLibraryTestPath.kt").asFile.writeText(
            "package com.retro99.books.data\n\ninternal const val STARTER_LIBRARY_DIR = \"$dir\"\n" +
                "internal const val KOSYNC_FIXTURES_DIR = \"$fixtures\"\n",
        )
    }
}

kotlin {
    jvmToolchain(libs.versions.jdk.get().toInt())

    androidLibrary {
        namespace = "com.retro99.feature.books.data"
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
            implementation(libs.coroutines)
            implementation(libs.serialization)
            api(libs.datetime)
            implementation(projects.base)
            implementation(projects.lib.network.api)
            implementation(projects.lib.database.api)
            implementation(projects.lib.analytics.api)
            implementation(projects.lib.server.api)
            implementation(projects.lib.user.api)
            implementation(projects.lib.preferences.api)
            implementation(projects.lib.epub.api)
            implementation(projects.lib.mobi.api)
            implementation(projects.feature.sync.domain)
            implementation(projects.feature.books.domain)
            implementation(projects.feature.reader.domain)
            implementation(projects.feature.cloudAccount.domain)
            implementation(libs.filekit.core)
        }

        androidMain.dependencies {
            implementation(libs.readium.shared)
            implementation(libs.readium.streamer)
            implementation(libs.readium.adapterPdfium)
            implementation(libs.pdfiumAndroid)
            implementation(libs.pdfboxAndroid)
            implementation(libs.koin.android)
            implementation(projects.lib.mobi.implementation)
        }

        iosMain.dependencies {
            implementation(projects.lib.mobi.implementation)
        }

        commonTest.dependencies {

            implementation(projects.lib.preferences.testing)

            implementation(projects.lib.analytics.testing)
            implementation(libs.kotlin.test)
            implementation(libs.coroutines.test)
        }

        named("androidHostTest") {
            kotlin.srcDir("src/fileTest/kotlin")
            kotlin.srcDir(starterLibraryTestPath)
            dependencies {
                implementation(libs.kotlin.testJunit)
            }
        }
        named("iosTest") {
            kotlin.srcDir("src/fileTest/kotlin")
            kotlin.srcDir(starterLibraryTestPath)
            dependencies {
                // IosBookExcerptReaderTest reads a real EPUB through the shared zip reader.
                implementation(projects.lib.epub.implementation)
            }
        }
    }
}
